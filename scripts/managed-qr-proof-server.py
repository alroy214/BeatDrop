"""Disposable TLS fixture hosting the real resolver, with two deliberate response failures."""
import argparse
import secrets
import ssl
import sys
from pathlib import Path
from urllib.parse import urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "resolver"))
import server

class FixtureHandler(server.Handler):
    failed_publish = False
    failed_owner = False

    def send(self, status, body, kind="application/json"):
        action = urlsplit(self.path).path.split("/")[2]
        cls = type(self)
        if status == 200 and action == "publish" and not cls.failed_publish:
            # Real publish has already committed. Suppress its acknowledgment once.
            cls.failed_publish = True
            status, body = 503, {"error": "Synthetic lost publication acknowledgement"}
        if status == 200 and action == "owner" and isinstance(body, dict) and body.get("revoked") and not cls.failed_owner:
            # The revoke has committed; the owner's verification request fails once.
            cls.failed_owner = True
            status, body = 503, {"error": "Synthetic unavailable revocation readback"}
        super().send(status, body, kind)

def main():
    p = argparse.ArgumentParser()
    p.add_argument("directory", type=Path)
    args = p.parse_args()
    d = args.directory
    server.DB = str(d / "proof.sqlite")
    server.CREATE_KEY = secrets.token_urlsafe(32)
    server.VAPID_PUBLIC = server.VAPID_PRIVATE = server.VAPID_SUBJECT = ""
    server.init()
    with server.ThreadingHTTPServer(("127.0.0.1", 0), FixtureHandler) as httpd:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(d / "cert.pem", d / "key.pem")
        httpd.socket = context.wrap_socket(httpd.socket, server_side=True)
        (d / "key.txt").write_text(server.CREATE_KEY)
        (d / "port.txt").write_text(str(httpd.server_port))
        httpd.serve_forever()

if __name__ == "__main__":
    main()
