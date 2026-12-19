"""Loopback S3 transport fixture for disposable CI databases. No file or network storage."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import re
import sys

STORE = {}


class Bucket(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def handle_object(self):
        if not re.fullmatch(r"/dreamspace-test/dreamspace-install/[0-9a-f-]+", self.path):
            return self.send_error(404)
        signature = self.headers.get("Authorization", "")
        if not signature.startswith("AWS4-HMAC-SHA256 Credential=") or not self.headers.get("x-amz-date"):
            return self.send_error(403)
        body = b""
        if self.command == "PUT":
            length = int(self.headers.get("Content-Length", 0))
            if not 0 < length <= 1024:
                return self.send_error(400)
            STORE[self.path] = self.rfile.read(length)
        elif self.command == "DELETE":
            STORE.pop(self.path, None)
        elif self.path not in STORE:
            return self.send_error(404)
        elif self.command == "GET":
            body = STORE[self.path]
        self.send_response(204 if self.command == "DELETE" else 200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    do_PUT = do_HEAD = do_GET = do_DELETE = handle_object


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Bucket).serve_forever()
