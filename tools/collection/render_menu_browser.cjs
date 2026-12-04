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

function resource(url, kind) {
  const id = ++nextId;
  if (id > 12) return Promise.resolve({});
  return new Promise((resolve) => {
    pending.set(id, resolve);
    emit({ type: 'resource', id, url, kind });
  });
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
  await context.routeWebSocket('**/*', (socket) => socket.close());
  let first = true;
  let refused = 0;
  await context.route('**/*', async (route) => {
    const request = route.request();
    const kind = request.resourceType();
    if (request.method() !== 'GET') {
      refused++;
      return route.abort();
    }
    let response;
    if (first && kind === 'document' && request.url() === input.url) {
      first = false;
      response = input;
    } else if (['script', 'stylesheet', 'xhr', 'fetch'].includes(kind)) {
      response = await resource(request.url(), kind);
    }
    if (!response?.body) {
      refused++;
      return route.abort();
    }
    return route.fulfill({
      status: 200, contentType: response.mime, body: Buffer.from(response.body, 'base64')
    });
  });
  const page = await context.newPage();
  await page.goto(input.url, { waitUntil: 'load', timeout: 32000 });
  const text = await page.locator('body').innerText();
  const html = await page.content();
  const links = input.label
    ? await page.locator('a[href]').evaluateAll((anchors, label) =>
      anchors.filter((a) => a.getClientRects().length &&
        a.innerText.trim().replace(/\s+/g, ' ').toLowerCase() === label).map((a) => a.href), input.label)
    : [];
  emit({ type: 'result', text, html, links, refused });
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
