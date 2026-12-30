"""Fast-forward an installed host to a verified release of the official main branch."""
from __future__ import annotations

import hashlib
import io
import json
import os
import re
import subprocess
import sys
import tarfile

from build import BASE_ENV, ROOT, source
from settings import Problem, ROLES, require

OFFICIAL = "https://github.com/youkinchao-arch/dreamSpace.git"
LOCK_FD = "DS_UPDATE_LOCK_FD"


def workspace(pinned):
    git = ROOT / ".git"
    require(git.is_dir() and not git.is_symlink(), "请使用原 Git 克隆目录")
    for marker in ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "BISECT_START", "rebase-apply",
                   "rebase-merge", "sequencer", "index.lock", "info/grafts"):
        require(not (git / marker).exists(), f"发现 .git/{marker}，请先核对仓库状态")
    branch = source("branch", "--show-current").decode().strip()
    require(branch == "main" or (not branch and pinned),
            "一键升级仅支持 main，分离 HEAD 的节点请用 --commit 指定版本")
    require(not source("status", "--porcelain", "--untracked-files=normal", "--ignore-submodules=none"),
            "仓库有本地修改或未跟踪文件。请先保存并核对，不会自动覆盖或暂存。")
    require(all(not entry or entry.startswith(b"H ") for entry in source("ls-files", "-v", "-z").split(b"\0")),
            "请使用完整克隆，不支持稀疏检出或隐藏修改的索引标志")
    return branch, source("rev-parse", "--verify", "HEAD").decode().strip()


def fetch_main():
    # Check the effective URL. An insteadOf rule must not redirect a privileged update.
    allowed = (OFFICIAL, OFFICIAL.removesuffix(".git"))
    configured = source("config", "--get-all", "remote.origin.url").decode().splitlines()
    urls = source("remote", "get-url", "--all", "origin").decode().splitlines()
    require(len(urls) == 1 and urls == configured and urls[0] in allowed,
            "origin 必须为官方 HTTPS 仓库。自管源码请核验后使用 upgrade。")
    shallow = source("rev-parse", "--is-shallow-repository").strip() == b"true"
    print("正在获取官方 main 并核对版本历史…", flush=True)
    try:
        source("-c", "http.sslVerify=true", "-c", "http.followRedirects=false", "-c", "fetch.fsckObjects=true",
               "fetch", "--no-tags", "--no-recurse-submodules", "--refmap=", *(["--unshallow"] if shallow else []),
               urls[0], "refs/heads/main:refs/remotes/origin/main", timeout=600)
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        raise Problem("无法获取官方 main，请检查网络、证书和仓库。未切换服务。") from None


def migrations(release):
    return json.loads((release / ".runtime/migration-manifest.json").read_text())["migrations"]


def planned_migrations(target, previous):
    # Inspect committed bytes before changing HEAD or building. Never extract this archive as root.
    data = source("archive", "--format=tar", target, "--", "database/migrations")
    versions = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:") as archive:
        for item in archive:
            if not item.name.endswith(".sql"):
                continue
            match = re.fullmatch(r"database/migrations/V([1-9][0-9]*)__[-a-zA-Z0-9_]+\.sql", item.name)
            require(match and item.isfile() and item.size > 0, "目标迁移文件不合法")
            version = int(match[1])
            require(version not in versions, f"目标提交包含重复迁移 V{version}")
            versions[version] = {"path": item.name, "sizeBytes": item.size,
                                 "sha256": hashlib.sha256(archive.extractfile(item).read()).hexdigest()}
    planned = [versions[k] for k in sorted(versions)]
    require(previous and planned[:len(previous)] == previous, "目标迁移与运行版本的历史清单不一致，停止升级")
    return planned


def confirm_migrations(target):
    message = "请先完成停写、备份、隔离恢复验证和兼容性评审"
    if sys.stdin.isatty() and sys.stderr.isatty():
        answer = input(f"{message}。已完成请输入 {target[:12]} 确认，直接回车取消 > ")
        if answer.strip() == target[:12]:
            return True
    raise Problem(f"未确认新增迁移。{message}，再执行 sudo ./install.sh update --commit {target} --backup-confirmed")


def handoff(lock, target, confirmed):
    # Load the target's installer, settings and health checks. Keep the same open file
    # description across exec, so no other maintenance can start during the handoff.
    args = ["/bin/bash", str(ROOT / "install.sh"), "update", "--commit", target]
    if confirmed:
        args.append("--backup-confirmed")
    sys.stdout.flush()
    os.set_inheritable(lock.fileno(), True)
    try:
        os.execve(args[0], args, {**BASE_ENV, LOCK_FD: str(lock.fileno())})
    finally:
        os.set_inheritable(lock.fileno(), False)


def synchronize(args, lock, resumed, role, release, running):
    control = "admin-api" in ROLES[role]
    require(control or not args.backup_confirmed, "仅原管理机可以确认新增迁移")
    branch, head = workspace(args.commit)
    if resumed:
        require(head == args.commit, "切换期间源码发生变化，请核对目标版本")
    else:
        fetch_main()
    # Merged feature commits may be reachable from main without ever being deployed as main.
    history = source("rev-list", "--first-parent", "refs/remotes/origin/main").decode().splitlines()
    target = args.commit or history[0]
    require(target in history, "目标提交不在官方 main 的发布历史中")
    ancestors = history[history.index(target):]
    require(head in ancestors and running in ancestors, "目标早于源码或运行版本，或历史分叉。回退请使用 rollback。")
    before = migrations(release)
    planned = planned_migrations(target, before)
    require(target != running or planned == before, "同一提交的迁移清单不一致，请核对实际运行版本")
    if not resumed:
        print(f"节点 {role}\n运行 {running}\n源码 {head}\n目标 {target}\n迁移清单 {len(before)} → {len(planned)} 项",
              flush=True)
    if len(planned) != len(before):
        if control and not args.backup_confirmed:
            args.backup_confirmed = confirm_migrations(target)
        if not control and not resumed:
            print("服务节点只核验目标账本。请确保原管理机已升级完成。", flush=True)
    require(workspace(args.commit) == (branch, head), "获取期间仓库发生变化，未更新源码")
    if head != target:
        if branch:
            source("-c", "merge.autoStash=false", "merge", "--ff-only", "--no-overwrite-ignore", target)
        else:
            source("checkout", "--detach", "--no-overwrite-ignore", target)
        require(workspace(target) == (branch, target), "未能检出核准提交，请核对仓库和服务状态")
        handoff(lock, target, args.backup_confirmed)
    return target, planned
