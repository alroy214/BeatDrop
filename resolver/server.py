"""BeatDrop optional HTTPS QR resolver. Run behind a trusted TLS reverse proxy.
SQLite is authoritative; no file bytes, device URI, or Google credentials are received.
"""
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

DB = os.environ.get("BEATDROP_DB", "beatdrop.sqlite3")
CREATE_KEY = os.environ.get("BEATDROP_CREATE_KEY", "")
TOKEN = re.compile(r"[A-Za-z0-9_-]{32,64}\Z")
PHONE = re.compile(r"\+[1-9][0-9]{7,14}\Z")
TTL = 7 * 24 * 3600
MAX_RECIPIENTS = 50
LINK = re.compile(r"https://(?:photos\.app\.goo\.gl/[A-Za-z0-9_-]+/?|photos\.google\.com/share/[A-Za-z0-9_-]+/?(?:\?key=[A-Za-z0-9_-]+)?)\Z")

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
        c.execute("CREATE TABLE IF NOT EXISTS recipients(token TEXT REFERENCES videos(token) ON DELETE CASCADE, phone TEXT NOT NULL, PRIMARY KEY(token,phone))")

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

def owner(c, token, secret):
    row = video(c, token)
    if not TOKEN.fullmatch(secret) or not hmac.compare_digest(row[0], digest(secret)):
        raise ApiError(404, "Not found")
    return row

def reserve(token, secret, key):
    check_token(token)
    if not TOKEN.fullmatch(secret):
        raise ApiError(400, "Invalid owner key")
    if not CREATE_KEY or not hmac.compare_digest(key, CREATE_KEY):
        raise ApiError(403, "Registration disabled or unauthorized")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        c.execute("DELETE FROM videos WHERE expiry <= ?", (int(time.time()),))
        c.execute("INSERT OR IGNORE INTO videos(token,owner_hash,expiry) VALUES(?,?,?)",
                  (token,digest(secret),int(time.time())+TTL))
        owner(c,token,secret)
    return {"reserved": True}

def register(token, phone, consent):
    check_token(token)
    if consent is not True or not isinstance(phone,str) or not PHONE.fullmatch(phone):
        raise ApiError(400, "Enter an international phone number and consent")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        row = video(c,token)
        if row[1]:
            return {"ready": True, "link": row[1]}
        exists = c.execute("SELECT 1 FROM recipients WHERE token=? AND phone=?", (token,phone)).fetchone()
        if not exists and c.execute("SELECT COUNT(*) FROM recipients WHERE token=?", (token,)).fetchone()[0] >= MAX_RECIPIENTS:
            raise ApiError(409, "Registration full")
        c.execute("INSERT OR IGNORE INTO recipients VALUES(?,?)", (token,phone))
    return {"registered": True}

def publish(token,secret,link):
    check_token(token)
    if not isinstance(link,str) or len(link)>2048 or not LINK.fullmatch(link):
        raise ApiError(400,"Invalid Photos link")
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        owner(c,token,secret)
        c.execute("UPDATE videos SET link=? WHERE token=?",(link,token))
        phones=[r[0] for r in c.execute("SELECT phone FROM recipients WHERE token=? ORDER BY phone",(token,))]
    return {"ready": True,"recipients":phones}

def read_owner(token,secret):
    check_token(token)
    with db() as c:
        row=owner(c,token,secret)
        return {"ready":bool(row[1]),"recipients":[r[0] for r in c.execute("SELECT phone FROM recipients WHERE token=? ORDER BY phone",(token,))]}

def revoke(token,secret):
    check_token(token)
    with db() as c:
        c.execute("BEGIN IMMEDIATE")
        owner(c,token,secret)
        c.execute("DELETE FROM recipients WHERE token=?",(token,))
        c.execute("UPDATE videos SET revoked=1,link=NULL WHERE token=?",(token,))
    return {"revoked":True}

def public_state(token):
    check_token(token)
    with db() as c:
        row=video(c,token)
        return {"ready":bool(row[1]),"link":row[1]}

PAGE = """<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>BeatDrop • Your video</title>
<style>body{font:16px system-ui;background:#f8f6ff;color:#241c32;margin:0;padding:24px}main{max-width:420px;margin:8vh auto;background:white;border-radius:24px;padding:24px;box-shadow:0 8px 36px #251c3214}input,button{font:inherit;padding:12px;border-radius:12px}input[type=tel]{box-sizing:border-box;width:100%;border:1px solid #aaa}button{background:#6750a4;color:white;border:0;width:100%;margin:16px 0}label{display:block;margin-top:16px}a{color:#6750a4}</style>
<main><h1>Your BeatDrop video</h1><p id="status">Checking video…</p><a id="watch" hidden>Open video</a>
<form id="form" hidden><label for="phone">WhatsApp number (optional)</label><input id="phone" type="tel" autocomplete="tel" placeholder="+972…" required>
<label><input id="consent" type="checkbox" required> I agree to receive this video's link from the photographer by WhatsApp. My number is shared with them for this purpose only.</label>
<button>Register for this video</button></form><p>You can keep this page open or bookmark it. It opens the video when its link becomes available. Registration expires after seven days. WhatsApp delivery depends on the photographer's app.</p></main>
<script src="/recipient.js" defer></script></html>"""
JS = """'use strict';
const token=location.pathname.split('/').pop(),status=document.getElementById('status'),form=document.getElementById('form'),watch=document.getElementById('watch');
let registered=false;
async function check(){try{const r=await fetch('/api/public/'+token,{cache:'no-store'});if(!r.ok){status.textContent='This video is unavailable or expired.';form.hidden=true;return;}const data=await r.json();if(data.ready){form.hidden=true;watch.href=data.link;watch.hidden=false;status.textContent='Your video is ready.';location.replace(data.link);return;}status.textContent=registered?'Registered. Waiting for your video…':'Your video is being prepared. You can wait here or register your number.';form.hidden=registered;setTimeout(check,5000);}catch{status.textContent='Connection unavailable. Retrying…';setTimeout(check,10000);}}
form.addEventListener('submit',async e=>{e.preventDefault();try{const r=await fetch('/api/register/'+token,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({phone:document.getElementById('phone').value.trim(),consent:document.getElementById('consent').checked})});const data=await r.json();if(!r.ok){status.textContent=data.error||'Registration failed.';return;}if(data.ready){location.replace(data.link);return;}registered=true;form.hidden=true;document.getElementById('phone').value='';status.textContent='Registered. Waiting for your video…';}catch{status.textContent='Registration failed. Try again.';}});
check();"""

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
        if method=="GET" and path=="/recipient.js":
            return self.send(200,JS,"application/javascript")
        if method=="GET" and re.fullmatch(r"/v/[A-Za-z0-9_-]{32,64}",path):
            return self.send(200,PAGE,"text/html")
        m=re.fullmatch(r"/api/(reserve|public|register|owner|publish|revoke)/([A-Za-z0-9_-]{32,64})",path)
        if not m: raise ApiError(404,"Not found")
        action,token=m.groups()
        secret=self.headers.get("X-BeatDrop-Owner","")
        if method=="GET" and action=="public": result=public_state(token)
        elif method=="GET" and action=="owner": result=read_owner(token,secret)
        elif method=="POST" and action=="reserve": result=reserve(token,secret,self.headers.get("X-BeatDrop-Create",""))
        elif method=="POST" and action=="register":
            data=self.body();result=register(token,data.get("phone"),data.get("consent"))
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
    ThreadingHTTPServer(("127.0.0.1",int(os.environ.get("PORT","8080"))),Handler).serve_forever()
