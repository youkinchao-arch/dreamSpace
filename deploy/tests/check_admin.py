"""Exercise the real management gateway in the disposable installation test."""
from http.client import HTTPConnection, HTTPSConnection
import json
import ssl
import sys
from urllib.parse import urlsplit


def check(base, password, certificate=None):
    site = urlsplit(base)
    if site.scheme == "https":
        connection = HTTPSConnection(site.hostname, site.port, timeout=10,
                                     context=ssl.create_default_context(cafile=certificate))
    else:
        connection = HTTPConnection(site.hostname, site.port, timeout=10)

    def request(path, expected, data=None, token=None):
        headers = {"Origin": base, "Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        body = json.dumps(data).encode() if data is not None else None
        connection.request("POST" if body else "GET", path, body=body, headers=headers)
        response = connection.getresponse()
        result = response.read()
        assert response.status == expected, (path, response.status, expected)
        return result

    try:
        assert b'id="app"' in request("/", 200)
        assert request("/healthz", 200).strip() == b"ok"
        request("/api/user/auth/me", 404)
        request("/actuator/health", 404)
        request("/api/admin/auth/me", 401)
        request("/api/admin/system-settings/tag-analysis", 401)
        request("/api/admin/models/ai-tag-analysis", 401)
        token = json.loads(request("/api/admin/auth/login", 200,
                                   {"employeeNo": "admin", "password": password}))["token"]
        assert json.loads(request("/api/admin/auth/me", 200, token=token))["employeeNo"] == "admin"
        settings = json.loads(request("/api/admin/system-settings/tag-analysis", 200, token=token))
        assert isinstance(settings["enabled"], bool) and settings["version"] >= 1
        assert isinstance(json.loads(request("/api/admin/models/ai-tag-analysis", 200, token=token)), list)
        checks = json.loads(request("/api/admin/operations/release-preflight", 200, token=token))["checks"]
        assert not [c["code"] for c in checks if c["status"] == "critical"], "preflight"
        request("/api/admin/auth/logout", 204, {}, token)
        request("/api/admin/auth/me", 401, token=token)
    finally:
        connection.close()
    print("PASS admin login, authorization, artifact inventory, logout and route isolation", base)


if __name__ == "__main__":
    check(sys.argv[1], sys.stdin.read(), *sys.argv[2:])
