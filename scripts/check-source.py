#!/usr/bin/env python3
"""Check the *Git index*, including modes and bytes, before sharing a source tree."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import posixpath
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
ROOT_FILES = {
    "README.md", "LICENSE", "LICENSE.md", "SECURITY.md", "CONTRIBUTING.md",
    "CODE_OF_CONDUCT.md", "CHANGELOG.md", ".gitignore", ".gitattributes",
    "package.json", "pnpm-workspace.yaml", "pnpm-lock.yaml", "pom.xml",
    ".env.example", "install.sh",
}
ALLOW = [re.compile(expression) for expression in (
    r"\.github/workflows/[A-Za-z0-9_-]+\.ya?ml",
    r"apps/(admin|user)-web/(README\.md|index\.html|package\.json|tsconfig\.json|vite\.config\.ts|public/favicon\.svg)",
    r"apps/(admin|user)-web/(src|tests?)/[\w./-]+\.(js|ts|css|vue|mjs|json)",
    r"apps/user-web/public/assets/inspiration/(manifest\.json|(?:illustration|design|anime|portrait|photography)-[0-9]{2}\.webp)",
    r"services/(admin-api|user-api|generation-worker|shared-kernel)/(pom\.xml|README\.md)",
    r"services/(admin-api|user-api|generation-worker|shared-kernel)/src/(main|test)/java/[\w/-]+\.java",
    r"services/[\w-]+/src/(main/resources/(application\.yml|logback-spring\.xml)|test/resources/mockito-extensions/org\.mockito\.plugins\.MockMaker)",
    r"packages/(README\.md|api-contract/(src/[\w./-]+\.(ts|mjs)|openapi\.yaml|package\.json|tsconfig\.json)|ui/[\w.-]+\.(js|mjs|html|ts))",
    r"config/(application-dev\.yml|redis\.conf)",
    r"database/(README\.md|(migrations|legacy-migrations|tests)/[\w.-]+\.(sql|md))",
    r"docs/((architecture|guide|data|operations)/[\w.-]+|operations-postgres-backup)\.md",
    r"scripts/(README\.md|(tests/)?[\w-]+\.(py|sh))",
    r"deploy/[\w./-]+\.(md|py|sh|service|conf|template|sql|java|in|timer)",
)]
FORBIDDEN_DIRS = {"node_modules", "dist", "target", "backups", "coverage", "__pycache__", "logs", "objects"}
SECRET_PATTERNS = {
    "private key": re.compile(r"-----BEGIN (?:[\w ]+ )?PRIVATE KEY-----"),
    "token": re.compile(r"(?<![\w-])(?:gh[pousr]_[A-Za-z0-9]{26,}|github_pat_[A-Za-z0-9_]{35,}|sk-[A-Za-z0-9_-]{24,}|(?:AKIA|ASIA)[A-Z0-9]{16}|(?:sk|rk)_live_\w{12,})"),
    "credential URL": re.compile(r"(?i)\b(?:https?|postgres(?:ql)?|rediss?)://[^/@\s]+:[^/@\s]+@"),
    "local home directory": re.compile(r"/(?:Users|home)/[A-Za-z0-9_.-]+/"),
    "environment secret": re.compile(r"(?im)^\s*(?:export\s+)?(?:ADMIN_PASSWORD|ADMIN_SIGNING_KEY|ADMIN_CREDENTIAL_ENCRYPTION_KEY|OBJECT_STORAGE_(?:ACCESS|SECRET)_KEY|DATABASE_PASSWORD|GITHUB_TOKEN)=[^\s$#'\"]{6,}"),
}
GALLERY = "apps/user-web/public/assets/inspiration/"
REQUIRED = {"README.md", "LICENSE", "SECURITY.md", "pom.xml", "pnpm-lock.yaml", ".gitignore", ".env.example",
            ".github/workflows/ci.yml", GALLERY + "manifest.json",
            "docs/guide/user.md", "docs/guide/admin.md", "docs/operations/deployment.md",
            "docs/architecture/system-architecture.md", "docs/architecture/functional-architecture.md",
            "scripts/check-source.py", "apps/admin-web/src/App.vue", "apps/user-web/src/App.vue",
            "database/migrations/V1__identity_entitlements_generation_models.sql"}
MAX_BYTES = 2 * 1024 * 1024


def allowed(name: str) -> bool:
    path = PurePosixPath(name)
    if not name or path.is_absolute() or name != path.as_posix() or ".." in path.parts or path.name == "LiveImageReplayTest.java":
        return False
    if name in ROOT_FILES:
        return True
    if any(part.startswith(".") and part != ".github" or part in FORBIDDEN_DIRS
           or part.startswith("dist.") for part in path.parts):
        return False
    return any(pattern.fullmatch(name) for pattern in ALLOW)


def findings(name: str, mode: str, data: bytes) -> list[str]:
    issues = []
    if not allowed(name):
        issues.append("不在源码清单内")
    if mode not in {"100644", "100755"}:
        issues.append("不允许符号链接、子模块或冲突项")
    if name.endswith(".sh") and mode != "100755":
        issues.append("脚本缺少可执行位")
    if name.endswith(".webp") and allowed(name):
        if (data[:4] != b"RIFF" or data[8:12] != b"WEBP" or len(data) > MAX_BYTES
                or int.from_bytes(data[4:8], "little") + 8 != len(data)):
            issues.append("异常 WebP 文件")
        return issues
    if len(data) > MAX_BYTES or b"\0" in data:
        return issues + ["体积超限或为二进制文件"]
    try:
        content = data.decode("utf-8")
    except UnicodeError:
        return issues + ["非 UTF-8 文件"]
    for title, pattern in SECRET_PATTERNS.items():
        match = pattern.search(content)
        if match:
            issues.append(f"{title} (line {content.count(chr(10), 0, match.start()) + 1})")
    if name == ".env.example":
        for line in content.splitlines():
            key, _, value = line.partition("=")
            if key.endswith(("_KEY", "_PASSWORD", "_SECRET", "_TOKEN")) and value.strip():
                issues.append("配置示例含非空敏感值")
    return issues


def git(*args: str, **kwargs) -> bytes:
    return subprocess.check_output(["git", *args], cwd=ROOT, **kwargs)


def check_gallery(manifest: bytes, actual: dict[str, str]) -> list[str]:
    try:
        rows = json.loads(manifest)["items"]
        expected = {GALLERY + row["file"]: row["sha256"] for row in rows}
        if not expected or len(expected) != len(rows) or expected != actual:
            return ["图库文件与清单数量、文件名或 SHA-256 不匹配"]
    except (ValueError, KeyError, TypeError):
        return ["图库清单格式错误"]
    return []


def local_links(name: str, data: bytes):
    for raw in re.findall(r"\]\(([^\s)]+)\)", data.decode("utf-8", errors="replace")):
        target = raw.split("#", 1)[0]
        if target and not re.match(r"^[a-zA-Z]+:", target):
            yield posixpath.normpath(posixpath.join(posixpath.dirname(name), target))


def index_entries():
    records = []
    for record in git("ls-files", "--stage", "-z").split(b"\0"):
        if not record:
            continue
        meta, raw = record.split(b"\t", 1)
        mode, oid, stage = meta.decode("ascii").split()
        name = raw.decode("utf-8")
        if stage != "0" or mode not in ("100644", "100755"):
            raise SystemExit(f"拒绝非常规暂存项 {name!r}")
        records.append((name, mode, oid))
    # Read exact staged blobs, even when the working copy has been edited again.
    oids = "".join(oid + "\n" for _, _, oid in records).encode("ascii")
    sizes = git("cat-file", "--batch-check=%(objectsize)", input=oids).splitlines()
    if len(sizes) != len(records) or any(int(size) > MAX_BYTES for size in sizes):
        raise SystemExit("暂存对象缺失或超过单文件体积上限")
    if sum(map(int, sizes)) > 64 * 1024 * 1024:
        raise SystemExit("源码清单总体积超限")
    blobs = git("cat-file", "--batch", input=oids)
    pos = 0
    for name, mode, oid in records:
        end = blobs.index(b"\n", pos)
        key, kind, size = blobs[pos:end].decode("ascii").split()
        pos = end + 1
        if kind != "blob" or key != oid or int(size) > MAX_BYTES:
            raise SystemExit("无法核验暂存对象")
        yield name, mode, blobs[pos:pos+int(size)]
        pos += int(size) + 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidates", action="store_true",
                        help="print NUL-separated eligible paths, without staging")
    args = parser.parse_args()
    if args.candidates:
        for raw in git("ls-files", "--cached", "--others", "--exclude-standard", "-z").split(b"\0"):
            if raw and allowed(raw.decode("utf-8")):
                sys.stdout.buffer.write(raw + b"\0")
        return 0
    seen = set()
    gallery = {}
    manifest = b""
    links = []
    failures = 0
    for name, mode, data in index_entries():
        seen.add(name)
        if name == GALLERY + "manifest.json":
            manifest = data
        elif name.startswith(GALLERY) and name.endswith(".webp"):
            gallery[name] = hashlib.sha256(data).hexdigest()
        if name.endswith(".md"):
            links.extend((name, target) for target in local_links(name, data))
        for issue in findings(name, mode, data):
            failures += 1
            print(f"{name!r} {issue}", file=sys.stderr)
    for name in sorted(REQUIRED - seen):
        failures += 1
        print(f"缺少 {name}", file=sys.stderr)
    for issue in check_gallery(manifest, gallery):
        failures += 1
        print(issue, file=sys.stderr)
    dirs = {str(d) for name in seen for d in PurePosixPath(name).parents}
    for name, target in links:
        if target not in seen and target not in dirs:
            failures += 1
            print(f"{name!r} 引用了未发布的本地文档或路径 {target!r}", file=sys.stderr)
    print(f"源码清单检查 {len(seen)} 文件，{failures} 项异常。仅覆盖已定义的路径与内容规则。")
    return int(failures != 0)


if __name__ == "__main__":
    sys.exit(main())
