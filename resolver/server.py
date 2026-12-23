"""BeatDrop optional HTTPS QR resolver. Run behind a trusted TLS reverse proxy.
SQLite is authoritative; no file bytes, device URI, or Google credentials are received.
"""
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
import threading
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

try:
    import registration_page
except ImportError:  # package-style import in tests
    from . import registration_page  # type: ignore

DB = os.environ.get("BEATDROP_DB", "beatdrop.sqlite3")
CREATE_KEY = os.environ.get("BEATDROP_CREATE_KEY", "")
TOKEN = re.compile(r"[A-Za-z0-9_-]{32,64}\Z")
PHONE = re.compile(r"\+[1-9][0-9]{7,14}\Z")
TTL = 7 * 24 * 3600
MAX_RECIPIENTS = 50
VAPID_PUBLIC = os.environ.get('BEATDROP_VAPID_PUBLIC','')
VAPID_PRIVATE = os.environ.get('BEATDROP_VAPID_PRIVATE','')
VAPID_SUBJECT = os.environ.get('BEATDROP_VAPID_SUBJECT','')
PUSH_HOSTS = {'fcm.googleapis.com','updates.push.services.mozilla.com','web.push.apple.com','wns2-bl2p.notify.windows.com'}
LINK = re.compile(r"https://(?:photos\.app\.goo\.gl/[A-Za-z0-9_-]+/?|photos\.google\.com/share/[A-Za-z0-9_-]+/?(?:\?key=[A-Za-z0-9_-]+)?)\Z")
DRIVE_LINK = re.compile(r"https://drive\.google\.com/file/d/[A-Za-z0-9_-]{1,200}/view(?:\?resourcekey=[A-Za-z0-9_-]{1,200})?\Z")

@contextmanager
def db():
    conn = sqlite3.connect(DB, timeout=10)
    try:
        conn.execute("PRAGMA foreign_keys=ON")
        with conn:
            yield conn
    finally:
        conn.close()

def init():
    with db() as c:
        c.execute("CREATE TABLE IF NOT EXISTS videos(token TEXT PRIMARY KEY, owner_hash TEXT NOT NULL, expiry INTEGER NOT NULL, link TEXT, revoked INTEGER NOT NULL DEFAULT 0)")
        c.execute("CREATE TABLE IF NOT EXISTS qr_only(token TEXT PRIMARY KEY REFERENCES videos(token) ON DELETE CASCADE)")
        c.execute("CREATE TABLE IF NOT EXISTS recipients(token TEXT REFERENCES videos(token) ON DELETE CASCADE, phone TEXT NOT NULL, PRIMARY KEY(token,phone))")
        c.execute("CREATE TABLE IF NOT EXISTS registration_qr(token TEXT PRIMARY KEY REFERENCES videos(token) ON DELETE CASCADE, public_key TEXT NOT NULL)")
        c.execute("CREATE TABLE IF NOT EXISTS registrations(token TEXT REFERENCES videos(token) ON DELETE CASCADE, ephemeral_key TEXT NOT NULL, iv TEXT NOT NULL, ciphertext TEXT NOT NULL, received_at INTEGER NOT NULL)")
        c.execute("CREATE TABLE IF NOT EXISTS pushes(token TEXT REFERENCES videos(token) ON DELETE CASCADE, endpoint TEXT NOT NULL, subscription TEXT NOT NULL, sent INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0, next_attempt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(token,endpoint))")

def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()

def video(c, token):
    c.execute("DELETE FROM videos WHERE expiry <= ?", (int(time.time()),))
    row = c.execute("SELECT owner_hash,link,revoked FROM videos WHERE token=?", (token,)).fetchone()
    if row is None or row[2]:
        raise ApiError(404, "Unavailable or expired")
    return row

class ApiError(Exception):
    def __init__(self, status, message):
        self.status, self.message = status, message

def check_token(token):
    if not TOKEN.fullmatch(token):
        raise ApiError(404, "Not found")

def owner(c, token, secret, include_revoked=False):
    if include_revoked:
        row = c.execute("SELECT owner_hash,link,revoked FROM videos WHERE token=? AND expiry>?",
                        (token, int(time.time()))).fetchone()
        if row is None:
            raise ApiError(404, "Not found")
    else:
        row = video(c, token)
    if not TOKEN.fullmatch(secret) or not hmac.compare_digest(row[0], digest(secret)):
        raise ApiError(404, "Not found")
    return row

def is_qr_only(c, token):
    return c.execute("SELECT 1 FROM qr_only WHERE token=?", (token,)).fetchone() is not None

SPKI_PREFIX = base64.urlsafe_b64decode("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE" + "==")

def _b64u_bytes(value, minimum, maximum):
    if not isinstance(value, str) or len(value) > 4096:
        return None
    try:
        raw = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
    except Exception:
        return None
    if not minimum <= len(raw) <= maximum:
        return None
    if base64.urlsafe_b64encode(raw).decode().rstrip("=") != value:
        return None
    return raw

def is_public_key(value):
    raw = _b64u_bytes(value, 91, 91)
    return raw is not None and raw[:len(SPKI_PREFIX)] == SPKI_PREFIX

def registration_key(c, token):
    row = c.execute("SELECT public_key FROM registration_qr WHERE token=?", (token,)).fetchone()
    return row[0] if row else None

def reserve(token, secret, key, qr_only=False, public_key=None):
    check_token(token)
    if not TOKEN.fullmatch(secret):
        raise ApiError(400, "Invalid owner key")
    if CREATE_KEY and not hmac.compare_digest(key, CREATE_KEY):
        raise ApiError(403, "Registration disabled or unauthorized")
    if public_key is not None and not is_public_key(public_key):
        raise ApiError(400, "Invalid public key")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        c.execute("DELETE FROM videos WHERE expiry <= ?", (int(time.time()),))
        inserted = c.execute("INSERT OR IGNORE INTO videos(token,owner_hash,expiry) VALUES(?,?,?)",
                  (token,digest(secret),int(time.time())+TTL))
        owner(c,token,secret)
        if inserted.rowcount and qr_only:
            c.execute("INSERT INTO qr_only VALUES(?)", (token,))
        if inserted.rowcount and public_key is not None:
            c.execute("INSERT INTO registration_qr VALUES(?,?)", (token, public_key))
        if qr_only != is_qr_only(c, token):
            raise ApiError(409, "QR mode cannot change")
        existing_key = registration_key(c, token)
        if (public_key is None) != (existing_key is None):
            raise ApiError(409, "QR mode cannot change")
        if public_key is not None and existing_key != public_key:
            raise ApiError(409, "QR already reserved")
    if public_key is not None:
        return {"reserved": True, "registration": True}
    return {"reserved": True, "qrOnly": True} if qr_only else {"reserved": True}

def register(token, phone, consent):
    check_token(token)
    if consent is not True or not isinstance(phone,str) or not PHONE.fullmatch(phone):
        raise ApiError(400, "Enter an international phone number and consent")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        row = video(c,token)
        if is_qr_only(c, token) or registration_key(c, token) is not None:
            raise ApiError(404, "Registration unavailable")
        if row[1]:
            return {"ready": True, "link": row[1]}
        exists = c.execute("SELECT 1 FROM recipients WHERE token=? AND phone=?", (token,phone)).fetchone()
        if not exists and c.execute("SELECT COUNT(*) FROM recipients WHERE token=?", (token,)).fetchone()[0] >= MAX_RECIPIENTS:
            raise ApiError(409, "Registration full")
        c.execute("INSERT OR IGNORE INTO recipients VALUES(?,?)", (token,phone))
    return {"registered": True}

def register_encrypted(token, ephemeral_key, iv, ciphertext):
    """Store a recipient registration encrypted to BeatDrop's per-QR key.

    The resolver cannot read the channel or identifier inside; consent is
    inside the ciphertext and verified by BeatDrop after decryption.
    """
    check_token(token)
    if not is_public_key(ephemeral_key) or _b64u_bytes(iv, 12, 12) is None \
            or _b64u_bytes(ciphertext, 16, 1024) is None:
        raise ApiError(400, "Invalid registration")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        video(c, token)
        if registration_key(c, token) is None:
            raise ApiError(404, "Registration unavailable")
        if c.execute("SELECT COUNT(*) FROM registrations WHERE token=?", (token,)).fetchone()[0] >= MAX_RECIPIENTS:
            raise ApiError(409, "Registration full")
        c.execute("INSERT INTO registrations VALUES(?,?,?,?,?)",
                  (token, ephemeral_key, iv, ciphertext, int(time.time() * 1000)))
    return {"registered": True}

def push_enabled():
    return bool(VAPID_PUBLIC and VAPID_PRIVATE and VAPID_SUBJECT)

def subscribe(token, sub):
    check_token(token)
    if not push_enabled(): raise ApiError(503,"Browser notifications are not configured")
    if not isinstance(sub,dict): raise ApiError(400,"Invalid subscription")
    endpoint=sub.get("endpoint","")
    keys=sub.get("keys",{})
    if not isinstance(endpoint,str) or len(endpoint)>2048 or not isinstance(keys,dict):
        raise ApiError(400,"Invalid subscription")
    try:
        uri=urlsplit(endpoint)
        if uri.scheme!="https" or uri.hostname not in PUSH_HOSTS or uri.username is not None or uri.port is not None or uri.fragment:
            raise ValueError()
    except ValueError:
        raise ApiError(400,"Unsupported notification endpoint")
    p256dh=keys.get("p256dh",""); auth=keys.get("auth","")
    if not isinstance(p256dh,str) or not isinstance(auth,str) or not re.fullmatch(r"[A-Za-z0-9_-]{80,100}",p256dh) or not re.fullmatch(r"[A-Za-z0-9_-]{20,30}",auth):
        raise ApiError(400,"Invalid subscription keys")
    clean={"endpoint":endpoint,"keys":{"p256dh":p256dh,"auth":auth}}
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        video(c,token)
        if is_qr_only(c, token) or registration_key(c, token) is not None:
            raise ApiError(404, "Registration unavailable")
        exists=c.execute("SELECT 1 FROM pushes WHERE token=? AND endpoint=?",(token,endpoint)).fetchone()
        if not exists and c.execute("SELECT COUNT(*) FROM pushes WHERE token=?",(token,)).fetchone()[0]>=MAX_RECIPIENTS:
            raise ApiError(409,"Registration full")
        c.execute("INSERT OR IGNORE INTO pushes(token,endpoint,subscription) VALUES(?,?,?)",(token,endpoint,json.dumps(clean)))
    return {"registered":True}

def push_send(subscription, token):
    # Import only if configured. An approved browser push endpoint receives
    # the opaque same-origin URL, not the private owner secret or phone.
    from pywebpush import webpush
    webpush(subscription_info=subscription,data=json.dumps({"url":"/v/"+token}),
            vapid_private_key=VAPID_PRIVATE,vapid_claims={"sub":VAPID_SUBJECT},
            ttl=3600,timeout=10)

def deliver_pending(sender=push_send):
    if not push_enabled(): return
    now=int(time.time())
    with db() as c:
        rows=c.execute("SELECT p.token,p.endpoint,p.subscription,p.attempts FROM pushes p JOIN videos v ON v.token=p.token WHERE v.link IS NOT NULL AND v.revoked=0 AND v.expiry>? AND p.sent=0 AND p.next_attempt<=? LIMIT 30",(now,now)).fetchall()
    for token, endpoint, subscription, attempts in rows:
        try:
            # Retry ambiguity can result in duplicate transport notifications;
            # the browser uses a stable tag per video to replace duplicates.
            sender(json.loads(subscription),token)
            with db() as c: c.execute("UPDATE pushes SET sent=1 WHERE token=? AND endpoint=?",(token,endpoint))
        except Exception as e:
            response=getattr(e,"response",None)
            status=getattr(response,"status_code",None)
            with db() as c:
                if status in (404,410): c.execute("DELETE FROM pushes WHERE token=? AND endpoint=?",(token,endpoint))
                else: c.execute("UPDATE pushes SET attempts=attempts+1,next_attempt=? WHERE token=? AND endpoint=?",(now+min(3600,30*2**min(attempts,7)),token,endpoint))

def push_loop():
    while True:
        try:
            with db() as c: c.execute("DELETE FROM videos WHERE expiry<=?",(int(time.time()),))
            deliver_pending()
        except Exception:
            pass
        time.sleep(10)

def publish(token,secret,link):
    check_token(token)
    if not isinstance(link,str) or len(link)>2048 or not (LINK.fullmatch(link) or DRIVE_LINK.fullmatch(link)):
        raise ApiError(400,"Invalid video link")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        existing=owner(c,token,secret)[1]
        qr_only = is_qr_only(c, token)
        registration = registration_key(c, token) is not None
        if existing and existing!=link and (qr_only or registration or DRIVE_LINK.fullmatch(existing) or DRIVE_LINK.fullmatch(link)):
            raise ApiError(409,"This QR already points to a video")
        c.execute("UPDATE videos SET link=? WHERE token=?",(link,token))
        phones=[r[0] for r in c.execute("SELECT phone FROM recipients WHERE token=? ORDER BY phone",(token,))]
    return {"ready": True, "recipients": phones,
            **({"qrOnly": True} if qr_only else {}),
            **({"registration": True} if registration else {})}

def read_owner(token,secret):
    check_token(token)
    with db() as c:
        row=owner(c,token,secret,include_revoked=True)
        if registration_key(c, token) is not None:
            registrations = [] if row[2] else [
                {"ephemeralKey": r[0], "iv": r[1], "ciphertext": r[2], "receivedAt": r[3]}
                for r in c.execute(
                    "SELECT ephemeral_key,iv,ciphertext,received_at FROM registrations "
                    "WHERE token=? ORDER BY received_at", (token,))]
            return {"ready": bool(row[1]), "revoked": bool(row[2]),
                    "registration": True, "registrations": registrations}
        if is_qr_only(c, token):
            return {"ready": bool(row[1]), "revoked": bool(row[2]), "qrOnly": True, "recipients": []}
        if row[2]:
            raise ApiError(404, "Not found")
        return {"ready":bool(row[1]),"recipients":[r[0] for r in c.execute("SELECT phone FROM recipients WHERE token=? ORDER BY phone",(token,))]}

def revoke(token,secret):
    check_token(token)
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        row = owner(c,token,secret,include_revoked=True)
        if row[2] and not is_qr_only(c, token) and registration_key(c, token) is None:
            raise ApiError(404,"Not found")
        c.execute("DELETE FROM registrations WHERE token=?",(token,))
        c.execute("DELETE FROM recipients WHERE token=?",(token,))
        c.execute("DELETE FROM pushes WHERE token=?",(token,))
        c.execute("UPDATE videos SET revoked=1,link=NULL WHERE token=?",(token,))
    return {"revoked":True}

def public_state(token):
    check_token(token)
    with db() as c:
        row=video(c,token)
        public_key = registration_key(c, token)
        if public_key is not None:
            expiry = c.execute("SELECT expiry FROM videos WHERE token=?", (token,)).fetchone()[0]
            return {"ready": bool(row[1]), "link": row[1], "publicKey": public_key,
                    "registration": True, "expiresAt": expiry * 1000}
        return {"ready":bool(row[1]),"link":row[1], **({"qrOnly": True} if is_qr_only(c, token) else {})}

def is_registration(token):
    try:
        with db() as c:
            return registration_key(c, token) is not None
    except Exception:
        return False

PAGE = """<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>BeatDrop • Your video</title>
<style>body{font:16px system-ui;background:#f8f6ff;color:#241c32;margin:0;padding:24px}main{max-width:420px;margin:8vh auto;background:white;border-radius:24px;padding:24px;box-shadow:0 8px 36px #251c3214}input,button{font:inherit;padding:12px;border-radius:12px}input[type=tel]{box-sizing:border-box;width:100%;border:1px solid #aaa}button{background:#6750a4;color:white;border:0;width:100%;margin:16px 0}label{display:block;margin-top:16px}a{color:#6750a4}</style>
<main><h1>Your BeatDrop video</h1><p id="status" role="status" aria-atomic="true">Checking video…</p><a id="watch" hidden>Open video</a>
<button id="notify" hidden>Notify me when ready</button><form id="form" hidden><label for="phone">WhatsApp number (optional)</label><input id="phone" type="tel" autocomplete="tel" placeholder="+972…" required>
<label><input id="consent" type="checkbox" required> I agree to receive this video's link from the photographer by WhatsApp. My number is shared with them for this purpose only.</label>
<button>Register for this video</button></form><p id="delivery-notes" hidden>You can keep this page open or bookmark it. It opens the video when its link becomes available. On supported browsers, enable notifications to receive the link even after leaving this page. Registration expires after seven days. WhatsApp delivery depends on the photographer's app.</p></main>
<script src="/recipient.js" defer></script></html>"""
JS = """'use strict';
const token=location.pathname.split('/').pop(),status=document.getElementById('status'),form=document.getElementById('form'),watch=document.getElementById('watch');
function setStatus(message){
    if(status.textContent!==message)status.textContent=message;
}
let registered=false,pushOffered=false,terminal=false;const notify=document.getElementById('notify');
async function enablePush(){try{const config=await (await fetch('/api/push-config',{cache:'no-store'})).json();if(terminal||!config.key||!('serviceWorker' in navigator)||!('PushManager' in window))return;notify.hidden=false;notify.onclick=async()=>{try{const permission=await Notification.requestPermission();if(permission!=='granted')return;const registration=await navigator.serviceWorker.register('/sw.js');await navigator.serviceWorker.ready;const k=config.key.replace(/-/g,'+').replace(/_/g,'/');const padded=k+'='.repeat((4-k.length%4)%4);const bytes=Uint8Array.from(atob(padded),c=>c.charCodeAt(0));const sub=await registration.pushManager.getSubscription()||await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:bytes});const response=await fetch('/api/subscribe/'+token,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(sub.toJSON())});if(!response.ok)throw Error();notify.hidden=true;setStatus('Notifications enabled. We will notify you when the video is ready.');}catch{setStatus('Could not enable notifications. You can still return to this page.');}};}catch{}}
function openReady(link){
    if(terminal)return;
    terminal=true;
    form.hidden=true;notify.hidden=true;watch.href=link;watch.hidden=false;
    setStatus('Your video is ready.');location.replace(link);
}
async function check(){
    if(terminal)return;
    try {
        const response=await fetch('/api/public/'+token,{cache:'no-store'});
        if(terminal)return;
        if(response.status===404||response.status===410){
            terminal=true;
            setStatus('This video is unavailable or expired. Ask the photographer for a new link.');
            form.hidden=true;notify.hidden=true;return;
        }
        if(!response.ok)throw Error();
        const data=await response.json();
        if(terminal)return;
        if(data.ready){openReady(data.link);return;}
        if(data.qrOnly===true){
            document.getElementById('delivery-notes').hidden=true;
            setStatus('Your video is being prepared. You can wait here or bookmark this page.');
            setTimeout(check,5000);return;
        }
        setStatus(registered?'Registered. Waiting for your video…':'Your video is being prepared. You can wait here or register your number.');
        document.getElementById('delivery-notes').hidden=false;
        form.hidden=registered;
        if(!pushOffered){pushOffered=true;enablePush();}
        setTimeout(check,5000);
    }catch{
        if(terminal)return;
        setStatus('Connection unavailable. Retrying…');
        setTimeout(check,10000);
    }
}
form.addEventListener('submit',async e=>{
    e.preventDefault();
    if(terminal)return;
    const phone=document.getElementById('phone');
    try{
        const r=await fetch('/api/register/'+token,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({phone:phone.value.trim(),consent:document.getElementById('consent').checked})});
        const data=await r.json();
        if(terminal)return;
        if(!r.ok){setStatus(data.error||'Registration failed.');return;}
        if(data.ready){openReady(data.link);return;}
        registered=true;form.hidden=true;phone.value='';setStatus('Registered. Waiting for your video…');
    }catch{if(!terminal)setStatus('Registration failed. Try again.');}
});
check();"""
SW = """'use strict';
self.addEventListener('push',e=>{try{const data=e.data.json();if(!/^\\/v\\/[A-Za-z0-9_-]{32,64}$/.test(data.url))return;e.waitUntil(self.registration.showNotification('Your BeatDrop video is ready',{body:'Tap to open your video.',tag:data.url,data:{url:data.url}}));}catch{}});
self.addEventListener('notificationclick',e=>{e.notification.close();const url=e.notification.data?.url;if(url&&/^\\/v\\/[A-Za-z0-9_-]{32,64}$/.test(url))e.waitUntil(clients.openWindow(url));});"""

_RATE_LIMITS = {"reserve": 60, "reserve-qr": 60, "register": 120, "public": 1200,
                "owner": 600, "publish": 600, "revoke": 600, "subscribe": 120}
_rate_buckets = {}
_rate_lock = threading.Lock()

def rate_limit(action, ip):
    limit = _RATE_LIMITS.get(action)
    if not limit:
        return
    window = int(time.time()) // 3600
    key = (action, ip, window)
    with _rate_lock:
        if len(_rate_buckets) > 10000:
            _rate_buckets.clear()
        count = _rate_buckets.get(key, 0) + 1
        _rate_buckets[key] = count
    if count > limit:
        raise ApiError(429, "Too many requests. Try again later.")

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass  # Never log capability tokens, contact numbers or links.
    def send(self,status,body,kind="application/json"):
        payload = (json.dumps(body) if kind=="application/json" else body).encode()
        self.send_response(status)
        self.send_header("Content-Type",kind+"; charset=utf-8")
        self.send_header("Content-Length",str(len(payload)))
        self.send_header("Cache-Control","no-store")
        self.send_header("Referrer-Policy","no-referrer")
        self.send_header("X-Content-Type-Options","nosniff")
        self.send_header("X-Frame-Options","DENY")
        self.send_header("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; connect-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'")
        self.end_headers()
        self.wfile.write(payload)
    def body(self):
        try:
            size=int(self.headers.get("Content-Length","0"))
            if not 0<size<=8192 or self.headers.get_content_type()!="application/json":
                raise ValueError()
            value=json.loads(self.rfile.read(size))
            if not isinstance(value,dict): raise ValueError()
            return value
        except (ValueError,UnicodeError):
            raise ApiError(400,"Invalid request")
    def route(self,method):
        path=urlsplit(self.path).path
        if method=="GET" and path=="/api/push-config":
            return self.send(200,{"key":VAPID_PUBLIC if push_enabled() else ""})
        if method=="GET" and path=="/sw.js":
            return self.send(200,SW,"application/javascript")
        if method=="GET" and path=="/recipient.js":
            return self.send(200,JS,"application/javascript")
        if method=="GET" and path=="/registration.js":
            return self.send(200,registration_page.JS,"application/javascript")
        if method=="GET" and re.fullmatch(r"/v/[A-Za-z0-9_-]{32,64}",path):
            page = registration_page.PAGE if is_registration(path.split("/").pop()) else PAGE
            return self.send(200,page,"text/html")
        m=re.fullmatch(r"/api/(reserve|reserve-qr|public|register|owner|publish|revoke|subscribe)/([A-Za-z0-9_-]{32,64})",path)
        if not m: raise ApiError(404,"Not found")
        action,token=m.groups()
        rate_limit(action, self.client_address[0] if self.client_address else "")
        secret=self.headers.get("X-BeatDrop-Owner","")
        if method=="GET" and action=="public": result=public_state(token)
        elif method=="GET" and action=="owner": result=read_owner(token,secret)
        elif method=="POST" and action=="reserve":
            data=self.body() if int(self.headers.get("Content-Length","0") or 0) else {}
            result=reserve(token,secret,self.headers.get("X-BeatDrop-Create",""),
                           public_key=data.get("publicKey"))
        elif method=="POST" and action=="reserve-qr":
            if self.body(): raise ApiError(400, "QR reservation accepts no metadata")
            result=reserve(token,secret,self.headers.get("X-BeatDrop-Create",""),qr_only=True)
        elif method=="POST" and action=="register":
            data=self.body()
            if "ciphertext" in data:
                result=register_encrypted(token,data.get("ephemeralKey"),data.get("iv"),data.get("ciphertext"))
            else:
                result=register(token,data.get("phone"),data.get("consent"))
        elif method=="POST" and action=="subscribe": result=subscribe(token,self.body())
        elif method=="POST" and action=="publish": result=publish(token,secret,self.body().get("link"))
        elif method=="POST" and action=="revoke": result=revoke(token,secret)
        else: raise ApiError(405,"Method not allowed")
        self.send(200,result)
    def handle_route(self,method):
        try: self.route(method)
        except ApiError as e: self.send(e.status,{"error":e.message})
        except (sqlite3.Error, OSError): self.send(503,{"error":"Temporarily unavailable"})
    def do_GET(self): self.handle_route("GET")
    def do_POST(self): self.handle_route("POST")

if __name__=="__main__":
    if len(CREATE_KEY)<32: raise SystemExit("Set BEATDROP_CREATE_KEY (32+ random characters)")
    init()
    threading.Thread(target=push_loop,daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1",int(os.environ.get("PORT","8080"))),Handler).serve_forever()
