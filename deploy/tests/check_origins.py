"""Check both installed sites with the headers the HTTP hop receives from an HTTPS edge."""
from http.client import HTTPConnection
import sys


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
    else:
        probe(site, "https://" + site, 401)
        probe(site + ":8443", "https://" + site + ":8443", 401)
        probe(local, "https://" + site, 403)
    probe(site, "https://" + site + ":8443", 403)
    probe(site, "https://other.example.test", 403)
    probe(site, "null", 403)
    probe(site, "http://localhost:" + ("5174" if side == "admin" else "5173"), 403)
    print("PASS", side, "configured HTTPS" if public else "preserved Host", "and origin isolation")


if __name__ == "__main__":
    check("admin", 9080, sys.argv[1] if len(sys.argv) > 1 else "")
    check("user", 80, sys.argv[2] if len(sys.argv) > 2 else "")
