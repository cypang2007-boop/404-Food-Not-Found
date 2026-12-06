// The browser has no direct network route. Python supplies checked responses.
const readline = require('node:readline');
const { chromium } = require('playwright');

const lines = readline.createInterface({ input: process.stdin });
const pending = new Map();
const emit = (value) => process.stdout.write(JSON.stringify(value) + '\n');
let nextId = 0;
let browser;
const deadline = setTimeout(async () => {
  if (browser) await browser.close().catch(() => {});
  process.exit(1);
}, 45000);

function requestFromPython(url, kind, html) {
  const id = ++nextId;
  return new Promise((resolve) => {
    pending.set(id, resolve);
    emit({ type: 'resource', id, url, kind, html });
  });
}

function auditUrl(url) {
  const parts = new URL(url);
  return ['http:', 'https:', 'ws:', 'wss:'].includes(parts.protocol) ? parts.origin + parts.pathname : parts.protocol;
}

async function snapshot(page, label) {
  if (label) {
    await page.waitForFunction((name) => Array.from(document.querySelectorAll('a[href]')).some((a) =>
      a.getClientRects().length && a.innerText.trim().replace(/\s+/g, ' ').toLowerCase() === name),
      label, { timeout: 2000 }).catch(() => {});
  }
  const text = await page.locator('body').innerText();
  const html = await page.content();
  const details = await page.evaluate((name) => {
    const evidence = (selector) => {
      const node = document.querySelector(selector);
      if (!node) return null;
      const style = window.getComputedStyle(node);
      return { selector, children: node.children.length, display: style.display,
        visibility: style.visibility, opacity: style.opacity, hidden: node.hidden };
    };
    const visible = (node) => Array.from([node, ...parents(node)]).every((element) => {
      const style = window.getComputedStyle(element);
      return !element.hidden && element.getAttribute('aria-hidden') !== 'true' &&
        style.display !== 'none' && style.visibility === 'visible' && style.opacity !== '0';
    });
    function* parents(node) {
      for (let parent = node.parentElement; parent; parent = parent.parentElement) yield parent;
    }
    const matches = name ? Array.from(document.querySelectorAll('a[href]')).flatMap((a,index) =>
      a.getClientRects().length && visible(a) &&
      a.innerText.trim().replace(/\s+/g, ' ').toLowerCase() === name
        ? [{ index, href: a.href, unsafe: a.hasAttribute('download') || !['', '_self'].includes(a.target) }]
        : []) : [];
    const tables = Array.from(document.querySelectorAll('table.ilist'));
    const rows = tables.flatMap((table) => Array.from(table.querySelectorAll('tr')).flatMap((row) => {
      const title = row.querySelectorAll('.i-name');
      const price = row.querySelectorAll('.i-price');
      if (!visible(row) || title.length !== 1 || price.length !== 1 ||
          !visible(title[0]) || !visible(price[0])) return [];
      return [{ title: title[0].innerText.trim(), price: price[0].innerText.trim(),
        context: table.classList.contains('bfast-list') ? 'BREAKFAST_SET' : '' }];
    }));
    const factualBody = document.body.cloneNode(true);
    factualBody.querySelectorAll('script,style,template,noscript').forEach((n) => n.remove());
    return { matches, rows, structuredMenu: tables.length > 0,
      bodyDomTextLength: factualBody.textContent.trim().length,
      scripts: { external: document.querySelectorAll('script[src]').length,
        inline: document.querySelectorAll('script:not([src])').length },
      computedStyles: ['html', 'body', 'main', '#app', '#root'].map(evidence).filter(Boolean) };
  }, label);
  return { html, text, details };
}

async function render(input) {
  browser = await chromium.launch({
    executablePath: input.executable, headless: true,
    args: ['--disable-background-networking', '--disable-sync', '--no-proxy-server',
      '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost']
  });
  const context = await browser.newContext({
    userAgent: input.userAgent, serviceWorkers: 'block', acceptDownloads: false
  });
  const refused = [];
  function refuse(url, kind, reason) {
    refused.push({ url: auditUrl(url), kind, reason });
  }
  await context.routeWebSocket('**/*', (socket) => {
    refuse(socket.url(), 'websocket', 'WEBSOCKET_BLOCKED');
    socket.close();
  });
  let first = true;
  let target = null;
  let page;
  await context.route('**/*', async (route) => {
    const request = route.request();
    const kind = request.resourceType();
    const url = request.url();
    let response = { reason: 'RESOURCE_TYPE_BLOCKED' };
    if (request.method() !== 'GET') {
      response.reason = 'METHOD_BLOCKED';
    } else if (first && kind === 'document' && url === input.url) {
      first = false;
      response = input;
    } else if (target && url === target && kind === 'document' && request.frame() === page.mainFrame()) {
      response = await requestFromPython(url, 'document');
    } else if (['script', 'stylesheet', 'xhr', 'fetch'].includes(kind)) {
      response = nextId < 12 ? await requestFromPython(url, kind) : { reason: 'REQUEST_LIMIT' };
    }
    if (!response?.body) {
      refuse(url, kind, response?.reason || 'RESPONSE_BLOCKED');
      return route.abort();
    }
    return route.fulfill({
      status: 200, contentType: response.mime, body: Buffer.from(response.body, 'base64')
    });
  });
  page = await context.newPage();
  await page.goto(input.url, { waitUntil: 'load', timeout: 18000 });
  const root = await snapshot(page, input.label);
  const diagnostics = [];
  function addAudit(url, result) {
    const { details, html, text } = result;
    diagnostics.push({ sourceUrl: auditUrl(url), renderedHtmlLength: html.length,
      visibleTextLength: text.length, bodyDomTextLength: details.bodyDomTextLength,
      matchedLinkCount: details.matches.length, scripts: details.scripts, computedStyles: details.computedStyles });
  }
  addAudit(input.url, root);
  let outcome = root;
  let linkError = '';
  if (input.label) {
    const matches = root.details.matches;
    if (matches.length !== 1) {
      linkError = 'LINK_LABEL_MISSING_OR_AMBIGUOUS';
    } else if (matches[0].unsafe) {
      linkError = 'UNSAFE_MENU_ANCHOR';
    } else {
      const { href, index } = matches[0];
      const permission = await requestFromPython(href, 'navigation', root.html);
      if (!permission.approved) {
        refuse(href, 'navigation', permission.reason);
        linkError = permission.reason;
      } else {
        target = href;
        try {
          const anchor = page.locator('a[href]').nth(index);
          if (!await anchor.evaluate((a, approved) => a.href === approved &&
              !a.hasAttribute('download') && ['', '_self'].includes(a.target), target)) {
            throw new Error('Menu anchor changed');
          }
          await anchor.click({ timeout: 3500 });
          await page.waitForURL(target, { timeout: 5000 });
          await page.waitForLoadState('domcontentloaded', { timeout: 3500 });
          outcome = await snapshot(page, '');
          addAudit(target, outcome);
        } catch {
          linkError = 'MENU_NAVIGATION_FAILED';
        }
      }
    }
  }
  emit({ type: 'result', text: outcome.text, html: outcome.html, sourceUrl: linkError ? input.url : page.url(),
    rows: outcome.details.rows, structuredMenu: outcome.details.structuredMenu,
    linkError, diagnostics, refused });
}

lines.on('line', (line) => {
  const payload = JSON.parse(line);
  if (payload.type === 'reply') {
    pending.get(payload.id)?.(payload);
    pending.delete(payload.id);
    return;
  }
  render(payload).catch(() => emit({ type: 'error' })).finally(async () => {
    if (browser) await browser.close().catch(() => {});
    clearTimeout(deadline);
    lines.close();
  });
});
