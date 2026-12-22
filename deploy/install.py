"""First host setup and explicitly requested maintenance operations."""
from __future__ import annotations

import argparse
import fcntl
import json
import os
from pathlib import Path
import subprocess
import sys
import time

# install.sh invokes python -I. Only the checked-out installer directory is added.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build import ROOT, build, directory, revision, verify_release
from settings import (LOCAL, ROLES, SHARED, Problem, atomic, check_identity, identity, join_data,
                      lines, prompt, read, require, validate)
from system import (EDIT, ETC, IDENTITY, SETTINGS, STATE, SWITCHING, activate, checked, free_ports, health,
                    host_check, own_units, prepare, recover, services, state, systemctl, UNITS)

LOG = Path("/var/log/dreamspace-installer")


def arguments(argv):
    parser = argparse.ArgumentParser(description="造梦空间 Linux 主机管理")
    parser.add_argument("action", nargs="?", default="install",
                        choices=["install", "status", "upgrade", "apply", "rollback", "export"])
    parser.add_argument("--role", choices=list(ROLES))
    parser.add_argument("--config", type=Path)
    parser.add_argument("--join", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--backup-confirmed", action="store_true")
    args = parser.parse_args(argv)
    require(not (args.join and args.config), "--join 不能和 --config 同用")
    require(not (args.role or args.config or args.join) or args.action == "install", "角色和输入文件只在首装时使用")
    require((args.action == "export") == bool(args.output), "导出必须指定 --output /root/dreamspace.join")
    require(not args.backup_confirmed or args.action == "upgrade", "仅升级新增迁移时使用 --backup-confirmed")
    return args


def outside(path):
    require(not path.is_symlink() and not path.resolve().is_relative_to(ROOT),
            "请在源码目录之外使用独立配置文件，不允许符号链接")
    return path


def inputs(args):
    allowed = SHARED + LOCAL + ("ADMIN_SIGNING_KEY",)
    if IDENTITY.exists():
        keys = check_identity(read(IDENTITY, allowed))
        require(not args.role or args.role == keys["DS_ROLE"], "已有主机不能就地更换角色")
        if args.config or args.join:
            print("检测到已有身份，复用 /etc/dreamspace/settings.env，不重新导入。")
        return keys
    require(args.action == "install" and not STATE.exists() and not SWITCHING.exists(),
            "没有节点身份，请先安装。已有主机请从本机备份恢复 /etc/dreamspace。")
    role = args.role or ("server" if args.join else "all")
    if args.join:
        raw = read(outside(args.join), SETTINGS + SHARED)
        shared = {k: raw.pop(k) for k in SHARED if k in raw}
        keys = identity(role, shared)
    else:
        keys = identity(role)
        if args.config:
            raw = read(outside(args.config), SETTINGS)
        elif EDIT.exists():
            raw = read(EDIT, SETTINGS)
        else:
            raw = prompt()
    config = validate(raw, role)
    atomic(EDIT, lines(config))
    atomic(IDENTITY, lines(keys))
    print("主机配置已保存。连接信息位于 /etc/dreamspace/settings.env，内部密钥在 identity.env。")
    return keys


def export_node(target, config, keys):
    outside(target)
    data = lines(join_data(config, keys))
    with target.open("x", encoding="utf-8") as file:
        os.fchmod(file.fileno(), 0o600)
        file.write(data)
    print(f"已导出 {target}，仅含共享依赖、环境标识和解密配置。请加密传输并限制为 root 0600。")


def summary(release, config, keys):
    role = keys["DS_ROLE"]
    commit = json.loads((release / "inventory.json").read_text())["commit"]
    print(f"\n造梦空间已就绪，角色 {role}，提交 {commit[:12]}。")
    if "admin-api" in ROLES[role]:
        print("下方工号来自初始配置。已有工号的密码、状态和角色以数据库为准。")
    if "user-api" in ROLES[role]:
        host = config["USER_BIND"] if config["USER_BIND"] != "0.0.0.0" else "主机地址"
        url = config["USER_PUBLIC_URL"] or "http://" + host + ":" + config["USER_PORT"]
        print(f"用户端  {url}/")
        if not config["USER_PUBLIC_URL"]:
            print("请先通过可信内网或 SSH 验证，向公网开放前配置 HTTPS。")
    if "admin-api" in ROLES[role]:
        print(f"管理端  工号 {config['ADMIN_EMPLOYEE_NO']}，请在自己电脑执行")
        print(f"  ssh -N -L 9080:127.0.0.1:{config['ADMIN_PORT']} 登录用户@主机地址")
        print("再打开  http://127.0.0.1:9080/")
    print("配置文件  /etc/dreamspace/settings.env     检查  sudo ./install.sh status")
    print("请加密备份 /etc/dreamspace、数据库及对象存储。")


def run(args):
    directory(ETC, 0o700)
    directory(LOG, 0o700)
    with (ETC / ".lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Problem("另一安装或维护进程正在运行") from None
        keys = inputs(args)
        role = keys["DS_ROLE"]
        if SWITCHING.exists():
            require(args.action in ("install", "rollback"), "有中断的切换，请先执行 sudo ./install.sh 自动恢复")
            recover(keys)
            if args.action == "rollback":
                return
        current, previous = state()
        if not current:
            require(args.action == "install", "请先执行 sudo ./install.sh 完成首装")
        else:
            old, saved = checked(current, keys)
            if args.action == "export":
                return export_node(args.output, saved, keys)
            if args.action in ("install", "status"):
                if args.action == "install":
                    require(validate(read(EDIT, SETTINGS), role) == saved,
                            "检测到配置修改，执行 sudo ./install.sh apply 以核验并应用")
                    if verify_release(old)["commit"] != revision():
                        print("当前源码与运行版本不同，保留运行版本。升级使用 sudo ./install.sh upgrade。")
                for name in services(role):
                    require(not (UNITS / name).is_symlink() and (UNITS / name).is_file()
                            and (UNITS / name).read_bytes() == (current / name).read_bytes(),
                            f"服务文件发生变化 {name}，请核对")
                host_check(old, saved, keys, "verify")
                if args.action == "install":
                    systemctl("start", *services(role))
                health(old, saved, keys, wait=60 if args.action == "install" else 3)
                if not EDIT.is_file() or EDIT.read_text() != lines(saved):
                    print("注意，settings.env 有未应用的更改。")
                return summary(old, saved, keys)
            if args.action == "rollback":
                require(previous, "没有已验证的上一版本")
                target, cfg = checked(previous, keys)
                host_check(target, cfg, keys, "verify")
                host_check(target, cfg, keys, "probe")
                activate(previous, keys)
                return summary(target, cfg, keys)
        config = validate(read(EDIT, SETTINGS), role)
        own_units(services(role))
        if not current:
            free_ports(config, role)
        if args.action == "apply":
            release = old
        else:
            require(not current or config == saved, "请先核对并应用 settings.env，避免同时修改版本和配置")
            commit = revision()
            print(f"\n使用 Git 提交 {commit[:12]} 构建，角色 {role}。首次需下载工具和项目依赖。", flush=True)
            log = LOG / (time.strftime("build-%Y%m%d-%H%M%S") + ".log")
            print(f"构建日志  {log}", flush=True)
            with log.open("xb") as writer:
                release = build(commit, role, writer)
        version = prepare(release, config, keys)
        print("正在验证 Redis 和存储，检查数据库迁移…", flush=True)
        host_check(release, config, keys, "probe")
        mode = "verify"
        if "admin-api" in ROLES[role]:
            if not current:
                mode = "init"
            elif args.action == "upgrade":
                mode = "bootstrap"

                def migrations(folder):
                    return json.loads((folder / ".runtime/migration-manifest.json").read_text())["migrations"]
                if migrations(old) != migrations(release):
                    require(args.backup_confirmed, "检测到迁移变化。完成备份恢复验证和兼容性评审后，使用 upgrade --backup-confirmed")
                    mode = "upgrade"
        needs_login = host_check(release, config, keys, mode)
        print("正在由 systemd 启动并核对各角色…", flush=True)
        if mode != "verify" and needs_login:
            activate(version, keys, bootstrap_admin=True)
        else:
            activate(version, keys)
        if mode != "verify":
            (ETC / "initial-admin.pending").unlink(missing_ok=True)
        summary(release, config, keys)


if __name__ == "__main__":
    os.umask(0o077)
    try:
        run(arguments(sys.argv[1:]))
    except (EOFError, KeyboardInterrupt):
        sys.exit("\n操作已中断，运行 sudo ./install.sh 可重新检查状态。")
    except Problem as failure:
        sys.exit(f"操作未完成。{failure}")
    except subprocess.CalledProcessError as failure:
        sys.exit(f"操作未完成。{Path(failure.cmd[0]).name} 返回 {failure.returncode}。检查上方输出、{LOG} 或服务日志。")
    except subprocess.TimeoutExpired:
        sys.exit("操作超时，检查服务、网络和数据库状态。")
    except (ValueError, KeyError, UnicodeError):
        sys.exit("配置或版本记录无法解析。请核对 UTF-8 格式和备份，不要重新生成内部密钥。")
    except OSError as failure:
        sys.exit(f"系统操作失败。{failure.strerror} {failure.filename or ''}")
