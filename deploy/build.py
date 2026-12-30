"""Reproducible tool selection, unprivileged source builds and read-only host releases."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import pwd
import shutil
import stat
import subprocess
import tempfile
import time
import uuid

from maven import CENTRAL, MIRROR
from settings import ROLES, atomic, require

ROOT = Path(__file__).resolve().parents[1]
HOME = Path("/opt/dreamspace")
CACHE = Path("/var/cache/dreamspace")
TOOLS = HOME / "tools"
RELEASES = HOME / "releases"
PATH = "/usr/sbin:/usr/bin:/sbin:/bin"
BASE_ENV = {"PATH": PATH, "LANG": "C.UTF-8", "TZ": "Asia/Shanghai"}
BUILDER = "dreamspace-build"
CHECKER = "dreamspace-check"
JAR = "0.1.0-SNAPSHOT.jar"
BOOT = "org.springframework.boot.loader.launch.PropertiesLauncher"
# Immutable official distribution archives. Pin the digest before extracting anything.
DOWNLOADS = {
    "jdk": ("corretto-21.0.13.1.2",
            "https://corretto.aws/downloads/resources/21.0.13.1.2/amazon-corretto-21.0.13.1.2-linux-x64.tar.gz",
            "2aaa2a9a43143b20ff0b28c8d0da27407b97dc40b160d9a2f60a26965815e948"),
    "maven": ("maven-3.9.11",
              "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.tar.gz",
              "bcfe4fe305c962ace56ac7b5fc7a08b87d5abd8b7e89027ab251069faebee516b0ded8961445d6d91ec1985dfe30f8153268843c89aa392733d1a3ec956c9978"),
    "node": ("node-24.24.0", "https://nodejs.org/dist/v24.24.0/node-v24.24.0-linux-x64.tar.gz",
             "dde10a3a9dc4b3a942ecd0aef322dd9ed3ad869eebe7988cfba8101efd6ea937"),
    "pnpm": ("pnpm-10.15.0", "https://registry.npmjs.org/pnpm/-/pnpm-10.15.0.tgz",
             "486ebc259d3e999a4e8691ce03b5cac4a71cbeca39372a9b762cb500cfdf0873e2cb16abe3d951b1ee2cf012503f027b98b6584e4df22524e0c7450d9ec7aa7b"),
    "caddy": ("caddy-2.11.9", "https://github.com/caddyserver/caddy/releases/download/v2.11.9/caddy_2.11.9_linux_amd64.tar.gz",
              "0e85544340290a16ce4bfb76fe7d65e9de1bf3a6e67f5ccfff30b30d27ea4c73e078077b7bf3e58ae60b6b12e44327705287059c775bca5782e8ee85ea7edd75"),
}


def tool(name):
    return TOOLS / DOWNLOADS[name][0]


def sha(path, length=64):
    digest = hashlib.sha256() if length == 64 else hashlib.sha512()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def directory(path, mode=0o755):
    path.mkdir(mode=mode, exist_ok=True)
    st = path.lstat()
    require(stat.S_ISDIR(st.st_mode) and st.st_uid == 0 and not st.st_mode & 0o022,
            f"请检查目录所有者和权限 {path}")
    path.chmod(mode)


def account(name):
    try:
        entry = pwd.getpwnam(name)
    except KeyError:
        subprocess.run(["useradd", "--system", "--user-group", "--no-create-home",
                        "--home-dir", "/nonexistent", "--shell", "/usr/sbin/nologin", name], check=True)
        entry = pwd.getpwnam(name)
    require(entry.pw_uid > 0 and entry.pw_gid > 0 and entry.pw_dir == "/nonexistent"
            and entry.pw_shell.endswith("/nologin"), f"主机已有同名账户 {name}，请核对")
    return entry


def as_user(user):
    return {"user": user.pw_uid, "group": user.pw_gid, "extra_groups": [], "umask": 0o077}


def provision(name):
    label, url, expected = DOWNLOADS[name]
    path = tool(name)
    marker = path / ".archive-digest"
    if marker.is_file() and marker.read_text().strip() == expected:
        return
    require(not path.exists(), f"{path} 缺少可信摘要，停止覆盖")
    print(f"  下载并校验 {label}", flush=True)
    with tempfile.TemporaryDirectory(dir=TOOLS) as tmp:
        archive = Path(tmp) / "download.tgz"
        urls = [url]
        if url.startswith(CENTRAL):
            urls.append(url.replace(CENTRAL, MIRROR, 1))
        for candidate in urls:
            try:
                subprocess.run(["curl", "-q", "-fsSL", "--proto", "=https", "--proto-redir", "=https",
                                "--retry", "3", "--retry-all-errors", "--retry-delay", "4",
                                "--max-time", "3600", "--connect-timeout", "20", "-o", archive, candidate],
                               env=BASE_ENV, check=True)
                break
            except subprocess.CalledProcessError:
                if candidate == urls[-1]:
                    raise
                print("  Maven Central 暂不可达，改用 Google 公共镜像校验同一工具包。", flush=True)
        require(sha(archive, len(expected)) == expected, f"{label} 文件摘要不匹配，未解包")
        extracted = Path(tmp) / "files"
        extracted.mkdir()
        args = ["tar", "--extract", "--gzip", "--no-same-owner", "--file", archive, "--directory", extracted]
        if name == "caddy":
            args.append("caddy")
        else:
            args.append("--strip-components=1")
        subprocess.run(args, check=True, umask=0o022)
        if name == "pnpm":
            (extracted / "bin/pnpm.cjs").chmod(0o755)
            (extracted / "bin/pnpm").symlink_to("pnpm.cjs")
        if name == "caddy":
            (extracted / "caddy").chmod(0o755)
        extracted.chmod(0o755)
        (extracted / ".archive-digest").write_text(expected + "\n")
        extracted.rename(path)
        if shutil.which("restorecon"):
            subprocess.run(["restorecon", "-R", path], check=True)


def source(*args, output=subprocess.PIPE, timeout=None):
    # Do not execute Git, repository-local hooks or filters under sudo for a user-owned clone.
    owner = pwd.getpwuid(ROOT.stat().st_uid)
    extra = as_user(owner) if owner.pw_uid != os.geteuid() else {}
    result = subprocess.run(["git", "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false",
                             "-C", ROOT, *args], env={**BASE_ENV, "GIT_CONFIG_NOSYSTEM": "1",
                                                    "GIT_CONFIG_GLOBAL": "/dev/null",
                                                    "GIT_OPTIONAL_LOCKS": "0", "GIT_TERMINAL_PROMPT": "0",
                                                    "GIT_NO_REPLACE_OBJECTS": "1"},
                            check=True, stdout=output, timeout=timeout, **extra)
    return result.stdout


def revision():
    require(not source("status", "--porcelain", "--untracked-files=no").strip(),
            "源码有未提交改动。请使用干净的 main 克隆，配置放在仓库外。")
    return source("rev-parse", "--verify", "HEAD").decode().strip()


def jar_path(name):
    return Path("services") / name / "target" / f"{name}-{JAR}"


def compile_tree(work, build_user, role, log):
    paths = [str(tool(n) / "bin") for n in ("jdk", "maven", "node", "pnpm")]
    environment = {**BASE_ENV, "HOME": str(CACHE / "build"), "CI": "true",
                   "JAVA_HOME": str(tool("jdk")), "PATH": ":".join(paths + [PATH]),
                   "MAVEN_OPTS": "-Xmx1024m -XX:ActiveProcessorCount=2 -Duser.home=" + str(CACHE / "build"),
                   "NODE_OPTIONS": "--max-old-space-size=1536", "PYTHONDONTWRITEBYTECODE": "1"}
    def run(*args, stdin=subprocess.DEVNULL):
        subprocess.run(args, cwd=work, env=environment, check=True, stdin=stdin,
                       stdout=log, stderr=subprocess.STDOUT, **as_user(build_user))

    control = "admin-api" in ROLES[role]
    applications = list(ROLES["all"] if control else ROLES[role])
    print("  正在构建 Java 服务…", flush=True)
    run("python3", "deploy/maven.py", "-DskipTests", "-pl", ",".join("services/" + app for app in applications),
        "-am", "package")
    if role != "worker":
        print("  正在安装锁定依赖并构建站点…", flush=True)
        run("pnpm", "install", "--frozen-lockfile", "--ignore-scripts")
        if control:
            run("pnpm", "build:web")
        else:
            run("pnpm", "--filter", "@dream-space/user-web", "build")
    print("  正在构建主机组件并生成校验清单…", flush=True)
    run("jar", "xf", jar_path(applications[0]), "BOOT-INF/lib")
    sources = sorted((work / "deploy/runtime").glob("*.java"))
    if control:
        sources.append(work / "deploy/runtime/admin/InstallAdmin.java")
    run("javac", "-proc:none", "-encoding", "UTF-8", "-cp", "BOOT-INF/lib/*", "-d", "host-classes",
        *sources)
    run("jar", "--create", "--file", "host.jar", "-C", "host-classes", ".")
    run("python3", "scripts/create-migration-manifest.py")
    if control:
        run("python3", "scripts/create-release-manifest.py")
    paths = [Path("host.jar"), Path(".runtime/migration-manifest.json")]
    paths.extend(jar_path(app) for app in applications)
    paths.extend(sorted(f.relative_to(work) for f in (work / "database/migrations").glob("*.sql")))
    if control:
        # Archived, non-executable references for the existing read-only admin preflight inventory.
        paths.extend(map(Path, [".runtime/release-manifest.json", "scripts/start.sh", "config/application-dev.yml"]))
    for app in ("user", "admin"):
        if app + "-api" in applications:
            dist = work / "apps" / (app + "-web") / "dist"
            require((dist / "index.html").is_file(), f"{app} 页面构建入口缺失")
            paths.extend(sorted(f.relative_to(work) for f in dist.rglob("*") if f.is_file()))
    return paths


def release_files(path):
    return {p.relative_to(path).as_posix(): sha(p) for p in sorted(path.rglob("*"))
            if p.is_file() and p != path / "inventory.json"}


def verify_release(path):
    require(path.parent == RELEASES and path.is_dir() and not path.is_symlink(), "版本目录不合法")
    meta = json.loads((path / "inventory.json").read_text())
    require(meta["files"] == release_files(path), "主机版本清单与文件不一致，停止切换")
    return meta


def build(commit, role, log):
    for path in (HOME, TOOLS, RELEASES, CACHE):
        directory(path)
    for name in DOWNLOADS:
        if role == "worker" and name in ("node", "pnpm", "caddy"):
            continue
        provision(name)
    user = account(BUILDER)
    home = CACHE / "build"
    home.mkdir(exist_ok=True, mode=0o700)
    require(not home.is_symlink() and home.is_dir(), "构建缓存目录无效")
    os.chown(home, user.pw_uid, user.pw_gid)
    home.chmod(0o700)
    name = commit[:12] + "-" + time.strftime("%Y%m%d%H%M%S", time.gmtime()) + "-" + uuid.uuid4().hex[:8]
    release = RELEASES / name
    with tempfile.TemporaryDirectory(dir=CACHE, prefix="build-") as temp, tempfile.TemporaryFile() as archive:
        work = Path(temp)
        os.chown(work, user.pw_uid, user.pw_gid)
        source("archive", "--format=tar", commit, output=archive)
        archive.seek(0)
        subprocess.run(["tar", "-xf", "-", "--no-same-owner"], stdin=archive, env=BASE_ENV,
                       cwd=work, check=True, **as_user(user))
        paths = compile_tree(work, user, role, log)
        release.mkdir(mode=0o700)
        for relative in paths:
            src = work / relative
            require(src.is_file() and src.resolve() == src and src.stat().st_nlink == 1
                    and src.stat().st_uid == user.pw_uid, f"构建文件异常 {relative}")
            target = release / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
            target.chmod(0o644)
    for subdir in release.rglob("*"):
        if subdir.is_dir():
            subdir.chmod(0o755)
    inventory = {"commit": commit, "role": role, "files": release_files(release),
                 "java": str(tool("jdk") / "bin/java"), "gateway": str(tool("caddy") / "caddy")}
    if "user-api" in ROLES[role]:
        inventory["features"] = ["inspiration-discovery", "user-slider", "public-inspiration-detail", "account-rewards",
                                 "wechat-login", "optional-email"]
    atomic(release / "inventory.json", json.dumps(inventory, indent=2) + "\n", 0o644)
    release.chmod(0o755)
    verify_release(release)
    return release
