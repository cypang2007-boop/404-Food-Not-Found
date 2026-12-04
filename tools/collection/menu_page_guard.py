"""Explain access checks and recognise a narrowly scoped auxiliary login form."""
from dataclasses import dataclass, field
from html.parser import HTMLParser
import re

GATE = re.compile(r'\b(?:log in to view|members only|sign in to continue|log in to continue|'
                  r'paywall|subscribe to (?:read|continue)|access denied)\b', re.I)
CHALLENGE = re.compile(r'\b(?:captcha|hcaptcha|turnstile|recaptcha|just a moment|attention required|'
                       r'verify (?:that )?you are human)\b', re.I)
UI = re.compile(r'(?:^|[-_])(?:popup|modal|dialog)(?:$|[-_])|^poco-login-form-ajax$', re.I)
PRICE = re.compile(r'\b(?:RM|MYR)\s*\d+(?:[.,]\d{1,2})?', re.I)
VOID = set('area base br col embed hr img input link meta param source track wbr'.split())
IGNORED = {'script', 'style', 'noscript', 'template'}
MIN_MENU_ROWS = 3


@dataclass(eq=False)
class Element:
    tag: str
    attrs: dict
    parent: object = None
    children: list = field(default_factory=list)

    def text(self, excluded):
        if self in excluded or self.tag in IGNORED:
            return ''
        return ' '.join(part if isinstance(part, str) else part.text(excluded) for part in self.children)

    def ancestors(self):
        node = self
        while node:
            yield node
            node = node.parent


class Document(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=True)
        self.root = self.current = Element('', {})
        self.elements = []
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        node = Element(tag, {key: value or '' for key, value in attrs}, self.current)
        self.elements.append(node)
        self.current.children.append(node)
        if tag not in VOID:
            self.current = node

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)
        if tag not in VOID:
            self.handle_endtag(tag)

    def handle_endtag(self, tag):
        for node in self.current.ancestors():
            if node.tag == tag:
                self.current = node.parent
                break

    def handle_data(self, data):
        self.current.children.append(data)


def auxiliary(node):
    attrs = node.attrs
    ids = [attrs.get('id', ''), *attrs.get('class', '').split()]
    structural = (node.tag == 'dialog' or attrs.get('role') == 'dialog'
                  or 'hidden' in attrs or attrs.get('aria-hidden', '').lower() == 'true'
                  or re.search(r'\bdisplay\s*:\s*none\b', attrs.get('style', ''), re.I)
                  or any(UI.search(token) for token in ids))
    visibly_open = (attrs.get('aria-hidden','').lower() == 'false'
                    or node.tag == 'dialog' and 'open' in attrs
                    or re.search(r'\bdisplay\s*:\s*(?:block|flex|grid|inline)\b',attrs.get('style',''),re.I))
    return bool(structural) and not visibly_open and node.tag not in {'main', 'html', 'body'}


def selector(node):
    for attribute, prefix in (('id', '#'), ('class', '.')):
        for token in node.attrs.get(attribute, '').split():
            if re.fullmatch(r'[A-Za-z0-9_-]{1,64}', token) and (attribute == 'id' or UI.search(token)):
                return prefix + token
    for attr in ('hidden', 'aria-hidden', 'role', 'style'):
        if attr in node.attrs:
            return f'{node.tag}[{attr}]'
    return node.tag


def substantive_menu(document, excluded):
    # Count distinct name/price rows. Nested wrappers cannot inflate the count.
    names, populated = set(), set()
    for node in reversed(document.elements):
        if node in populated or node.tag not in {'tr', 'li', 'article', 'div', 'p'}:
            continue
        if any(parent in excluded or parent.tag in IGNORED for parent in node.ancestors()):
            continue
        text = ' '.join(node.text(excluded).split())
        prices = list(PRICE.finditer(text))
        if len(prices) == 1 and len(text) <= 180:
            name = text[:prices[0].start()].strip(' :-').casefold()
            if len(name) >= 3 and any(character.isalpha() for character in name):
                names.add(name)
                populated.update(node.ancestors())
    return len(names) >= MIN_MENU_ROWS


def inspect_auxiliary(html):
    """Return (blocking rule, short evidence, auxiliary selectors)."""
    document = Document(html)
    excluded = set()
    for node in document.elements:
        if node.tag == 'input' and node.attrs.get('type', '').lower() == 'password':
            container = next((parent for parent in node.ancestors() if auxiliary(parent)), None)
            if container is None:
                return 'PASSWORD_INPUT', 'input[type=password]', ()
            excluded.add(container)
    public_text = document.root.text(excluded)
    for pattern, rule in ((CHALLENGE, 'BOT_CHALLENGE'), (GATE, 'ACCESS_GATE_TEXT')):
        match = pattern.search(public_text)
        if match:
            return rule, match[0], ()
    for node in document.elements:
        if node.tag in IGNORED or any(parent in excluded or parent.tag in IGNORED for parent in node.ancestors()):
            continue
        markers = ' '.join(node.attrs.get(key, '') for key in ('id', 'class', 'src', 'title'))
        if CHALLENGE.search(markers):
            return 'CHALLENGE_WIDGET', node.tag, ()
    if excluded and not substantive_menu(document, excluded):
        return 'PASSWORD_WITHOUT_PUBLIC_MENU', 'input[type=password]', ()
    return '', '', tuple(sorted({selector(node) for node in excluded}))
