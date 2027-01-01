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
        tag_models = "/api/admin/models/ai-tag-analysis"
        # Keep the legacy route protected. A missing version stops before any model lookup or call.
        legacy_test = tag_models + "/00000000-0000-0000-0000-000000000000/test"
        request(tag_models, 401)
        request("/api/admin/models/presets", 401)
        request("/api/admin/models/drafts?media=image", 401)
        request("/api/admin/models/drafts/preview", 401, {})
        for action in ("export", "preview", "import"):
            request("/api/admin/models/transfer/" + action, 401, {})
        request(legacy_test, 401, {})
        token = json.loads(request("/api/admin/auth/login", 200,
                                   {"employeeNo": "admin", "password": password}))["token"]
        session = json.loads(request("/api/admin/auth/me", 200, token=token))
        assert session["employeeNo"] == "admin" and "models.transfer" in session["permissions"]
        settings = json.loads(request("/api/admin/system-settings/tag-analysis", 200, token=token))
        assert isinstance(settings["enabled"], bool) and settings["version"] >= 1
        models = json.loads(request(tag_models, 200, token=token))
        presets = json.loads(request("/api/admin/models/presets", 200, token=token))
        assert len(presets) == 44 and len({p["code"] for p in presets}) == 44
        videos = [p for p in presets if p["media"] == "video"]
        assert len(videos) == 12 and sum(len(p["definition"]["modes"]) for p in videos) == 25
        templates = json.loads(request("/api/admin/models/presets/templates", 200, token=token))
        codes = {p["code"] for p in templates}
        assert {"I35", "I36", "I37", "I38", "I39", "V13", "V14"} <= codes
        for path in ("publications", "video/publications"):
            catalog = json.loads(request("/api/admin/models/" + path, 200, token=token))
            assert catalog["items"] == [] and catalog.get("defaultId") is None
        for media in ("image", "video"):
            assert json.loads(request("/api/admin/models/drafts?size=100&media=" + media, 200, token=token))["total"] == 0
        assert isinstance(models, list)
        for model in models:
            assert isinstance(model["keyConfigured"], bool)
            assert not {"apiKey", "encryptedApiKey", "encrypted_api_key"}.intersection(model)
        assert json.loads(request(legacy_test, 400, {}, token))["code"] == "MODEL_CONFIGURATION_ERROR"
        checks = json.loads(request("/api/admin/operations/release-preflight", 200, token=token))["checks"]
        assert not [c["code"] for c in checks if c["status"] == "critical"], "preflight"
        request("/api/admin/auth/logout", 204, {}, token)
        request("/api/admin/auth/me", 401, token=token)
    finally:
        connection.close()
    print("PASS admin login, authorization, artifact inventory, logout and route isolation", base)


if __name__ == "__main__":
    check(sys.argv[1], sys.stdin.read(), *sys.argv[2:])
