"""Login regression for a disposable, newly installed management gateway."""
from http.client import HTTPConnection
import json
import os
import secrets


def check(port, password, employee="admin"):
    def request(path, expected, data=None, token=None, method=None):
        headers = {"Origin": f"http://127.0.0.1:{port}", "Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        body = json.dumps(data).encode() if data is not None else None
        client = HTTPConnection("127.0.0.1", port, timeout=10)
        try:
            client.request(method or ("POST" if body else "GET"), "/api/admin/" + path, body, headers)
            response = client.getresponse()
            assert response.status == expected, (path, response.status, expected)
            if expected == 200:
                return json.loads(response.read())
        finally:
            client.close()

    def login(no, secret, status=200):
        return request("auth/login", status, {"employeeNo": no, "password": secret})

    def logout(token):
        request("auth/logout", 204, {}, token)
        request("auth/me", 401, token=token)

    request("auth/me", 401)
    request("system-settings/wechat-login", 401)
    request("auth/logout", 401, {})
    login(employee, secrets.token_urlsafe(24), 401)
    token = login(employee, password)["token"]
    try:
        session = request("auth/me", 200, token=token)
        assert session["employeeNo"] == employee and "admin.auth" in session["permissions"]
        granted = set(session["permissions"])
        assert len(granted) == len(session["permissions"])
        assert {"models.transfer", "models.read", "models.write", "system_settings.read",
                "system_settings.write"} <= granted
        login_settings = request("system-settings/wechat-login", 200, token=token)
        assert login_settings["enabled"] is False and login_settings["version"] == 1
        assert not login_settings["websiteSecretConfigured"] and not login_settings["serviceSecretConfigured"]
        assert "websiteSecret" not in login_settings and "serviceSecret" not in login_settings
        assert isinstance(request("access/audits?limit=1", 200, token=token), list)
        for path in ("access/permissions", "access/roles/OPS_ADMIN/permissions"):
            assert {"admin.auth", "models.transfer"}.isdisjoint(p["code"] for p in request(path, 200, token=token))
        for code in ("admin.auth", "models.transfer"):
            request("access/roles/OPS_ADMIN/permissions", 400, {"permissionCodes": [code]}, token, "PUT")
        operator = "operator-" + secrets.token_hex(5)
        secret = secrets.token_hex(22)
        request("access/users", 200, {"employeeNo": operator, "displayName": "Temporary operator",
                "password": secret, "status": "active", "roleCode": "OPS_ADMIN"}, token)
        disabled = "disabled-" + secrets.token_hex(5)
        request("access/users", 200, {"employeeNo": disabled, "displayName": "Disabled operator",
                "password": secret, "status": "disabled", "roleCode": "OPS_ADMIN"}, token)
        login(disabled, secret, 401)
    finally:
        logout(token)

    token = login(operator, secret)["token"]
    try:
        session = request("auth/me", 200, token=token)
        assert session["employeeNo"] == operator and "admin.auth" not in session["permissions"]
        assert "dashboard.read" in session["permissions"]
        assert "models.transfer" not in session["permissions"]
        for action in ("export", "preview", "import"):
            request("models/transfer/" + action, 403, {}, token)
        request("access/audits?limit=1", 403, token=token)
        request("system-settings/wechat-login", 403, token=token)
    finally:
        logout(token)
    print("PASS database super admin, audit isolation, operator session, disabled account and logout")


if __name__ == "__main__":
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted":
        raise SystemExit("Only run on a disposable CI host.")
    check(9080, os.environ["ADMIN_TEST"])
