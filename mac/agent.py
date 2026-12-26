#!/usr/bin/env python3
"""Record macOS foreground application sessions to Google Calendar."""
import argparse
import base64
import datetime as dt
import hashlib
import http.server
import json
import os
import re
from pathlib import Path
import secrets
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
import webbrowser

CONFIG_DIR = Path.home() / '.config/app-usage-logger'
DATA_DIR = Path.home() / '.local/share/app-usage-logger'
CONFIG = CONFIG_DIR / 'config.json'
TOKEN = CONFIG_DIR / 'token.json'
QUEUE = DATA_DIR / 'queue.jsonl'
BROWSER_STATE = DATA_DIR / 'browser-state.json'
BROWSER_PORT = 8765
SOURCE = 'app-usage-logger-mac'
BROWSERS = {'safari': 'safari', 'google chrome': 'chrome', 'arc': 'arc', 'brave browser': 'brave', 'microsoft edge': 'edge', 'yab': 'yab'}


def run_command(args, timeout=5):
    try:
        return subprocess.run(args, check=True, capture_output=True, text=True, timeout=timeout).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return ''


def frontmost():
    asn = run_command(['/usr/bin/lsappinfo', 'front'])
    out = run_command(['/usr/bin/lsappinfo', 'info', '-only', 'name', '-only', 'bundleid', '-only', 'pid', '-only', 'bundlepath', asn]) if asn else ''
    name = ''
    bundle = ''
    pid = ''
    bundle_path = ''
    for line in out.splitlines():
        low = line.lower()
        if 'bundleid' in low or 'cfbundleidentifier' in low:
            bundle = line.split('=', 1)[-1].strip().strip('"')
        elif 'bundle path' in low or 'bundlepath' in low:
            bundle_path = line.split('=', 1)[-1].strip().strip('"')
        elif low.strip().startswith('pid'):
            match = re.search(r'\d+', line.split('=', 1)[-1])
            pid = match.group(0) if match else ''
        elif 'name' in low:
            name = line.split('=', 1)[-1].strip().strip('"')
    # lsappinfoのnameは実行ファイル名のことがあるため、表示名はSystem Eventsを優先する。
    display = run_command(['/usr/bin/osascript', '-e', 'tell application "System Events" to get name of first application process whose frontmost is true'])
    return display or name or 'Unknown', bundle, pid, bundle_path


def window_title(app):
    script = 'tell application "System Events" to tell (first application process whose frontmost is true) to get name of front window'
    return run_command(['/usr/bin/osascript', '-e', script])


def path_class(domain, path):
    """URLパスを、通知・タイムライン等の判別に必要な粒度へ落とす。クエリは捨てる。"""
    parts = [x for x in (path or '').split('/') if x]
    if not parts:
        return ''
    if domain in ('x.com', 'twitter.com'):
        if parts[0] == 'i' and len(parts) > 1:
            return 'i/' + parts[1]
        return parts[0]
    return parts[0]


SENSITIVE_PARAMS = {'token', 'access_token', 'refresh_token', 'api_key', 'apikey', 'key', 'secret', 'password', 'code', 'auth', 'session'}


def redact_url(raw):
    try:
        u = urllib.parse.urlparse(raw)
        pairs = urllib.parse.parse_qsl(u.query, keep_blank_values=True)
        query = urllib.parse.urlencode([(k, 'REDACTED' if k.lower() in SENSITIVE_PARAMS else v) for k, v in pairs])
        return urllib.parse.urlunparse(u._replace(query=query))
    except ValueError:
        return raw


def parse_url(raw):
    try:
        u = urllib.parse.urlparse(raw)
        domain = (u.hostname or '').lower().removeprefix('www.')
        return domain, path_class(domain, u.path)
    except ValueError:
        return '', ''


def fresh_browser_domain(now=None):
    """ブラウザ拡張が送ったドメインとパス分類が新しければ返す。"""
    try:
        state = json.loads(BROWSER_STATE.read_text())
        age = (now or time.time()) - float(state.get('ts', 0))
        if 0 <= age <= 20:
            domain = str(state.get('domain', '')).lower().removeprefix('www.')
            return domain, path_class(domain, str(state.get('path', ''))), str(state.get('url', ''))
    except (OSError, ValueError, TypeError):
        pass
    return '', '', ''


def start_browser_server():
    """ブラウザ拡張からのドメイン通知を受けるローカルサーバ。"""
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_POST(self):
            if self.path != '/domain':
                self.send_error(404); return
            try:
                length = min(int(self.headers.get('Content-Length', 0)), 4096)
                data = json.loads(self.rfile.read(length) or b'{}')
                domain = str(data.get('domain', '')).lower().removeprefix('www.')
                DATA_DIR.mkdir(parents=True, exist_ok=True)
                BROWSER_STATE.write_text(json.dumps({'domain': domain, 'path': str(data.get('path', ''))[:200], 'url': str(data.get('url', ''))[:2000], 'ts': time.time()}))
                self.send_response(204); self.end_headers()
            except (ValueError, TypeError, OSError):
                self.send_error(400)
        def log_message(self, *_): pass
    try:
        server = http.server.HTTPServer(('127.0.0.1', BROWSER_PORT), Handler)
    except OSError as e:
        print(f'browser server failed: {e}', file=sys.stderr, flush=True)
        return
    threading.Thread(target=server.serve_forever, daemon=True).start()


TITLE_DOMAINS = [
    (' - YouTube', 'youtube.com'), ('YouTube', 'youtube.com'),
    (' / X', 'x.com'), ('Instagram', 'instagram.com'),
    ('GitHub', 'github.com'), ('Google カレンダー', 'calendar.google.com'),
    ('Gmail', 'mail.google.com'),
]


def domain_from_title(title):
    for suffix, domain in TITLE_DOMAINS:
        if title == suffix or title.endswith(suffix):
            return domain
    return ''


def url_info_for(app, title=''):
    browser = BROWSERS.get(app.lower())
    if not browser:
        return '', '', ''
    fresh = fresh_browser_domain()
    if fresh[0]:
        return fresh
    scripts = {
        'safari': 'tell application "Safari" to get URL of current tab of front window',
        'chrome': 'tell application "Google Chrome" to get URL of active tab of front window',
        'arc': 'tell application "Arc" to get URL of active tab of front window',
        'brave': 'tell application "Brave Browser" to get URL of active tab of front window',
        'edge': 'tell application "Microsoft Edge" to get URL of active tab of front window',
    }
    if browser == 'yab':
        # YabのAppleScript対応は未確認のため、候補を順に試して失敗したら空にする。
        raw = ''
        for script in ('tell application "Yab" to get URL of active tab of front window',
                       'tell application "Yab" to get URL of current tab of front window',
                       'tell application "Yab" to get URL of front document'):
            raw = run_command(['/usr/bin/osascript', '-e', script], timeout=2)
            if raw.startswith('http'):
                break
    else:
        raw = run_command(['/usr/bin/osascript', '-e', scripts[browser]])
    domain, path = parse_url(raw)
    if not domain:
        domain = domain_from_title(title)
        return domain, path, ''
    return domain, path, redact_url(raw.strip())


def window_bounds():
    script = ('tell application "System Events" to tell (first application process whose frontmost is true) '
              'to get {position, size} of front window')
    return run_command(['/usr/bin/osascript', '-e', script])


def power_state():
    raw = run_command(['/usr/bin/pmset', '-g', 'batt'])
    first = raw.splitlines()[0] if raw else ''
    if 'AC Power' in first:
        source = 'ac'
    elif 'Battery Power' in first:
        source = 'battery'
    else:
        source = ''
    percent = ''
    for line in raw.splitlines():
        if '%' in line:
            percent = line.split('%')[0].rsplit(None, 1)[-1] + '%'
            break
    return source, percent


FOCUS_NAMES = {
    'com.apple.focus.work': '仕事',
    'com.apple.focus.personal-time': 'パーソナル',
    'com.apple.focus.sleep-mode': '睡眠',
    'com.apple.donotdisturb.mode.default': 'おやすみモード',
    'com.apple.focus.driving': '運転',
    'com.apple.focus.fitness': 'フィットネス',
    'com.apple.focus.gaming': 'ゲーム',
    'com.apple.focus.mindfulness': 'マインドフルネス',
    'com.apple.focus.reading': '読書',
}


def focus_mode():
    """集中モードの状態をDoNotDisturbのAssertionsから読む。取れなければ空。"""
    path = Path.home() / 'Library/DoNotDisturb/DB/Assertions.json'
    try:
        data = json.loads(path.read_text())
        records = data['data'][0].get('storeAssertionRecords') or []
        if not records:
            return 'off'
        details = records[-1].get('assertionDetails') or {}
        mode_id = details.get('assertionModeIdentifier') or ''
        if not mode_id:
            match = re.search(r'com\.apple\.(?:focus|donotdisturb)[\w.-]*', json.dumps(records[-1]))
            mode_id = match.group(0) if match else ''
        return FOCUS_NAMES.get(mode_id, mode_id or 'on')
    except (OSError, ValueError, KeyError, IndexError, TypeError):
        return ''


def parse_bounds(raw):
    try:
        nums = [int(float(x.strip())) for x in raw.split(',')]
        if len(nums) == 4:
            return nums
    except (ValueError, AttributeError):
        pass
    return []


def idle_seconds():
    raw = run_command(['/usr/sbin/ioreg', '-c', 'IOHIDSystem'])
    for line in raw.splitlines():
        if 'HIDIdleTime' in line:
            try:
                return int(line.split('=', 1)[1].strip()) / 1_000_000_000
            except (ValueError, IndexError):
                break
    return 0.0


def segment_id(start, app, app_id, domain):
    seed = '\0'.join((start, app, app_id, domain)).encode()
    return hashlib.sha256(seed).hexdigest()


def event_id(seg_id):
    # base64.b32hexencodeはPython 3.10以降のため、macOS標準の3.9でも動くよう変換する。
    encoded = base64.b32encode(hashlib.sha256(seg_id.encode()).digest()).decode().rstrip('=')
    table = str.maketrans('ABCDEFGHIJKLMNOPQRSTUVWXYZ234567', '0123456789ABCDEFGHIJKLMNOPQRSTUV')
    return encoded.translate(table).lower()


class Segmenter:
    def __init__(self, device='mac'):
        self.device = device
        self.current = None

    def sample(self, now, app, app_id, domain='', title='', idle=0, path='', url='', extra=None):
        # 無操作120秒以上は別区間にし、集計側で除外できるようにする。
        key = (app, app_id, domain, path, idle >= 120)
        closed = None
        if self.current and self.current['key'] != key:
            closed = self.close(now)
        if self.current is None:
            self.current = {'key': key, 'start': now, 'app': app, 'app_id': app_id,
                            'domain': domain, 'path': path, 'url': url, 'extra': extra or {}, 'title': title or '', 'title_changes': 0,
                            'idle_sec': max(0, int(idle))}
        else:
            cur = self.current
            if url:
                cur['url'] = url
            if extra:
                cur['extra'].update(extra)
            if title and title != cur['title']:
                if cur['title']:
                    cur['title_changes'] += 1
                cur['title'] = title
            cur['idle_sec'] = max(cur['idle_sec'], max(0, int(idle)))
        return closed

    def close(self, end):
        cur = self.current
        if not cur:
            return None
        self.current = None
        if (end - cur['start']).total_seconds() < 1:
            return None
        start = cur['start'].astimezone(dt.timezone.utc)
        end = end.astimezone(dt.timezone.utc)
        seg_id = segment_id(start.isoformat(), cur['app'], cur['app_id'], cur['domain'])
        summary = cur['domain'] or cur['app'] or 'Unknown'
        details = {'device': self.device, 'app': cur['app'], 'app_id': cur['app_id'],
                   'domain': cur['domain'], 'path': cur['path'], 'url': cur['url'],
                   'window_title': cur['title'], 'title_changes': cur['title_changes'],
                   'idle_sec': cur['idle_sec'], 'lock_state': 'unknown', 'source': SOURCE, 'segment_id': seg_id}
        details.update(cur['extra'])
        description = '\n'.join(f'{k}={v}' for k, v in details.items())
        return {'id': event_id(seg_id), 'summary': summary, 'description': description,
                'start': {'dateTime': start.isoformat()}, 'end': {'dateTime': end.isoformat()},
                'extendedProperties': {'private': {'device': self.device, 'app_id': cur['app_id'],
                    'domain': cur['domain'], 'path': cur['path'], 'source': SOURCE, 'segment_id': seg_id,
                    'focus_mode': str(cur['extra'].get('focus_mode', '')),
                    'battery': str(cur['extra'].get('battery', '')),
                    'idle_sec': str(cur['idle_sec'])}}}


def config():
    return json.loads(CONFIG.read_text())


def save_token(data):
    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
    TOKEN.write_text(json.dumps(data, indent=2) + '\n')
    TOKEN.chmod(0o600)


def oauth_auth(cfg):
    state = secrets.token_urlsafe(24)
    result = {}
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            query = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            if query.get('state', [''])[0] != state:
                self.send_error(400, 'Invalid state'); return
            result.update({k: v[0] for k, v in query.items()})
            self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.end_headers()
            self.wfile.write('認証が完了しました。このタブを閉じてください。'.encode())
        def log_message(self, *_): pass
    server = http.server.HTTPServer(('127.0.0.1', 0), Handler)
    redirect = f'http://127.0.0.1:{server.server_port}/callback'
    params = {'client_id': cfg['client_id'], 'redirect_uri': redirect, 'response_type': 'code',
              'scope': 'https://www.googleapis.com/auth/calendar.events', 'access_type': 'offline',
              'prompt': 'consent', 'state': state}
    webbrowser.open('https://accounts.google.com/o/oauth2/v2/auth?' + urllib.parse.urlencode(params))
    server.handle_request(); server.server_close()
    if 'code' not in result:
        raise RuntimeError('認可コードを受け取れませんでした')
    body = urllib.parse.urlencode({'code': result['code'], 'client_id': cfg['client_id'],
        'client_secret': cfg['client_secret'], 'redirect_uri': redirect, 'grant_type': 'authorization_code'}).encode()
    req = urllib.request.Request('https://oauth2.googleapis.com/token', data=body)
    data = json.loads(urllib.request.urlopen(req, timeout=20).read())
    data['expires_at'] = time.time() + data.get('expires_in', 3600)
    save_token(data)


def access_token(cfg):
    tok = json.loads(TOKEN.read_text())
    if tok.get('expires_at', 0) > time.time() + 60 and tok.get('access_token'):
        return tok['access_token']
    body = urllib.parse.urlencode({'client_id': cfg['client_id'], 'client_secret': cfg['client_secret'],
        'refresh_token': tok['refresh_token'], 'grant_type': 'refresh_token'}).encode()
    req = urllib.request.Request('https://oauth2.googleapis.com/token', data=body)
    fresh = json.loads(urllib.request.urlopen(req, timeout=20).read())
    tok.update(fresh); tok['expires_at'] = time.time() + fresh.get('expires_in', 3600)
    save_token(tok)
    return tok['access_token']


def append_queue(event):
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    with QUEUE.open('a') as f:
        f.write(json.dumps(event, ensure_ascii=False) + '\n')


def flush():
    cfg = config(); token = access_token(cfg)
    if not QUEUE.exists(): return 0
    events = [json.loads(line) for line in QUEUE.read_text().splitlines() if line.strip()]
    remaining = []
    for ev in events:
        url = 'https://www.googleapis.com/calendar/v3/calendars/' + urllib.parse.quote(cfg['calendar_id'], safe='') + '/events'
        req = urllib.request.Request(url, data=json.dumps(ev).encode(), headers={'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'}, method='POST')
        try:
            urllib.request.urlopen(req, timeout=20).read()
        except urllib.error.HTTPError as e:
            if e.code != 409:
                remaining.append(ev)
        except (OSError, urllib.error.URLError):
            remaining.append(ev)
    tmp = QUEUE.with_suffix('.tmp')
    tmp.write_text(''.join(json.dumps(ev, ensure_ascii=False) + '\n' for ev in remaining))
    tmp.replace(QUEUE)
    return len(events) - len(remaining)


def sample_once():
    app, app_id, pid, bundle_path = frontmost()
    title = window_title(app)
    domain, path, url = url_info_for(app, title)
    source, percent = power_state()
    print(json.dumps({'app': app, 'app_id': app_id, 'pid': pid, 'bundle_path': bundle_path,
        'window_title': title, 'window_bounds': parse_bounds(window_bounds()), 'domain': domain, 'path': path,
        'url': url, 'power_source': source, 'battery': percent, 'focus_mode': focus_mode(),
        'idle_sec': idle_seconds()}, ensure_ascii=False, indent=2))


def run_loop():
    start_browser_server()
    try:
        device = config().get('device_name', 'mac')
    except Exception:
        device = 'mac'
    seg = Segmenter(device=device); last_flush = time.monotonic()
    try:
        while True:
            now = dt.datetime.now().astimezone(); app, app_id, pid, bundle_path = frontmost()
            title = window_title(app)
            domain, path, url = url_info_for(app, title)
            source, percent = power_state()
            bounds = parse_bounds(window_bounds())
            extra = {'pid': pid, 'bundle_path': bundle_path, 'focus_mode': focus_mode(),
                     'power_source': source, 'battery': percent}
            if bounds:
                extra.update({'window_x': bounds[0], 'window_y': bounds[1],
                              'window_w': bounds[2], 'window_h': bounds[3]})
            closed = seg.sample(now, app, app_id, domain, title, idle_seconds(), path=path, url=url, extra=extra)
            if closed: append_queue(closed)
            count = sum(1 for line in QUEUE.read_text().splitlines() if line.strip()) if QUEUE.exists() else 0
            if count >= 50 or time.monotonic() - last_flush >= 300:
                try:
                    flush()
                except Exception as e:  # 認証未完了・オフライン時はキューに残して継続
                    print(f'flush failed: {e}', file=sys.stderr, flush=True)
                last_flush = time.monotonic()
            time.sleep(5)
    except KeyboardInterrupt:
        closed = seg.close(dt.datetime.now().astimezone())
        if closed: append_queue(closed)


def ax_trusted(prompt=False):
    """アクセシビリティ権限の有無。prompt=Trueで要求ダイアログを出す。"""
    try:
        import ctypes
        ax = ctypes.cdll.LoadLibrary('/System/Library/Frameworks/ApplicationServices.framework/ApplicationServices')
        if not prompt:
            return bool(ax.AXIsProcessTrusted())
        cf = ctypes.cdll.LoadLibrary('/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation')
        cf.CFStringCreateWithCString.restype = ctypes.c_void_p
        key = cf.CFStringCreateWithCString(None, b'AXTrustedCheckOptionPrompt', 0x08000100)
        cf.CFDictionaryCreate.restype = ctypes.c_void_p
        true_value = ctypes.c_void_p.in_dll(cf, 'kCFBooleanTrue').value
        opts = cf.CFDictionaryCreate(None, [key], [true_value], 1, None, None)
        return bool(ax.AXIsProcessTrustedWithOptions(ctypes.c_void_p(opts)))
    except Exception:
        return False


def setup_permissions():
    print('アクセシビリティ権限:', '許可済み' if ax_trusted() else '未許可（要求ダイアログを出します）')
    if not ax_trusted():
        ax_trusted(prompt=True)
        print('ダイアログで「システム設定を開く」を選び、python3のスイッチをオンにしてください。')
    focus_file = Path.home() / 'Library/DoNotDisturb/DB/Assertions.json'
    try:
        focus_file.read_text()
        print('集中モード状態ファイル: 読めます')
    except OSError:
        print('集中モード状態ファイル: 読めません。フルディスクアクセスへ /usr/bin/python3 を追加してください。')
        subprocess.run(['open', 'x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles'], check=False)
    title = window_title('')
    print('ウィンドウタイトル取得:', 'OK' if title else '空（アクセシビリティ許可後に再確認）')


def main():
    p = argparse.ArgumentParser(); p.add_argument('command', choices=['auth', 'run', 'once', 'flush', 'setup-permissions']); args = p.parse_args()
    if args.command == 'auth': oauth_auth(config())
    elif args.command == 'run': run_loop()
    elif args.command == 'once': sample_once()
    elif args.command == 'setup-permissions': setup_permissions()
    else: print(f'送信済み: {flush()} 件')

if __name__ == '__main__': main()
