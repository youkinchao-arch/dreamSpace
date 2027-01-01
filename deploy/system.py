"""systemd activation, host-local health checks and recovery to the last confirmed revision."""
from __future__ import annotations

import json
from http.client import HTTPConnection, HTTPException
import os
from pathlib import Path
import re
import socket
import subprocess
import time
import uuid

from build import (BASE_ENV, BOOT, CHECKER, HOME, RELEASES, account, as_user, directory, jar_path,
                   sha, verify_release)
from gateway import gateway, user_browser_origin
from settings import (ADMIN, ADMIN_SITE, DEFAULTS, DEPENDENCIES, PORTS, ROLES, VIDEO_TOOLS, Problem, atomic, common_env, lines,
                      read, require, service_env, systemd_lines, validate)

ETC = Path("/etc/dreamspace")
VERSIONS = ETC / "versions"
STATE = ETC / "state.conf"
SWITCHING = ETC / "switching.conf"
EDIT = ETC / "settings.env"
IDENTITY = ETC / "identity.env"
UNITS = Path("/etc/systemd/system")
GATEWAYS = HOME / "gateways"
MANAGED = "# Managed by Dream Space host installer\n"
SETTINGS = DEPENDENCIES + ADMIN + tuple(DEFAULTS) + tuple(ADMIN_SITE) + VIDEO_TOOLS


def host_check(release, config, keys, mode):
    meta = json.loads((release / "inventory.json").read_text())
    service = ROLES[keys["DS_ROLE"]][0]
    setup = mode in ("init", "bootstrap", "upgrade")
    environment = {**BASE_ENV, **common_env(config, keys)}
    if setup:
        require(service == "admin-api", "仅管理机可初始化或升级数据库")
        environment.update({key: config[key] for key in ADMIN})
        # The database commits before systemd starts. Keep a non-secret, host-local ID
        # so a retry can finish a failed check without trying passwords on other users.
        pending = ETC / "initial-admin.pending"
        if not pending.exists():
            atomic(pending, str(uuid.uuid4()))
        environment["DS_INITIAL_ADMIN_ID"] = str(uuid.UUID(pending.read_text()))
    entry = "InstallAdmin" if setup else "HostCheck"
    process = subprocess.run([meta["java"], "-Xmx192m", "-XX:ActiveProcessorCount=2",
                              "-Dloader.path=" + str(release / "host.jar"),
                              "-Dloader.main=com.dreamspace.host." + entry, "-cp",
                              release / jar_path(service), BOOT, mode],
                             env=environment, cwd=release, stdout=subprocess.PIPE if setup else None,
                             text=True, encoding="utf-8", **as_user(account(CHECKER)), timeout=600)
    require(process.returncode == 0, f"主机依赖检查未通过（{mode}）")
    if not setup:
        return False
    messages = process.stdout.splitlines()
    require(messages and messages[-1] in ("ADMIN_LOGIN_CHECK_REQUIRED", "ADMIN_BOOTSTRAP_EXISTING"),
            "未能确认管理员初始化结果，请核对数据库和构建版本")
    for message in messages[:-1]:
        print(message)
    needs_login = messages[-1] == "ADMIN_LOGIN_CHECK_REQUIRED"
    print("初始管理员已入库，服务启动后将检查登录。" if needs_login else
          "已有管理工号，原密码、状态和角色不变。请使用数据库中的工号登录。")
    return needs_login


def unit(name, work, command, *, environment=None):
    extra = ""
    if environment:
        extra = f"EnvironmentFile={environment}\n"
    else:
        extra = ("AmbientCapabilities=CAP_NET_BIND_SERVICE\nCapabilityBoundingSet=CAP_NET_BIND_SERVICE\n"
                 "Environment=XDG_DATA_HOME=/var/lib/dreamspace-gateway/data\n"
                 "Environment=XDG_CONFIG_HOME=/var/lib/dreamspace-gateway/config\n")
    return MANAGED + f"""[Unit]
Description=Dream Space {name}
Wants=network-online.target
After=network-online.target
StartLimitIntervalSec=120
StartLimitBurst=5

[Service]
Type=exec
User=ds-{name}
DynamicUser=yes
StateDirectory=dreamspace-{name}
StateDirectoryMode=0700
WorkingDirectory={work}
{extra}ExecStart={command}
Restart=on-failure
RestartSec=5
TimeoutStopSec=90
UMask=0077
NoNewPrivileges=yes
PrivateTmp=yes
PrivateDevices=yes
ProtectSystem=strict
ProtectHome=yes
ProtectKernelTunables=yes
ProtectControlGroups=yes
ProtectKernelModules=yes
RestrictSUIDSGID=yes
LockPersonality=yes
LimitNOFILE=65536
LimitCORE=0

[Install]
WantedBy=multi-user.target
"""


def unit_name(name):
    return f"dreamspace-{name}.service"


def services(role):
    names = list(ROLES[role])
    if role != "worker":
        names.append("gateway")
    return [unit_name(name) for name in names]


def gateway_path(version):
    return GATEWAYS / (version.name + ".conf")


def prepare(release, config, keys):
    meta = verify_release(release)
    role = keys["DS_ROLE"]
    require(role == meta["role"], "构建版本角色与主机不一致")
    directory(VERSIONS, 0o700)
    directory(GATEWAYS)
    version = VERSIONS / uuid.uuid4().hex
    directory(version, 0o700)
    atomic(version / "settings.env", lines(config))
    for app in ROLES[role]:
        env = version / (app + ".env")
        atomic(env, systemd_lines(service_env(app, config, keys)))
        heap = 768 if app == "generation-worker" else 512
        command = (f'{meta["java"]} -Xms64m -Xmx{heap}m -XX:ActiveProcessorCount=2 '
                   f'-Dloader.path={release}/host.jar -cp {release / jar_path(app)} {BOOT}')
        atomic(version / unit_name(app), unit(app, release, command, environment=env))
    site = gateway(config, role, release)
    files = {}
    if site:
        path = gateway_path(version)
        atomic(path, site, 0o644)
        binary = meta["gateway"]
        subprocess.run([binary, "fmt", "--overwrite", path], check=True,
                       env={**BASE_ENV, "XDG_CONFIG_HOME": str(ETC)})
        path.chmod(0o644)
        subprocess.run([binary, "validate", "--config", path, "--adapter", "caddyfile"],
                       cwd=release, env={**BASE_ENV, "HOME": "/tmp"}, stdout=subprocess.DEVNULL,
                       stderr=subprocess.PIPE, check=True, **as_user(account(CHECKER)))
        files[str(path)] = sha(path)
        command = f"{binary} run --config {path} --adapter caddyfile"
        atomic(version / unit_name("gateway"), unit("gateway", release, command))
    files.update({str(p): sha(p) for p in version.iterdir()})
    files[str(release / "inventory.json")] = sha(release / "inventory.json")
    atomic(version / "metadata", json.dumps({"release": release.name, "files": files}))
    return version


def checked(version, keys):
    require(version.parent == VERSIONS and re.fullmatch("[0-9a-f]{32}", version.name)
            and version.is_dir() and not version.is_symlink(), "配置版本目录异常")
    meta = json.loads((version / "metadata").read_text())
    for name, expected in meta["files"].items():
        path = Path(name)
        require(path.is_file() and not path.is_symlink() and sha(path) == expected,
                f"版本文件校验失败 {path.name}")
    release = RELEASES / meta["release"]
    inventory = verify_release(release)
    require(inventory["role"] == keys["DS_ROLE"], "版本与当前节点不匹配")
    config = validate(read(version / "settings.env", SETTINGS), keys["DS_ROLE"])
    return release, config


def state():
    if not STATE.exists():
        return None, None
    value = json.loads(STATE.read_text())
    return VERSIONS / value["current"], (VERSIONS / value["previous"] if value["previous"] else None)


def request(port, path, expected, marker="", host="127.0.0.1", *, expected_body=None, origin=None, payload=None):
    conn = HTTPConnection(host, int(port), timeout=3)
    try:
        headers = {"Origin": origin} if origin else {}
        if payload is None:
            conn.request("GET", path, headers=headers)
        else:
            headers["Content-Type"] = "application/json"
            conn.request("POST", path, body=json.dumps(payload).encode(), headers=headers)
        reply = conn.getresponse()
        body = reply.read(len(expected_body) + 1 if expected_body is not None else 524288)
        return (reply.status == expected and marker.encode() in body
                and (expected_body is None or body == expected_body))
    except (OSError, HTTPException):
        return False
    finally:
        conn.close()


def ready(app, config, release):
    port = PORTS[app]
    if not (request(port, "/actuator/health", 200, '"status":"UP"')
            and request(port, "/actuator/info", 200, '"service":"dream-space"')):
        return False
    if app == "generation-worker":
        return True
    side = app.removesuffix("-api")
    peer = "admin" if side == "user" else "user"
    port = config[side.upper() + "_PORT"]
    bind = config[side.upper() + "_BIND"]
    host = "127.0.0.1" if bind == "0.0.0.0" else bind
    marker = 'id="vue-root"' if side == "user" else 'id="app"'
    # An old gateway can still serve a healthy API and the same HTML mount point.
    index = release / "apps" / (side + "-web") / "dist" / "index.html"
    origin = config[side.upper() + "_PUBLIC_URL"] or f"http://{host}:{port}"
    # Check only features declared by the release being activated. A rollback
    # to an older user API must still be able to pass its original checks.
    features = json.loads((release / "inventory.json").read_text()).get("features", []) if side == "user" else []
    if "wechat-login" in features and config["USER_PUBLIC_URL"]:
        origin = user_browser_origin(config["USER_PUBLIC_URL"])
    if "inspiration-discovery" in features:
        if not (request(port, "/api/user/inspirations/feed?category=recommended&limit=1", 200, '"items"', host, origin=origin)
                and request(port, "/api/user/inspirations/tags?category=recommended&limit=1", 200, "[", host, origin=origin)):
            return False
    if "public-inspiration-detail" in features:
        # Invalid UUID distinguishes the new handler from a generic 404 even on an empty site.
        if not request(port, "/api/user/inspirations/bad-id", 400, "", host, origin=origin, expected_body=b""):
            return False
    if "account-rewards" in features:
        # Read only. Never check in or mint an invitation on a deployment health probe.
        if not request(port, "/api/user/rewards", 401, '"errors.sessionExpired"', host, origin=origin):
            return False
    if "wechat-login" in features:
        # This read does not start an authorization, contact WeChat or set a browser cookie.
        if not request(port, "/api/user/auth/wechat/options", 200, '"website"', host, origin=origin):
            return False
    if "optional-email" in features:
        # Empty unauthenticated requests must stop before checking a puzzle or contacting SMTP.
        for action in ("profile/email", "profile/email/verification-codes"):
            if not request(port, "/api/user/auth/" + action, 401, '"errors.sessionExpired"', host,
                           origin=origin, payload={}):
                return False
    if "user-slider" in features:
        # No password, email address or valid answer. The temporary puzzle expires on its own.
        if not request(port, "/api/user/auth/slider-challenges", 200, '"challengeId"', host,
                       origin=origin, payload={"purpose": "login", "binding": "install-" + uuid.uuid4().hex}):
            return False
        for action in ("login", "verification-codes"):
            if not request(port, "/api/user/auth/" + action, 400, '"errors.sliderInvalid"', host,
                           origin=origin, payload={}):
                return False
    return (request(port, "/", 200, marker, host, expected_body=index.read_bytes())
            and request(port, "/healthz", 200, "ok", host)
            and request(port, f"/api/{side}/auth/me", 401, "", host, origin=origin)
            and request(port, f"/api/{peer}/auth/me", 404, "", host)
            and request(port, "/actuator/health", 404, "", host))


def systemctl(*args, check=True):
    return subprocess.run(["systemctl", *args], env=BASE_ENV, check=check,
                          timeout=180, stdout=subprocess.PIPE, text=True)


def health(release, config, keys, wait=120):
    role = keys["DS_ROLE"]
    deadline = time.monotonic() + wait
    todo = list(ROLES[role])
    while True:
        todo = [app for app in todo if not ready(app, config, release)]
        if not todo or time.monotonic() >= deadline:
            break
        if any(systemctl("is-failed", "--quiet", service, check=False).returncode == 0
               for service in services(role)):
            break
        time.sleep(2)
    require(not todo, "未就绪 " + ", ".join(todo) + "。请检查服务日志、网关首页版本和站点来源配置")
    for service in services(role):
        require(systemctl("is-active", "--quiet", service, check=False).returncode == 0,
                f"{service} 未运行")
    if "generation-worker" in ROLES[role]:
        host_check(release, config, keys, "worker")
    print("已通过本机检查 " + "、".join(ROLES[role]) + ("、网关及访问隔离" if role != "worker" else ""))


def check_port(host, port):
    with socket.socket() as sock:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.bind((host, port))
        except OSError:
            raise Problem(f"无法监听 {host}:{port}。请检查本机地址、端口占用、USER_BIND、USER_PORT、"
                          "ADMIN_BIND 或 ADMIN_PORT。") from None


def free_ports(config, role):
    ports = [("127.0.0.1", PORTS[app]) for app in ROLES[role]]
    if "admin-api" in ROLES[role]:
        ports.append((config["ADMIN_BIND"], int(config["ADMIN_PORT"])))
    if "user-api" in ROLES[role]:
        ports.append((config["USER_BIND"], int(config["USER_PORT"])))
    for host, port in ports:
        check_port(host, port)


def check_admin_change(config, saved, role):
    """Check new endpoints before downtime, accounting for our still-running gateway."""
    if "admin-api" not in ROLES[role]:
        return
    host, port = config["ADMIN_BIND"], config["ADMIN_PORT"]
    if (host, port) == (saved["ADMIN_BIND"], saved["ADMIN_PORT"]):
        return
    for side in ("ADMIN", "USER"):
        if side.lower() + "-api" not in ROLES[role] or saved[side + "_PORT"] != port:
            continue
        previous = saved[side + "_BIND"]
        if previous == host or "0.0.0.0" in (previous, host):
            # Only test the interface here. The old service owns the port until activation.
            check_port(host, 0)
            return
    check_port(host, int(port))


def own_units(names):
    for name in names:
        target = UNITS / name
        require(not target.is_symlink() and (not target.exists() or target.read_text().startswith(MANAGED)),
                f"拒绝覆盖已有服务 {name}")
        if not target.exists():
            fragment = systemctl("show", "--property=FragmentPath", "--value", name, check=False).stdout.strip()
            require(not fragment or fragment == str(target), f"主机已有其他同名服务 {name}")


def start_version(version, keys):
    release, config = checked(version, keys)
    names = services(keys["DS_ROLE"])
    for name in names:
        atomic(UNITS / name, (version / name).read_text(), 0o644)
    systemctl("daemon-reload")
    failed = [name for name in names if systemctl("is-failed", "--quiet", name, check=False).returncode == 0]
    if failed:
        systemctl("reset-failed", *failed)
    systemctl("start", *names)
    health(release, config, keys)
    systemctl("enable", "--quiet", *names)
    return config


def recover(keys, *, resume=False):
    """Recover only compatible services. A committed migration requires the verified candidate."""
    current, previous = state()
    pending = json.loads(SWITCHING.read_text())
    if current and pending["candidate"] == current.name:
        _, cfg = checked(current, keys)
        atomic(EDIT, lines(cfg))
        SWITCHING.unlink()
        if pending.get("migrated_from"):
            (ETC / "initial-admin.pending").unlink(missing_ok=True)
        return
    if pending.get("migrated_from"):
        require(current and pending["migrated_from"] == current.name, "切换起点不匹配，请核对版本和账本")
        require(resume, "数据库已升级，不能回退旧程序。请排除启动故障后执行 sudo ./install.sh 重试原候选版本")
        candidate = VERSIONS / pending["candidate"]
        release, cfg = checked(candidate, keys)
        require(validate(read(EDIT, SETTINGS), keys["DS_ROLE"]) == cfg, "切换中配置已变更，请先恢复本次升级配置")
        host_check(release, cfg, keys, "verify")
        print("数据库已升级，正在重试已核验的原候选版本。", flush=True)
        activate(candidate, keys, migrated=True, bootstrap_admin=pending.get("bootstrap_admin", False))
        (ETC / "initial-admin.pending").unlink(missing_ok=True)
        return
    names = services(keys["DS_ROLE"])
    own_units(names)
    print("中断或启动检查失败，正在恢复服务状态。未回退或清空数据库。", flush=True)
    present = [name for name in names if (UNITS / name).exists()]
    if present:
        systemctl("stop", *present)
    if current:
        release, cfg = checked(current, keys)
        host_check(release, cfg, keys, "verify")
        start_version(current, keys)
        atomic(EDIT, lines(cfg))
        print("上一版服务与配置已恢复并通过检查。")
    elif present:
        systemctl("disable", "--quiet", *present, check=False)
        for name in present:
            (UNITS / name).unlink()
        systemctl("daemon-reload")
    SWITCHING.unlink()


def admin_bootstrap_smoke(config):
    """Only for a newly committed account. Always contact the on-host gateway, never an external URL."""
    bind = config.get("ADMIN_BIND", "127.0.0.1")
    host = "127.0.0.1" if bind == "0.0.0.0" else bind
    port = int(config["ADMIN_PORT"])
    origin = config.get("ADMIN_PUBLIC_URL") or f"http://{host}:{port}"

    def call(path, expected, data=None, token=None):
        headers = {"Content-Type": "application/json", "Origin": origin,
                   "X-Request-Id": "install-check-" + uuid.uuid4().hex}
        if token:
            headers["Authorization"] = "Bearer " + token
        body = json.dumps(data).encode() if data is not None else None
        conn = HTTPConnection(host, port, timeout=10)
        try:
            conn.request("POST" if body else "GET", "/api/admin/" + path, body, headers)
            response = conn.getresponse()
            require(response.status == expected,
                    f"初始管理员自检 {path} 返回 HTTP {response.status}，请核查管理端认证、权限和网关")
            if expected == 200:
                return json.loads(response.read(65536))
        except (OSError, HTTPException, ValueError):
            raise Problem(f"初始管理员自检 {path} 无法获取有效响应，请检查管理端和网关") from None
        finally:
            conn.close()

    employee = config["ADMIN_EMPLOYEE_NO"]
    login = call("auth/login", 200, {"employeeNo": employee, "password": config["ADMIN_PASSWORD"]})
    token = login.get("token") if isinstance(login, dict) else None
    require(isinstance(token, str) and re.fullmatch("[0-9a-f-]{36}", token), "初始管理员登录未返回有效会话")
    try:
        session = call("auth/me", 200, token=token)
        require(isinstance(session, dict) and session.get("employeeNo") == employee
                and isinstance(session.get("permissions"), list) and "admin.auth" in session["permissions"],
                "初始管理员会话的工号或权限不正确")
        require(isinstance(call("access/audits?limit=1", 200, token=token), list), "初始管理员无法读取操作日志")
    finally:
        call("auth/logout", 204, {}, token)
    call("auth/me", 401, token=token)
    print("新管理员登录、会话、审计、退出和失效检查通过。")


def activate(version, keys, *, bootstrap_admin=False, migrated=False):
    current, _ = state()
    names = services(keys["DS_ROLE"])
    own_units(names)
    checked(version, keys)
    # A clean Caddy stop leaves the previous start count intact. Repeated planned
    # switches must not exhaust the gateway's crash-loop budget or block rollback.
    web = unit_name("gateway")
    if current and web in names and systemctl("is-active", "--quiet", web, check=False).returncode == 0:
        systemctl("reset-failed", web)
    marker = {"candidate": version.name}
    if migrated:
        require(current and current != version, "迁移切换缺少原版本")
        marker.update(migrated_from=current.name, bootstrap_admin=bool(bootstrap_admin))
    atomic(SWITCHING, json.dumps(marker))
    try:
        if current:
            systemctl("stop", *names)
        cfg = start_version(version, keys)
        if bootstrap_admin:
            admin_bootstrap_smoke(cfg)
        atomic(EDIT, lines(cfg))
        atomic(STATE, json.dumps({"current": version.name, "previous": current.name if current else None}))
        SWITCHING.unlink()
    except (Exception, KeyboardInterrupt) as error:
        if migrated and state()[0] != version:
            systemctl("stop", *names)
            detail = str(error) if isinstance(error, Problem) else type(error).__name__
            raise Problem(f"数据库已升级，服务切换未完成（{detail}）。保持停写，排除故障后执行 sudo ./install.sh 重试原候选版本") from error
        recover(keys)
        raise
