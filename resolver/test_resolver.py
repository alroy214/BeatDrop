import http.client
import json
import threading
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
import server

class ResolverTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        server.DB=str(Path(self.tmp.name)/"test.sqlite")
        server.CREATE_KEY="c"*48
        self.token="a"*43; self.owner="b"*43
        server.init()
        server.reserve(self.token,self.owner,server.CREATE_KEY)
    def tearDown(self): self.tmp.cleanup()
    def test_pending_registration_and_publish(self):
        self.assertFalse(server.public_state(self.token)["ready"])
        self.assertEqual(server.register(self.token,"+12025550100",True),{"registered":True})
        server.register(self.token,"+12025550100",True)
        self.assertEqual(server.read_owner(self.token,self.owner)["recipients"],["+12025550100"])
        link="https://photos.app.goo.gl/Example"
        self.assertEqual(server.publish(self.token,self.owner,link)["recipients"],["+12025550100"])
        self.assertEqual(server.public_state(self.token),{"ready":True,"link":link})
        self.assertEqual(server.register(self.token,"+12025550101",True),{"ready":True,"link":link})
    @unittest.skipUnless(shutil.which("node"), "Node is required for the recipient browser script fixture")
    def test_recipient_retries_temporary_failure_without_changing_the_link(self):
        self.assertIn('id="status" role="status" aria-atomic="true"', server.PAGE)
        browser_fixture = r"""
const vm = require('node:vm');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const code = fs.readFileSync(0, 'utf8');
const ids = Object.fromEntries(['status', 'form', 'watch', 'notify', 'delivery-notes'].map(id =>
    [id, {hidden: true, addEventListener() {}}]));
const calls = [], timers = [], redirects = [];
const token = 'a'.repeat(43);
const replies = [503, 200, 200, 404];
let text = '';
const announcements = [];
Object.defineProperty(ids.status, 'textContent', {
    get: () => text,
    set: value => { text = value; announcements.push(value); },
});
vm.runInNewContext(code, {
    document: {getElementById: id => ids[id]},
    location: {pathname: '/v/' + token, replace: url => redirects.push(url)},
    setTimeout: (run, ms) => timers.push({run, ms}),
    fetch: async (path, options) => {
        calls.push([path, options.method || 'GET']);
        const status = path === '/api/push-config' ? 200 : replies.shift();
        return {status, ok: status === 200, json: async () => ({ready: false})};
    },
});
const tick = () => new Promise(resolve => setImmediate(resolve));
(async () => {
    await tick();
    assert.match(ids.status.textContent, /Retrying/);
    assert.equal(ids.form.hidden, true);
    assert.equal(timers[0].ms, 10000);
    timers.shift().run();
    await tick();
    assert.match(ids.status.textContent, /being prepared/);
    assert.equal(ids.form.hidden, false);
    assert.equal(timers[0].ms, 5000);
    timers.shift().run();
    await tick();
    assert.equal(announcements.filter(message => /being prepared/.test(message)).length, 1);
    assert.equal(timers[0].ms, 5000);
    timers.shift().run();
    await tick();
    assert.match(ids.status.textContent, /unavailable or expired/);
    assert.equal(ids.form.hidden, true);
    assert.equal(ids.notify.hidden, true);
    assert.equal(timers.length, 0);
    assert.deepEqual(redirects, []);
    assert.deepEqual(calls.filter(([path]) => path !== '/api/push-config'),
        Array(4).fill(['/api/public/' + token, 'GET']));
})().catch(error => { console.error(error); process.exitCode = 1; });
"""
        result = subprocess.run(
            ["node", "-e", browser_fixture], input=server.JS, capture_output=True, text=True, timeout=10
        )
        self.assertEqual(result.returncode, 0, result.stderr)

    @unittest.skipUnless(shutil.which("node"), "Node is required for the recipient browser script fixture")
    def test_recipient_finishes_once_when_registration_and_poll_overlap(self):
        browser_fixture = r"""
const vm = require('node:vm');
const assert = require('node:assert/strict');
const code = require('node:fs').readFileSync(0, 'utf8');
const token = 'a'.repeat(43);
const link = 'https://drive.google.com/file/d/Fixture_123/view';
const tick = () => new Promise(resolve => setImmediate(resolve));
const reply = (status, body) => ({status, ok: status === 200, json: async () => body});
async function exercise(winner) {
    const ids = Object.fromEntries(['status', 'form', 'watch', 'notify', 'delivery-notes', 'phone', 'consent']
        .map(id => [id, {hidden: true, addEventListener(event, handler) { this[event] = handler; }}]));
    ids.phone.value = '+12025550100';
    ids.consent.checked = true;
    const timers = [], redirects = [], calls = [];
    let initial = true, resolvePoll, resolveRegistration;
    vm.runInNewContext(code, {
        document: {getElementById: id => ids[id]},
        location: {pathname: '/v/' + token, replace: url => redirects.push(url)},
        setTimeout: fn => timers.push(fn),
        fetch: (path, options) => {
            calls.push([path, options.method || 'GET']);
            if (path === '/api/push-config') return Promise.resolve(reply(200, {}));
            if (path === '/api/register/' + token) return new Promise(resolve => {resolveRegistration = resolve;});
            assert.equal(path, '/api/public/' + token);
            if (initial) {initial = false; return Promise.resolve(reply(200, {ready: false}));}
            return new Promise(resolve => {resolvePoll = resolve;});
        },
    });
    await tick();
    assert.match(ids.status.textContent, /being prepared/);
    const ready = reply(200, {ready: true, link});
    const submit = ids.form.submit({preventDefault() {}});
    if (winner === 'registration-before-poll') {
        resolveRegistration(ready);
        await submit;
        timers.shift()();
    } else {
        timers.shift()();
        if (winner === 'registration') {
            resolveRegistration(ready);
            await submit;
            resolvePoll(reply(503));
        } else {
            resolvePoll(winner === 'revoked' ? reply(404) : ready);
            await tick();
            resolveRegistration(ready);
            await submit;
        }
    }
    await tick();
    assert.equal(timers.length, 0);
    assert.equal(calls.filter(([path]) => path.startsWith('/api/public/')).length,
        winner === 'registration-before-poll' ? 1 : 2);
    assert.equal(ids.form.hidden, true);
    assert.equal(ids.notify.hidden, true);
    assert.deepEqual(redirects, winner === 'revoked' ? [] : [link]);
    if (winner === 'revoked') {
        assert.match(ids.status.textContent, /unavailable or expired/);
        assert.equal(ids.watch.hidden, true);
    } else {
        assert.match(ids.status.textContent, /video is ready/);
        assert.equal(ids.watch.href, link);
        assert.equal(ids.watch.hidden, false);
    }
}
(async () => {
    for (const winner of ['registration-before-poll', 'registration', 'poll', 'revoked']) {
        await exercise(winner);
    }
})().catch(error => { console.error(error); process.exitCode = 1; });
"""
        result = subprocess.run(
            ["node", "-e", browser_fixture], input=server.JS, capture_output=True, text=True, timeout=10
        )
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_only_a_pending_qr_can_receive_a_drive_video(self):
        link="https://drive.google.com/file/d/Video_123/view?resourcekey=0-Test_Key"
        for bogus in (link+"?next=evil", link+"#example",
                      "https://drive.google.com.evil.test/file/d/Video_123/view",
                      "https://www.googleapis.com/upload/drive/v3/files?upload_id=opaque"):
            with self.assertRaises(server.ApiError): server.publish(self.token,self.owner,bogus)
        self.assertFalse(server.public_state(self.token)["ready"])
        self.assertEqual(server.publish(self.token,self.owner,link)["ready"],True)
        self.assertEqual(server.publish(self.token,self.owner,link)["ready"],True)
        self.assertEqual(server.public_state(self.token),{"ready":True,"link":link})
        with self.assertRaises(server.ApiError) as err:
            server.publish(self.token,self.owner,"https://photos.app.goo.gl/Replace")
        self.assertEqual(err.exception.status,409)
        other="z"*43
        server.reserve(other,self.owner,server.CREATE_KEY)
        server.publish(other,self.owner,"https://photos.app.goo.gl/Original")
        with self.assertRaises(server.ApiError) as old_video:
            server.publish(other,self.owner,link)
        self.assertEqual(old_video.exception.status,409)
    def test_http_pending_drive_publish_and_revoke(self):
        class QuietHandler(server.Handler):
            def log_message(self, *args):
                pass

        with server.ThreadingHTTPServer(("127.0.0.1", 0), QuietHandler) as httpd:
            worker = threading.Thread(target=httpd.serve_forever, daemon=True)
            worker.start()

            def call(method, action, payload=None, owner=False):
                connection = http.client.HTTPConnection("127.0.0.1", httpd.server_port, timeout=3)
                try:
                    headers = {"Content-Type": "application/json"}
                    if owner:
                        headers["X-BeatDrop-Owner"] = self.owner
                    connection.request(method, "/api/" + action + "/" + self.token,
                                       None if payload is None else json.dumps(payload), headers)
                    response = connection.getresponse()
                    self.assertEqual(response.getheader("Cache-Control"), "no-store")
                    return response.status, json.loads(response.read())
                finally:
                    connection.close()

            try:
                self.assertEqual(call("GET", "public"), (200, {"ready": False, "link": None}))
                link = "https://drive.google.com/file/d/SyntheticVideo_123/view"
                self.assertNotEqual(call("POST", "publish", {"link": link})[0], 200)
                self.assertEqual(call("GET", "public"), (200, {"ready": False, "link": None}))
                self.assertEqual(call("POST", "publish", {"link": link}, owner=True)[0], 200)
                self.assertEqual(call("GET", "public"), (200, {"ready": True, "link": link}))
                self.assertEqual(call("POST", "revoke", owner=True)[0], 200)
                status, response = call("GET", "public")
                self.assertEqual(status, 404)
                self.assertNotIn(link, json.dumps(response))
            finally:
                httpd.shutdown()
                worker.join(timeout=3)

    def test_http_qr_only_lifecycle_excludes_contacts_and_keeps_legacy_urls(self):
        token, owner = "d"*43, "e"*43
        link = "https://drive.google.com/file/d/SyntheticVideo_123/view"
        with server.ThreadingHTTPServer(("127.0.0.1", 0), server.Handler) as httpd:
            worker = threading.Thread(target=httpd.serve_forever, daemon=True)
            worker.start()

            def call(method, action, body=None, secret=owner, qr=token):
                conn = http.client.HTTPConnection("127.0.0.1", httpd.server_port, timeout=3)
                try:
                    conn.request(method, "/api/" + action + "/" + qr,
                                 None if body is None else json.dumps(body),
                                 {"Content-Type": "application/json", "X-BeatDrop-Owner": secret,
                                  "X-BeatDrop-Create": server.CREATE_KEY})
                    response = conn.getresponse()
                    self.assertEqual(response.getheader("Cache-Control"), "no-store")
                    return response.status, json.loads(response.read())
                finally:
                    conn.close()

            previous_push = server.VAPID_PUBLIC, server.VAPID_PRIVATE, server.VAPID_SUBJECT
            try:
                self.assertEqual(call("POST", "reserve-qr", {"localVideo": "fixture"})[0], 400)
                for attempt in range(2):
                    self.assertEqual(call("POST", "reserve-qr", {}), (200, {"reserved": True, "qrOnly": True}))
                self.assertEqual(call("POST", "reserve", {})[0], 409)
                self.assertEqual(call("POST", "reserve-qr", {}, self.owner, self.token)[0], 409)
                self.assertEqual(call("GET", "public"), (200, {"ready": False, "link": None, "qrOnly": True}))
                self.assertEqual(call("GET", "public", qr=self.token), (200, {"ready": False, "link": None}))
                self.assertEqual(call("POST", "register", {"phone": "+12025550100", "consent": True})[0], 404)
                server.VAPID_PUBLIC = server.VAPID_PRIVATE = server.VAPID_SUBJECT = "fixture"
                self.assertEqual(call("POST", "subscribe", {"endpoint": "https://fcm.googleapis.com/fcm/send/synthetic",
                    "keys": {"p256dh": "x"*87, "auth": "y"*22}})[0], 404)
                self.assertEqual(call("POST", "publish", {"link": link}, secret=token)[0], 404)
                for attempt in range(2):
                    self.assertEqual(call("POST", "publish", {"link": link}),
                        (200, {"ready": True, "recipients": [], "qrOnly": True}))
                self.assertEqual(call("POST", "publish", {"link": "https://photos.app.goo.gl/Different"})[0], 409)
                self.assertEqual(call("GET", "public"), (200, {"ready": True, "link": link, "qrOnly": True}))
                for attempt in range(2):
                    self.assertEqual(call("POST", "revoke", {}), (200, {"revoked": True}))
                self.assertEqual(call("GET", "owner"), (200, {"ready": False, "revoked": True,
                    "qrOnly": True, "recipients": []}))
                self.assertEqual(call("GET", "public")[0], 404)
                self.assertEqual(call("POST", "publish", {"link": link})[0], 404)
                with server.db() as c:
                    for table in ("recipients", "pushes"):
                        self.assertEqual(c.execute(f"SELECT COUNT(*) FROM {table} WHERE token=?", (token,)).fetchone(), (0,))
                    self.assertEqual(c.execute("SELECT link FROM videos WHERE token=?", (token,)).fetchone(), (None,))
            finally:
                server.VAPID_PUBLIC, server.VAPID_PRIVATE, server.VAPID_SUBJECT = previous_push
                httpd.shutdown()
                worker.join(timeout=3)

    def test_unauthorized_and_revoke(self):
        with self.assertRaises(server.ApiError): server.register(self.token,"+12025550100",False)
        with self.assertRaises(server.ApiError): server.publish(self.token,"x"*43,"https://photos.app.goo.gl/Test")
        with self.assertRaises(server.ApiError): server.publish(self.token,self.owner,"https://evil.example")
        with self.assertRaises(server.ApiError): server.reserve("z"*43,self.owner,"wrong")
        server.register(self.token,"+12025550100",True)
        server.revoke(self.token,self.owner)
        with self.assertRaises(server.ApiError): server.public_state(self.token)
        with server.db() as c: self.assertEqual(c.execute("SELECT COUNT(*) FROM recipients").fetchone()[0],0)
    def test_browser_push_after_publication(self):
        old=(server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT)
        server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT="public","private","mailto:owner@example.test"
        try:
            subscription={"endpoint":"https://fcm.googleapis.com/fcm/send/test","keys":{"p256dh":"a"*87,"auth":"b"*22}}
            server.subscribe(self.token,subscription)
            server.subscribe(self.token,subscription)
            with self.assertRaises(server.ApiError): server.subscribe(self.token,{**subscription,"endpoint":"https://127.0.0.1/test"})
            sent=[]
            sender=lambda sub,token:sent.append((sub,token))
            server.deliver_pending(sender)
            self.assertEqual(sent,[])
            server.publish(self.token,self.owner,"https://photos.app.goo.gl/Test")
            server.deliver_pending(sender)
            server.deliver_pending(sender)
            self.assertEqual(sent,[(subscription,self.token)])
        finally:
            server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT=old
    def test_registration_mode_encrypted_recipients(self):
        import base64
        def spki(fill):
            raw = base64.urlsafe_b64decode("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE" + "==") + bytes([fill]) * 64
            return base64.urlsafe_b64encode(raw).decode().rstrip("=")
        token, owner, public_key = "f"*43, "g"*43, spki(7)
        self.assertEqual(server.reserve(token, owner, server.CREATE_KEY, public_key=public_key),
                         {"reserved": True, "registration": True})
        # Idempotent for the owner, mode cannot change, strangers get 404.
        self.assertEqual(server.reserve(token, owner, server.CREATE_KEY, public_key=public_key),
                         {"reserved": True, "registration": True})
        with self.assertRaises(server.ApiError):
            server.reserve(token, owner, server.CREATE_KEY)
        with self.assertRaises(server.ApiError):
            server.reserve(token, "h"*43, server.CREATE_KEY, public_key=public_key)
        state = server.public_state(token)
        self.assertEqual((state["ready"], state["publicKey"], state["registration"]),
                         (False, public_key, True))
        self.assertNotIn("registrations", state)
        # Legacy plaintext registration and push are refused in this mode.
        with self.assertRaises(server.ApiError):
            server.register(token, "+12025550100", True)
        ciphertext = base64.urlsafe_b64encode(b"x"*64).decode().rstrip("=")
        iv = base64.urlsafe_b64encode(b"i"*12).decode().rstrip("=")
        self.assertEqual(server.register_encrypted(token, spki(9), iv, ciphertext),
                         {"registered": True})
        with self.assertRaises(server.ApiError):
            server.register_encrypted(token, "nope", iv, ciphertext)
        owned = server.read_owner(token, owner)
        self.assertEqual(len(owned["registrations"]), 1)
        self.assertEqual(owned["registrations"][0]["ciphertext"], ciphertext)
        with self.assertRaises(server.ApiError):
            server.read_owner(token, "h"*43)
        link = "https://drive.google.com/file/d/SyntheticVideo_123/view"
        self.assertEqual(server.publish(token, owner, link)["registration"], True)
        with self.assertRaises(server.ApiError):
            server.publish(token, owner, "https://photos.app.goo.gl/Different")
        self.assertTrue(server.is_registration(token))
        server.revoke(token, owner)
        owned = server.read_owner(token, owner)
        self.assertEqual((owned["revoked"], owned["registrations"]), (True, []))
        with self.assertRaises(server.ApiError):
            server.public_state(token)
        # Recipient page markers stay in sync with the Vercel page source.
        import registration_page
        for marker in ("WhatsApp", "Instagram", "consent"):
            self.assertIn(marker, registration_page.PAGE)
        self.assertIn("beatdrop-registration-v1", registration_page.JS)

    def test_expiry(self):
        with server.db() as c: c.execute("UPDATE videos SET expiry=0")
        with self.assertRaises(server.ApiError): server.public_state(self.token)

if __name__=="__main__": unittest.main()
