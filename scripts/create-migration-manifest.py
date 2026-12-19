#!/usr/bin/env python3
"""Create a non-secret manifest for versioned SQL migrations."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import tempfile
from datetime import datetime, timezone
from pathlib import Path

MIGRATION_NAME = re.compile(r"^V([0-9]+)__.+\.sql$")


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def collect(root: Path) -> list[dict[str, object]]:
    directory = root / "database" / "migrations"
    if not directory.is_dir() or not os.access(directory, os.R_OK):
        raise SystemExit(f"迁移目录缺失或不可读：{directory}")
    paths = sorted(
        (path for path in directory.iterdir()
         if path.is_file() and MIGRATION_NAME.fullmatch(path.name)),
        key=lambda path: (int(path.name[1:path.name.index("__")]), path.name),
    )
    if not paths:
        raise SystemExit(f"迁移目录没有版本化 SQL 文件：{directory}")
    entries: list[dict[str, object]] = []
    versions: dict[int, str] = {}
    for path in directory.glob('*.sql'):
        match = MIGRATION_NAME.fullmatch(path.name)
        if not match or int(match.group(1)) < 1:
            raise SystemExit(f"迁移名称或版本无效：{path.name}")
        version = int(match.group(1))
        if version in versions:
            raise SystemExit(f"重复迁移版本 V{version}：{versions[version]} / {path.name}")
        versions[version] = path.name
    for path in paths:
        if not os.access(path, os.R_OK) or path.stat().st_size == 0:
            raise SystemExit(f"迁移文件缺失、不可读或为空：{path}")
        entries.append({
            "path": path.relative_to(root).as_posix(),
            "sizeBytes": path.stat().st_size,
            "sha256": sha256(path),
        })
    return entries


def main() -> int:
    parser = argparse.ArgumentParser(description="为版本化 SQL 迁移生成非敏感校验清单")
    parser.add_argument("--root", default=".", help="项目根目录")
    parser.add_argument("--output", default=".runtime/migration-manifest.json", help="清单输出路径")
    args = parser.parse_args()
    root = Path(args.root).expanduser().resolve()
    output_arg = Path(args.output)
    output = (root / output_arg).resolve() if not output_arg.is_absolute() else output_arg.resolve()
    if not root.is_dir():
        raise SystemExit(f"项目根目录不可读：{root}")
    entries = collect(root)
    manifest = {
        "schema": 1,
        "createdAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "migrations": entries,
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
    print(f"已生成迁移清单：{output}")
    print(f"migrations={len(entries)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
