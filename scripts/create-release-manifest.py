#!/usr/bin/env python3
"""Create a non-secret release artifact manifest without changing business data."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

SERVICES = ("user-api", "admin-api", "generation-worker")
WEB_APPS = ("user-web", "admin-web")


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def collect(root: Path) -> list[dict[str, object]]:
    paths: list[Path] = []
    for service in SERVICES:
        paths.append(Path("services") / service / "target" / f"{service}-0.1.0-SNAPSHOT.jar")
    for app in WEB_APPS:
        dist = root / "apps" / app / "dist"
        if not dist.is_dir():
            raise SystemExit(f"构建产物目录缺失：{dist}")
        paths.extend(p.relative_to(root) for p in sorted(dist.rglob("*")) if p.is_file())
    artifacts: list[dict[str, object]] = []
    for relative in paths:
        path = root / relative
        if not path.is_file() or not os.access(path, os.R_OK) or path.stat().st_size == 0:
            raise SystemExit(f"发布产物缺失、不可读或为空：{relative}")
        artifacts.append({
            "path": relative.as_posix(),
            "sizeBytes": path.stat().st_size,
            "sha256": sha256(path),
        })
    return artifacts


def main() -> int:
    parser = argparse.ArgumentParser(description="为当前构建产物生成非敏感发布清单")
    parser.add_argument("--root", default=".", help="项目根目录")
    parser.add_argument("--output", default=".runtime/release-manifest.json", help="清单输出路径")
    args = parser.parse_args()
    root = Path(args.root).expanduser().resolve()
    output = (root / args.output).resolve() if not Path(args.output).is_absolute() else Path(args.output).resolve()
    if not root.is_dir():
        raise SystemExit(f"项目根目录不可读：{root}")
    artifacts = collect(root)
    manifest = {
        "schema": 1,
        "releaseId": datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ"),
        "createdAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "artifacts": artifacts,
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    fd, temporary = tempfile.mkstemp(prefix=f".{output.name}.", dir=output.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            json.dump(manifest, stream, ensure_ascii=False, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(temporary, 0o600)
        os.replace(temporary, output)
    finally:
        try:
            os.unlink(temporary)
        except FileNotFoundError:
            pass
    print(f"已生成发布清单：{output}")
    print(f"releaseId={manifest['releaseId']} artifacts={len(artifacts)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
