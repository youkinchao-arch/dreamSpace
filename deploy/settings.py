"""Host-only configuration. Input files are data, never shell programs."""
from __future__ import annotations

import base64
import getpass
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import stat
import sys
import tempfile
from urllib.parse import parse_qsl, quote, urlsplit
import uuid

ROLES = {
    "all": ("admin-api", "user-api", "generation-worker"),
    "admin": ("admin-api",),
    "user": ("user-api",),
    "worker": ("generation-worker",),
    "server": ("user-api", "generation-worker"),
}
PORTS = {"user-api": 8081, "admin-api": 8082, "generation-worker": 8083}
ADMIN = ("ADMIN_EMPLOYEE_NO", "ADMIN_PASSWORD")
DEPENDENCIES = (
    "DATABASE_URL", "DATABASE_USERNAME", "DATABASE_PASSWORD", "REDIS_URL",
    "OBJECT_STORAGE_BACKEND", "OBJECT_STORAGE_ENDPOINT", "OBJECT_STORAGE_BUCKET",
    "OBJECT_STORAGE_ACCESS_KEY", "OBJECT_STORAGE_SECRET_KEY", "OBJECT_STORAGE_REGION",
    "OBJECT_STORAGE_PATH_STYLE",
)
DEFAULTS = {
    "OBJECT_STORAGE_BACKEND": "s3-compatible", "OBJECT_STORAGE_REGION": "us-east-1",
    "OBJECT_STORAGE_PATH_STYLE": "true", "USER_PORT": "80", "ADMIN_PORT": "9080",
    "USER_PUBLIC_URL": "", "USER_BIND": "0.0.0.0",
}
ADMIN_SITE = {"ADMIN_BIND": "127.0.0.1", "ADMIN_PUBLIC_URL": ""}
SHARED = ("DS_CLUSTER_ID", "ADMIN_CREDENTIAL_ENCRYPTION_KEY")
LOCAL = ("DS_ROLE", "DS_NODE_ID")
VIDEO_TOOLS = ("DS_FFMPEG", "DS_FFPROBE")
QUEUE = {
    "QUEUE_STREAM": "dreamspace:generation:tasks", "QUEUE_GROUP": "generation-workers",
    "QUEUE_LEASE_SECONDS": "60", "QUEUE_BATCH_SIZE": "4", "CONCURRENCY_PER_USER": "2",
    "CONCURRENCY_PER_NODE": "8", "CONCURRENCY_PLATFORM": "32", "QUEUE_WORKER_CONCURRENCY": "4",
}


class Problem(Exception):
    """A safe diagnostic. Never include credential material in messages."""


def require(ok, message):
    if not ok:
        raise Problem(message)


def atomic(path: Path, body: str, mode=0o600):
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=".draft-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as target:
            target.write(body)
            target.flush()
            os.fsync(target.fileno())
            os.fchmod(target.fileno(), mode)
        os.replace(name, path)
    finally:
        Path(name).unlink(missing_ok=True)


def check_value(name, value):
    require(len(value) <= 4096 and value == value.strip()
            and not any(ord(c) < 32 or ord(c) == 127 for c in value)
            and "${" not in value and "#{" not in value,
            f"{name} 不能包含控制符、首尾空格或 Spring 占位符")


def read(path: Path, allowed, *, private=True):
    flags = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK
    with os.fdopen(os.open(path, flags), "r", encoding="utf-8") as source:
        info = os.fstat(source.fileno())
        require(stat.S_ISREG(info.st_mode) and info.st_size <= 65536, "需要普通的小型配置文件")
        if private:
            require(info.st_uid == os.geteuid() and not info.st_mode & 0o077,
                    f"请先将 {path} 设为当前执行账户所有，权限 0600")
        result = {}
        for i, line in enumerate(source, 1):
            line = line.rstrip("\r\n")
            if not line.strip() or line.lstrip().startswith("#"):
                continue
            key, sep, value = line.partition("=")
            require(sep and key in allowed and key not in result, f"{path} 第 {i} 行配置名无效或重复")
            check_value(key, value)
            result[key] = value
        return result


def lines(values):
    for key, value in values.items():
        check_value(key, value)
    return "".join(f"{key}={value}\n" for key, value in values.items())


def systemd_lines(values):
    # EnvironmentFile supports double-quoted strings. No command or variable expansion.
    def escape(v):
        return v.replace("\\", "\\\\").replace('"', '\\"')
    return "".join(f'{key}="{escape(value)}"\n' for key, value in values.items())


def parsed(key, value, schemes):
    try:
        url = urlsplit(value)
        require(url.scheme in schemes and url.hostname and url.port != 0 and not url.fragment
                and not any(c.isspace() for c in value) and "\\" not in value
                and re.fullmatch(r"[a-zA-Z0-9.:-]+", url.hostname)
                and not url.hostname.endswith(".invalid")
                and not re.search(r"%(?![\da-fA-F]{2})", value), f"{key} 地址或端口有误，请填写实际地址")
        return url
    except ValueError:
        raise Problem(f"{key} 地址或端口有误") from None


def database_url(value):
    if value.startswith("jdbc:"):
        value = value[5:]
    if value.startswith("postgres://"):
        value = "postgresql://" + value[11:]
    if "://" not in value:
        value = "postgresql://" + value
    return "jdbc:" + value


def admin_bind(value):
    try:
        ip = ipaddress.IPv4Address(value)
    except ValueError:
        raise Problem("ADMIN_BIND 需要本机 IPv4 地址，例如 127.0.0.1 或 10.0.0.15") from None
    unicast = not (value.startswith("0.") or ip.is_multicast or ip.is_reserved)
    require(str(ip) == value and (ip.is_unspecified or unicast),
            "ADMIN_BIND 请填写本机单播 IPv4 地址或 0.0.0.0")


def validate(values, role):
    control = "admin-api" in ROLES[role]
    required = DEPENDENCIES + (ADMIN if control else ())
    defaults = {**DEFAULTS, **({"ADMIN_EMPLOYEE_NO": "admin", **ADMIN_SITE} if control else {})}
    optional = set(VIDEO_TOOLS) if "generation-worker" in ROLES[role] else set()
    for name in optional.intersection(values):
        path = values[name]
        require(re.fullmatch(r"(/[a-zA-Z0-9_.+-]+)+", path) and not set(path.split("/")) & {".", ".."},
                f"{name} 应为本机可执行文件的绝对路径，留空时请移除该配置行")
    require(set(values) <= set(required) | set(defaults) | optional, "配置包含不适用于当前角色的字段")
    config = {**defaults, **values}
    for key in required:
        require(config.get(key), f"缺少 {key}，请检查连接信息")
    for key, value in config.items():
        check_value(key, value)
    config["DATABASE_URL"] = database_url(config["DATABASE_URL"])
    db = parsed("DATABASE_URL", config["DATABASE_URL"][5:], {"postgresql"})
    require(db.username is None and re.fullmatch(r"/[a-zA-Z0-9_.-]+", db.path),
            "数据库地址需包含专用库名，账号密码分开填写")
    params = parse_qsl(db.query, keep_blank_values=True)
    require(len({k for k, _ in params}) == len(params)
            and all(k in {"sslmode", "sslrootcert", "connectTimeout", "socketTimeout", "tcpKeepAlive"}
                    and v for k, v in params), "JDBC 地址只支持 TLS、超时和保活参数，账号密码请分开填")
    redis = parsed("REDIS_URL", config["REDIS_URL"], {"redis", "rediss"})
    require(not redis.query and re.fullmatch(r"/?\d*", redis.path)
            and (redis.username is None or redis.password is not None)
            and redis.netloc.count("@") <= 1,
            "Redis 请填写 redis[s]://地址:端口/库号，凭据中的特殊字符需要百分号编码")
    require(config["OBJECT_STORAGE_BACKEND"] in {"s3", "s3-compatible"}, "需要 S3 兼容存储")
    endpoint = parsed("OBJECT_STORAGE_ENDPOINT", config["OBJECT_STORAGE_ENDPOINT"], {"http", "https"})
    require(endpoint.username is None and not endpoint.query and endpoint.path in {"", "/"},
            "对象存储 Endpoint 只填服务地址，不含桶名、路径或凭据")
    config["OBJECT_STORAGE_ENDPOINT"] = config["OBJECT_STORAGE_ENDPOINT"].rstrip("/")
    require(re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._-]{0,126}", config["OBJECT_STORAGE_BUCKET"])
            and ".." not in config["OBJECT_STORAGE_BUCKET"], "对象存储桶名格式有误")
    require(re.fullmatch(r"[a-zA-Z0-9._-]{1,64}", config["OBJECT_STORAGE_REGION"]), "对象存储区域有误")
    require(config["OBJECT_STORAGE_PATH_STYLE"] in {"true", "false"}, "寻址方式应为 true 或 false")
    if control:
        admin_bind(config["ADMIN_BIND"])
        require(re.fullmatch(r"[a-zA-Z0-9._-]{1,64}", config["ADMIN_EMPLOYEE_NO"]), "管理员工号格式有误")
        password = config["ADMIN_PASSWORD"]
        require(len(password) >= 12 and len(password.encode()) <= 72 and password != "ChangeMe2099!",
                "请将管理员密码设为至少 12 个字符、最多 72 个 UTF-8 字节的非演示密码")
    seen = set(PORTS.values())
    for name in ("USER_PORT", "ADMIN_PORT"):
        port = config[name]
        require(re.fullmatch("[1-9][0-9]{0,4}", port) and int(port) <= 65535
                and int(port) not in seen, f"{name} 无效或与其他端口重复")
        seen.add(int(port))
    try:
        ipaddress.IPv4Address(config["USER_BIND"])
    except ValueError:
        raise Problem("USER_BIND 需要主机的 IPv4 地址") from None
    for key in ("USER_PUBLIC_URL", "ADMIN_PUBLIC_URL"):
        if not config.get(key):
            continue
        public = parsed(key, config[key], {"https"})
        require(public.username is None and public.path in {"", "/"} and not public.query,
                f"{key} 只填 HTTPS 入口，不能包含路径或参数")
        require(re.fullmatch(r"(?:[a-zA-Z0-9.-]+|\[[0-9a-fA-F:]+\])(?::[0-9]+)?", public.netloc)
                and "?" not in config[key] and "#" not in config[key],
                f"{key} 只填 HTTPS 入口，例如 https://site.example.com")
        config[key] = config[key].rstrip("/")
    return config


def prompt():
    require(sys.stdin.isatty() and sys.stderr.isatty(), "请在终端运行，或提供 --config /root/dreamspace.env")
    def ask(label, default="", hidden=False):
        hint = f" [{default}]" if default else ""
        while True:
            text = (getpass.getpass if hidden else input)(f"  {label}{hint} > ") or default
            if text:
                return text
            print("  这一项需要填写。")
    print("配置将保存到 /etc/dreamspace/settings.env。密码、Redis 连接串和访问密钥不回显。")
    data = {}
    print("\n1/3  PostgreSQL（已建好的专用空库）")
    data["DATABASE_URL"] = ask("地址，例如 db.example.com:5432/dreamspace，也可填完整 JDBC 地址")
    data["DATABASE_USERNAME"] = ask("数据库用户")
    data["DATABASE_PASSWORD"] = ask("数据库密码", hidden=True)
    print("\n2/3  Redis")
    value = ask("地址，例如 cache.example.com:6379，或粘贴完整 redis:// 或 rediss:// 连接串", hidden=True)
    if "://" not in value:
        password = getpass.getpass("  Redis 密码（无密码直接回车）> ")
        value = "redis://" + (":" + quote(password, safe="") + "@" if password else "") + value
    data["REDIS_URL"] = value
    print("\n3/3  S3 兼容对象存储（已建好的私有桶）")
    data["OBJECT_STORAGE_ENDPOINT"] = ask("Endpoint，例如 https://s3.example.com")
    data["OBJECT_STORAGE_BUCKET"] = ask("桶名")
    data["OBJECT_STORAGE_ACCESS_KEY"] = ask("Access Key", hidden=True)
    data["OBJECT_STORAGE_SECRET_KEY"] = ask("Secret Key", hidden=True)
    data["OBJECT_STORAGE_REGION"] = ask("区域 Region", "us-east-1")
    data["OBJECT_STORAGE_PATH_STYLE"] = ask("路径式寻址填 true，虚拟主机式填 false", "true").lower()
    print("\n设置管理台工号 admin 的初始密码（至少 12 个字符）")
    while True:
        password = ask("新密码", hidden=True)
        if len(password) < 12 or len(password.encode()) > 72 or password == "ChangeMe2099!":
            print("  请设置至少 12 个字符、最多 72 个 UTF-8 字节的非演示密码。")
        elif password != getpass.getpass("  再输一次 > "):
            print("  两次输入不同，请重试。")
        else:
            data["ADMIN_PASSWORD"] = password
            return data


def identity(role, shared=None):
    if shared is None:
        require(role in ("all", "admin"), "请从管理机导出加入文件")
        shared = {"DS_CLUSTER_ID": str(uuid.uuid4()),
                  "ADMIN_CREDENTIAL_ENCRYPTION_KEY": base64.b64encode(secrets.token_bytes(32)).decode()}
    else:
        require(role not in ("all", "admin") and set(shared) == set(SHARED), "加入文件缺少共享标识或密钥")
    keys = {**shared, "DS_ROLE": role, "DS_NODE_ID": str(uuid.uuid4())}
    if role in ("all", "admin"):
        keys["ADMIN_SIGNING_KEY"] = secrets.token_urlsafe(48)
    return check_identity(keys)


def check_identity(keys):
    role = keys.get("DS_ROLE")
    require(role in ROLES, "节点角色不合法")
    expected = set(LOCAL + SHARED)
    if "admin-api" in ROLES[role]:
        expected.add("ADMIN_SIGNING_KEY")
        require(len(keys.get("ADMIN_SIGNING_KEY", "")) >= 32, "管理签名配置缺失")
    require(set(keys) == expected, "内部配置不完整，请从本机备份恢复")
    try:
        for key in ("DS_CLUSTER_ID", "DS_NODE_ID"):
            require(str(uuid.UUID(keys[key])) == keys[key], "环境或节点标识格式错误")
        require(len(base64.b64decode(keys["ADMIN_CREDENTIAL_ENCRYPTION_KEY"], validate=True)) == 32,
                "共享密钥长度错误")
    except ValueError:
        raise Problem("内部配置解析失败，请恢复正确的备份") from None
    return keys


def join_data(config, keys):
    require(keys["DS_ROLE"] in ("all", "admin"), "仅允许从管理机导出加入文件")
    return {**{k: config[k] for k in DEPENDENCIES + ("USER_PUBLIC_URL",)}, **{k: keys[k] for k in SHARED}}


def common_env(config, keys):
    return {**{k: config[k] for k in DEPENDENCIES}, **QUEUE,
            **{k: keys[k] for k in SHARED + LOCAL}}


def service_env(service, config, keys):
    require(service in ROLES[keys["DS_ROLE"]], "服务不属于当前节点角色")
    values = {**common_env(config, keys), "SPRING_PROFILES_ACTIVE": "prod",
              "SPRING_MAIN_SOURCES": "com.dreamspace.host.HostRuntime",
              "SERVER_ADDRESS": "127.0.0.1", "PORT": str(PORTS[service]),
              "SERVER_FORWARD_HEADERS_STRATEGY": "framework",
              "MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE": "health,info",
              "MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS": "never",
              "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE": "10",
              "SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE": "1",
              "SPRING_DATA_REDIS_TIMEOUT": "8s", "SPRING_DATA_REDIS_CONNECT_TIMEOUT": "8s",
              "SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE": "45s",
              "TZ": "Asia/Shanghai"}
    if service == "generation-worker":
        # Defaults are resolved by the JVM on the target worker, under its systemd restrictions.
        values.update({k: config[k] for k in VIDEO_TOOLS if k in config})
    if service in ("admin-api", "user-api"):
        # One trusted callback origin for both the login UI and the OAuth server.
        values["USER_PUBLIC_URL"] = config["USER_PUBLIC_URL"]
    if service == "admin-api":
        values.update({k: config[k] for k in ADMIN})
        values.update(ADMIN_SIGNING_KEY=keys["ADMIN_SIGNING_KEY"],
                      BACKUP_DIR="/var/lib/dreamspace-admin-api/backups")
    else:
        # The shared production guard also validates these properties for non-admin
        # apps. Give each an unrelated random value, never the manager's credentials.
        values["SPRING_APPLICATION_JSON"] = json.dumps({"dream-space": {"admin": {
            "password": secrets.token_urlsafe(40), "signing-key": secrets.token_urlsafe(48),
            "credential-encryption-key": keys["ADMIN_CREDENTIAL_ENCRYPTION_KEY"]}}}, separators=(",", ":"))
    if service == "user-api":
        values.update(USER_DEMO_ID=str(uuid.uuid4()), USER_DEMO_USERNAME=secrets.token_hex(24),
                      USER_DEMO_PASSWORD=secrets.token_urlsafe(40))
        if config["USER_PUBLIC_URL"]:
            values["USER_PAYMENT_SUCCESS_URL"] = config["USER_PUBLIC_URL"] + "/#recharge/success"
            values["USER_PAYMENT_CANCEL_URL"] = config["USER_PUBLIC_URL"] + "/#recharge/cancel"
    return values
