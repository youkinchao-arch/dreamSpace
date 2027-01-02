"""Serve each shipped UI and its matching API on the configured listener."""
from pathlib import Path
from urllib.parse import urlsplit

from settings import PORTS, ROLES


def user_browser_origin(public):
    """Use the validated user site's browser spelling without changing saved or payment URLs."""
    if not public:
        return ""
    site = urlsplit(public)
    host = f"[{site.hostname}]" if ":" in site.hostname else site.hostname
    return "https://" + host + ("" if site.port in (None, 443) else f":{site.port}")


def origin_settings(public, browser_origin=""):
    # Never infer the origin from a client-supplied Forwarded or X-Forwarded-* header.
    # Keep Origin intact so Spring can reject requests from other sites.
    if public:
        # A browser lowercases the host and omits :443. Match just that trusted
        # origin, without reflecting Origin or changing the legacy gateway path.
        browser = ""
        if browser_origin and browser_origin != public:
            browser = f"""
      @user_browser header Origin {browser_origin}
      vars @user_browser external_host {urlsplit(browser_origin).netloc}"""
        # The TLS proxy may replace Host. Keep direct same-origin HTTP usable on the private listener.
        return f"""vars external_host {urlsplit(public).netloc}
      vars external_scheme https{browser}
      @direct_http expression `{{http.request.header.Origin}} == "http://" + {{http.request.hostport}}`
      vars @direct_http external_host {{http.request.hostport}}
      vars @direct_http external_scheme http"""
    # Compare the full authority, including a non-standard port, before restoring HTTPS.
    return """vars external_host {http.request.hostport}
      vars external_scheme http
      @same_https expression `{http.request.header.Origin} == "https://" + {http.request.hostport}`
      vars @same_https external_scheme https"""


def gateway(config, role, release: Path, ports=None):
    ports = ports or PORTS
    sites = []
    for side in ("user", "admin"):
        service = side + "-api"
        if service not in ROLES[role]:
            continue
        port = config[side.upper() + "_PORT"]
        bind = config[side.upper() + "_BIND"]
        if side == "admin" and bind == "0.0.0.0":
            # A wildcard TCP listener can otherwise include IPv6 interfaces as well.
            bind = "tcp4/0.0.0.0"
        document_root = release / "apps" / (side + "-web") / "dist"
        public = config[side.upper() + "_PUBLIC_URL"]
        # The site policy must not override the OAuth callback's no-referrer response.
        referrer = "header >Referrer-Policy strict-origin-when-cross-origin"
        body_limit = """request_body {
      max_size 52428800
    }"""
        if side == "user":
            # Only the authenticated, single-file video reference route accepts up to 100 decimal MB.
            body_limit = """@video_material path /api/user/generation/video-materials
    @ordinary not path /api/user/generation/video-materials
    request_body @video_material {
      max_size 100000000
    }
    request_body @ordinary {
      max_size 52428800
    }"""
            referrer = """@wechat_return path /api/user/auth/wechat/callback
  @other_pages not path /api/user/auth/wechat/callback
  header @wechat_return >Referrer-Policy no-referrer
  header @other_pages >Referrer-Policy strict-origin-when-cross-origin"""
        sites.append(f"""
http://:{port} {{
  bind {bind}
  {referrer}
  header {{
    -Server
    X-Content-Type-Options nosniff
    X-Frame-Options SAMEORIGIN
  }}
  handle /healthz {{
    rewrite * /actuator/health
    reverse_proxy 127.0.0.1:{ports[service]} {{
      @ok status 200
      handle_response @ok {{
        respond "ok" 200
      }}
      handle_response {{
        respond "unavailable" 503
      }}
    }}
  }}
  handle /api/{side}/* {{
    {body_limit}
    route {{
      {origin_settings(public, user_browser_origin(public) if side == "user" else "")}
      reverse_proxy 127.0.0.1:{ports[service]} {{
        header_up -Forwarded
        header_up -X-Forwarded-Port
        header_up -X-Forwarded-Prefix
        header_up -X-Forwarded-Ssl
        header_up -X-Real-IP
        header_up X-Forwarded-Host {{http.vars.external_host}}
        header_up X-Forwarded-Proto {{http.vars.external_scheme}}
      }}
    }}
  }}
  @private path /api /api/* /actuator /actuator/* /.*
  handle @private {{
    respond 404
  }}
  handle {{
    root * "{document_root}"
    header Cache-Control "no-cache"
    file_server
  }}
}}
""")
    if not sites:
        return ""
    return "{\n  admin off\n  auto_https off\n  persist_config off\n}\n" + "".join(sites)
