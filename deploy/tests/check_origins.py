"""Check both installed sites with the headers the HTTP hop receives from an HTTPS edge."""
from http.client import HTTPConnection
import json
import sys
from urllib.parse import urlsplit


def check(side, port, public=""):
    path = f"/api/{side}/auth/me"

    def probe(authority, origin, expected):
        conn = HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            conn.request("GET", path, headers={"Host": authority, "Origin": origin})
            reply = conn.getresponse()
            data = reply.read()
            assert reply.status == expected, (side, authority, origin, reply.status, expected)
            if expected == 403:
                assert data.strip() == b"Invalid CORS request"
        finally:
            conn.close()

    site = side + ".example.test"
    local = f"127.0.0.1:{port}"
    # Accepted origins reach authentication. No login or session needed for this probe.
    probe(local, "http://" + local, 401)
    if public:
        probe(local, public, 401)
        probe(site, "https://" + site, 403)
        if side == "user":
            trusted = urlsplit(public)
            hostname = f"[{trusted.hostname}]" if ":" in trusted.hostname else trusted.hostname
            # Match a browser's Origin and make sure a different port on the same host stays forbidden.
            normally_https = trusted.port in (None, 443)
            probe(local, "https://" + hostname + ("" if normally_https else f":{trusted.port}"), 401)
            probe(local, "https://" + hostname + (":8443" if normally_https else ""), 403)
    else:
        probe(site, "https://" + site, 401)
        probe(site + ":8443", "https://" + site + ":8443", 401)
        probe(local, "https://" + site, 403)
    probe(site, "https://" + site + ":8443", 403)
    probe(site, "https://other.example.test", 403)
    probe(site, "null", 403)
    probe(site, "http://localhost:" + ("5174" if side == "admin" else "5173"), 403)
    if side == "user":
        conn = HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            conn.request("GET", "/api/user/auth/wechat/options",
                         headers={"Host": local, "Origin": public or "http://" + local})
            reply = conn.getresponse()
            assert reply.status == 200 and reply.getheader("Set-Cookie") is None
            assert reply.getheader("Referrer-Policy") == "strict-origin-when-cross-origin"
            assert json.loads(reply.read()) == {"website": False, "service": False}
            for action in ("profile/email", "profile/email/verification-codes"):
                conn.request("POST", "/api/user/auth/" + action, body=b"{}",
                             headers={"Host": local, "Origin": public or "http://" + local,
                                      "Content-Type": "application/json"})
                reply = conn.getresponse()
                assert reply.status == 401 and reply.getheader("Set-Cookie") is None
                assert json.loads(reply.read())["messageKey"] == "errors.sessionExpired"
            # Missing state always takes the local expiry branch. No provider request or user data.
            conn.request("GET", "/api/user/auth/wechat/callback", headers={"Host": local})
            reply = conn.getresponse()
            assert reply.status == 303 and reply.getheader("Location") == "/#wechat/expired"
            assert reply.getheader("Cache-Control") == "no-store"
            assert reply.getheader("Referrer-Policy") == "no-referrer"
            assert reply.getheader("Set-Cookie") is None and not reply.read()
        finally:
            conn.close()
    print("PASS", side, "configured HTTPS" if public else "preserved Host", "and origin isolation")


if __name__ == "__main__":
    check("admin", 9080, sys.argv[1] if len(sys.argv) > 1 else "")
    check("user", 80, sys.argv[2] if len(sys.argv) > 2 else "")
