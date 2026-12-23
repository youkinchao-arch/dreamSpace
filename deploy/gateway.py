"""Serve each shipped UI and its matching API on the configured listener."""
from pathlib import Path
from urllib.parse import urlsplit

from settings import PORTS, ROLES


def origin_settings(public):
    # Never infer the origin from a client-supplied Forwarded or X-Forwarded-* header.
    # Keep Origin intact so Spring can reject requests from other sites.
    if public:
        # The TLS proxy may replace Host. Keep direct same-origin HTTP usable on the private listener.
        return f"""vars external_host {urlsplit(public).netloc}
      vars external_scheme https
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
        sites.append(f"""
http://:{port} {{
  bind {bind}
  header {{
    -Server
    X-Content-Type-Options nosniff
    Referrer-Policy strict-origin-when-cross-origin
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
    request_body {{
      max_size 52428800
    }}
    route {{
      {origin_settings(public)}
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
