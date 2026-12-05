"""Use the installed browser with scope/robots-checked response mediation."""
from base64 import b64encode
import json
import os
from pathlib import Path
import shutil
import subprocess


def browser_executable():
    for candidate in (os.environ.get('COLLECTION_BROWSER'),
                      'C:/Program Files/Google/Chrome/Application/chrome.exe',
                      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
                      shutil.which('google-chrome'), shutil.which('chromium')):
        if candidate and Path(candidate).is_file():
            return candidate
    raise ValueError('No installed Chrome or Edge executable')


def render(url, mime, body, user_agent, fetch_resource, label=''):
    node = os.environ.get('COLLECTION_NODE') or shutil.which('node')
    if not node:
        raise ValueError('Installed Node and Playwright are required; no install performed')
    command = [node, str(Path(__file__).with_suffix('.cjs'))]
    with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, encoding='utf-8', text=True) as bridge:
        def send(record):
            bridge.stdin.write(json.dumps(record)+'\n')
            bridge.stdin.flush()

        send(dict(executable=browser_executable(),url=url,mime=mime,body=encode(body),
                  userAgent=user_agent,label=' '.join(label.lower().split())))
        result = None
        for line in bridge.stdout:
            request = json.loads(line)
            if request['type']=='resource':
                allowed = fetch_resource(request['url'],request['kind'],request.get('html'))
                response = dict(type='reply',id=request['id'])
                if isinstance(allowed, dict):
                    response.update(allowed)
                elif allowed:
                    response.update(mime=allowed[0],body=encode(allowed[1]))
                send(response)
            elif request['type']=='result':
                result = request
        if bridge.wait(timeout=8) or result is None:
            raise ValueError('Installed browser could not render the scoped page')
        return result


def encode(body):
    return b64encode(body).decode('ascii')
