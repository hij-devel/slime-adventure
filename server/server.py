#!/usr/bin/env python3
"""슬라임 어드벤처 계정/저장 슬롯 API (표준 라이브러리만 사용).

- 회원가입/로그인(아이디 + 비밀번호 + 닉네임), 계정당 저장 슬롯 3개
- 비밀번호는 PBKDF2-SHA256(솔트, 20만 회)로 해시해 저장하고, 로그인 토큰은 해시만 저장합니다.
"""
import hashlib, hmac, json, os, re, secrets, sqlite3, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB_PATH = os.environ.get('DB_PATH', '/data/slime.db')
PORT = int(os.environ.get('PORT', '8000'))
SESSION_DAYS = 30
PBKDF2_ITER = 200_000
MAX_SLOT_BYTES = 1_500_000
ID_RE = re.compile(r'^[a-z0-9_]{4,20}$')
NICK_RE = re.compile(r'^[0-9A-Za-z가-힣ㄱ-ㅎㅏ-ㅣ_\- ]{2,12}$')

os.makedirs(os.path.dirname(DB_PATH) or '.', exist_ok=True)


def db():
    c = sqlite3.connect(DB_PATH, timeout=15)
    c.row_factory = sqlite3.Row
    return c


with db() as c:
    c.executescript('''
    CREATE TABLE IF NOT EXISTS users(
      id TEXT PRIMARY KEY, nick TEXT NOT NULL, salt BLOB NOT NULL, pwhash BLOB NOT NULL, created INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS sessions(
      th TEXT PRIMARY KEY, uid TEXT NOT NULL, exp INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS slots(
      uid TEXT NOT NULL, slot INTEGER NOT NULL, data TEXT NOT NULL,
      level INTEGER, jelly INTEGER, updated INTEGER NOT NULL, PRIMARY KEY(uid, slot));
    ''')

# ---------------- 간단한 요청 제한 (메모리) ----------------
_rl = {}
_rl_lock = threading.Lock()


def allow(key, limit, window):
    now = time.time()
    with _rl_lock:
        arr = [t for t in _rl.get(key, []) if now - t < window]
        if len(arr) >= limit:
            _rl[key] = arr
            return False
        arr.append(now)
        _rl[key] = arr
        if len(_rl) > 20000:
            for k in list(_rl)[:5000]:
                _rl.pop(k, None)
        return True


_fails = {}  # id -> (횟수, 잠금해제시각)


def locked(uid):
    n, until = _fails.get(uid, (0, 0))
    return time.time() < until


def fail(uid):
    n, until = _fails.get(uid, (0, 0))
    n += 1
    _fails[uid] = (n, time.time() + 300 if n >= 5 else 0)
    if n >= 5:
        _fails[uid] = (0, time.time() + 300)


def hash_pw(pw, salt):
    return hashlib.pbkdf2_hmac('sha256', pw.encode('utf-8'), salt, PBKDF2_ITER)


def new_session(conn, uid):
    tok = secrets.token_urlsafe(32)
    th = hashlib.sha256(tok.encode()).hexdigest()
    now = int(time.time())
    conn.execute('DELETE FROM sessions WHERE exp<?', (now,))
    conn.execute('INSERT INTO sessions(th,uid,exp) VALUES(?,?,?)', (th, uid, now + SESSION_DAYS * 86400))
    return tok


class ApiError(Exception):
    def __init__(self, code, msg):
        self.code, self.msg = code, msg


class Handler(BaseHTTPRequestHandler):
    server_version = 'SlimeAPI'
    protocol_version = 'HTTP/1.1'

    def log_message(self, fmt, *args):  # 비밀번호/토큰이 로그에 남지 않도록 경로만 기록
        sys.stdout.write('%s %s\n' % (self.command, self.path.split('?')[0]))
        sys.stdout.flush()

    # ---- 유틸 ----
    def ip(self):
        xff = self.headers.get('X-Forwarded-For', '')
        return (xff.split(',')[0].strip() if xff else self.client_address[0]) or '?'

    def send_json(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode('utf-8')
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.end_headers()
        self.wfile.write(data)

    def read_body(self, limit):
        # 본문은 요청 시작 시 한 번에 읽어 둔다 (keep-alive 연결에서 남은 바이트가 다음 요청을 깨뜨리지 않도록)
        if len(self._raw) > limit:
            raise ApiError(413, '저장 데이터가 너무 커요.')
        return self._raw

    def read_json(self, limit=4096):
        raw = self.read_body(limit)
        try:
            obj = json.loads(raw.decode('utf-8') or '{}')
        except Exception:
            raise ApiError(400, '잘못된 요청이에요.')
        if not isinstance(obj, dict):
            raise ApiError(400, '잘못된 요청이에요.')
        return obj

    def user(self, conn):
        h = self.headers.get('Authorization', '')
        if not h.startswith('Bearer '):
            raise ApiError(401, '로그인이 필요해요.')
        th = hashlib.sha256(h[7:].strip().encode()).hexdigest()
        row = conn.execute('SELECT s.uid, u.nick FROM sessions s JOIN users u ON u.id=s.uid WHERE s.th=? AND s.exp>?',
                           (th, int(time.time()))).fetchone()
        if not row:
            raise ApiError(401, '로그인이 만료되었어요. 다시 로그인해 주세요.')
        return row['uid'], row['nick'], th

    # ---- 라우팅 ----
    def handle_any(self, method):
        try:
            try:
                n = int(self.headers.get('Content-Length', '0') or 0)
            except ValueError:
                n = -1
            if n < 0 or n > MAX_SLOT_BYTES:
                self.close_connection = True
                raise ApiError(413, '요청이 너무 커요.')
            self._raw = self.rfile.read(n) if n else b''
            path = self.path.split('?')[0].rstrip('/')
            if method == 'POST' and path == '/api/register':
                return self.register()
            if method == 'POST' and path == '/api/login':
                return self.login()
            with db() as conn:
                if method == 'POST' and path == '/api/logout':
                    uid, nick, th = self.user(conn)
                    conn.execute('DELETE FROM sessions WHERE th=?', (th,))
                    return self.send_json(200, {'ok': True})
                if method == 'GET' and path == '/api/me':
                    uid, nick, th = self.user(conn)
                    return self.send_json(200, {'id': uid, 'nick': nick})
                if method == 'GET' and path == '/api/slots':
                    uid, nick, th = self.user(conn)
                    rows = {r['slot']: r for r in conn.execute(
                        'SELECT slot,level,jelly,updated FROM slots WHERE uid=?', (uid,))}
                    return self.send_json(200, {'slots': [
                        ({'slot': i, 'level': rows[i]['level'], 'jelly': rows[i]['jelly'], 'updated': rows[i]['updated']}
                         if i in rows else {'slot': i, 'empty': True}) for i in (1, 2, 3)]})
                m = re.match(r'^/api/slots/([123])$', path)
                if m:
                    slot = int(m.group(1))
                    uid, nick, th = self.user(conn)
                    if method == 'GET':
                        r = conn.execute('SELECT data FROM slots WHERE uid=? AND slot=?', (uid, slot)).fetchone()
                        if not r:
                            raise ApiError(404, '비어 있는 슬롯이에요.')
                        data = r['data'].encode('utf-8')
                        self.send_response(200)
                        self.send_header('Content-Type', 'application/json; charset=utf-8')
                        self.send_header('Content-Length', str(len(data)))
                        self.send_header('Cache-Control', 'no-store')
                        self.end_headers()
                        self.wfile.write(data)
                        return
                    if method == 'PUT':
                        if not allow('save:' + uid, 60, 60):
                            raise ApiError(429, '저장 요청이 너무 많아요. 잠시 후 다시 시도해 주세요.')
                        raw = self.read_body(MAX_SLOT_BYTES)
                        try:
                            obj = json.loads(raw.decode('utf-8'))
                            p = obj['P']
                            assert isinstance(obj, dict) and isinstance(p, dict)
                            level = int(p.get('level', 1))
                            jelly = int(p.get('jelly', 0))
                        except Exception:
                            raise ApiError(400, '올바른 저장 데이터가 아니에요.')
                        conn.execute('INSERT INTO slots(uid,slot,data,level,jelly,updated) VALUES(?,?,?,?,?,?) '
                                     'ON CONFLICT(uid,slot) DO UPDATE SET data=excluded.data, level=excluded.level, '
                                     'jelly=excluded.jelly, updated=excluded.updated',
                                     (uid, slot, raw.decode('utf-8'), level, jelly, int(time.time())))
                        return self.send_json(200, {'ok': True, 'updated': int(time.time())})
                    if method == 'DELETE':
                        conn.execute('DELETE FROM slots WHERE uid=? AND slot=?', (uid, slot))
                        return self.send_json(200, {'ok': True})
            raise ApiError(404, '찾을 수 없어요.')
        except ApiError as e:
            self.send_json(e.code, {'error': e.msg})
        except Exception as e:  # noqa
            sys.stdout.write('ERROR %r\n' % (e,))
            sys.stdout.flush()
            try:
                self.send_json(500, {'error': '서버 오류가 났어요.'})
            except Exception:
                pass

    def register(self):
        ip = self.ip()
        if not allow('reg:' + ip, 10, 3600):
            raise ApiError(429, '가입 시도가 너무 많아요. 잠시 후 다시 시도해 주세요.')
        b = self.read_json()
        uid = str(b.get('id', '')).strip().lower()
        pw = str(b.get('pw', ''))
        nick = str(b.get('nick', '')).strip()
        if not ID_RE.match(uid):
            raise ApiError(400, '아이디는 영문 소문자/숫자/_ 4~20자로 만들어 주세요.')
        if not (6 <= len(pw) <= 64):
            raise ApiError(400, '비밀번호는 6~64자로 만들어 주세요.')
        if not NICK_RE.match(nick) or not nick.strip():
            raise ApiError(400, '닉네임은 한글/영문/숫자 2~12자로 만들어 주세요.')
        salt = secrets.token_bytes(16)
        ph = hash_pw(pw, salt)
        with db() as conn:
            try:
                conn.execute('INSERT INTO users(id,nick,salt,pwhash,created) VALUES(?,?,?,?,?)',
                             (uid, nick, salt, ph, int(time.time())))
            except sqlite3.IntegrityError:
                raise ApiError(409, '이미 사용 중인 아이디예요.')
            tok = new_session(conn, uid)
        self.send_json(200, {'token': tok, 'id': uid, 'nick': nick})

    def login(self):
        ip = self.ip()
        if not allow('login:' + ip, 30, 600):
            raise ApiError(429, '로그인 시도가 너무 많아요. 잠시 후 다시 시도해 주세요.')
        b = self.read_json()
        uid = str(b.get('id', '')).strip().lower()
        pw = str(b.get('pw', ''))[:200]
        if locked(uid):
            raise ApiError(429, '비밀번호를 여러 번 틀려서 5분간 잠겼어요.')
        with db() as conn:
            row = conn.execute('SELECT * FROM users WHERE id=?', (uid,)).fetchone()
            salt = row['salt'] if row else b'\0' * 16
            ph = hash_pw(pw, salt)  # 존재하지 않는 아이디도 같은 시간이 걸리도록
            if not row or not hmac.compare_digest(ph, row['pwhash']):
                fail(uid)
                raise ApiError(401, '아이디 또는 비밀번호가 올바르지 않아요.')
            _fails.pop(uid, None)
            tok = new_session(conn, uid)
        self.send_json(200, {'token': tok, 'id': uid, 'nick': row['nick']})

    def do_GET(self): self.handle_any('GET')
    def do_POST(self): self.handle_any('POST')
    def do_PUT(self): self.handle_any('PUT')
    def do_DELETE(self): self.handle_any('DELETE')


if __name__ == '__main__':
    srv = ThreadingHTTPServer(('0.0.0.0', PORT), Handler)
    srv.daemon_threads = True
    print('slime api on', PORT, flush=True)
    srv.serve_forever()
