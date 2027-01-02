"""First host setup and explicitly requested maintenance operations."""
from __future__ import annotations

import argparse
import fcntl
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

# install.sh invokes python -I. Only the checked-out installer directory is added.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build import ROOT, build, directory, revision, verify_release
from settings import (LOCAL, ROLES, SHARED, Problem, admin_bind, atomic, check_identity, identity, join_data,
                      lines, prompt, read, require, validate)
from system import (EDIT, ETC, IDENTITY, SETTINGS, STATE, SWITCHING, UNITS, activate, check_admin_change,
                    checked, free_ports, health, host_check, own_units, prepare, recover, services, state, systemctl)
from update import LOCK_FD, migrations, synchronize

LOG = Path("/var/log/dreamspace-installer")


def arguments(argv):
    parser = argparse.ArgumentParser(description="梦貘 AI Linux 主机管理", allow_abbrev=False)
    parser.add_argument("action", nargs="?", default="install",
                        choices=["install", "status", "update", "upgrade", "apply", "rollback", "export"])
    parser.add_argument("--commit", type=str.lower, metavar="SHA", help="update 指定官方 main 的完整提交号")
    parser.add_argument("--role", choices=list(ROLES))
    parser.add_argument("--admin-bind", metavar="IPv4", help="首装或 apply 时设置管理站点监听地址")
    parser.add_argument("--config", type=Path)
    parser.add_argument("--join", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--backup-confirmed", action="store_true")
    args = parser.parse_args(argv)
    if args.admin_bind is not None:
        require(args.action in ("install", "apply") and not args.join and args.role in (None, "all", "admin"),
                "--admin-bind 仅用于管理机首装或 apply")
        admin_bind(args.admin_bind)
    require(not (args.join and args.config), "--join 不能和 --config 同用")
    require(not (args.role or args.config or args.join) or args.action == "install", "角色和输入文件只在首装时使用")
    require((args.action == "export") == bool(args.output), "导出必须指定 --output /root/dreamspace.join")
    require(args.commit is None or (args.action == "update" and re.fullmatch("[0-9a-f]{40}", args.commit)),
            "--commit 仅用于 update，请提供完整的 40 位 Git 提交号")
    require(not args.backup_confirmed or args.action in ("update", "upgrade"), "仅升级新增迁移时使用 --backup-confirmed")
    require(args.action != "update" or not args.backup_confirmed or args.commit,
            "请用 --commit 固定已完成备份恢复验证的目标版本")
    return args


def outside(path):
    require(not path.is_symlink() and not path.resolve().is_relative_to(ROOT),
            "请在源码目录之外使用独立配置文件，不允许符号链接")
    return path


def requested(raw, role, bind):
    if bind is not None:
        require("admin-api" in ROLES[role], "只有管理机可以指定 --admin-bind")
        raw = {**raw, "ADMIN_BIND": bind}
    return validate(raw, role)


def pending_settings(saved, role):
    # Versions installed before ADMIN_BIND lack the optional management fields.
    try:
        return validate(read(EDIT, SETTINGS), role) != saved
    except (Problem, OSError, UnicodeError):
        return True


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
    config = requested(raw, role, args.admin_bind)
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
    print(f"\n梦貘 AI 已就绪，角色 {role}，提交 {commit}。")
    if "admin-api" in ROLES[role]:
        print("下方工号来自初始配置。已有工号的密码、状态和角色以数据库为准。")
    if "user-api" in ROLES[role]:
        host = config["USER_BIND"] if config["USER_BIND"] != "0.0.0.0" else "主机地址"
        url = config["USER_PUBLIC_URL"] or "http://" + host + ":" + config["USER_PORT"]
        print(f"用户端  {url}/")
        if not config["USER_PUBLIC_URL"]:
            print("请先通过可信内网或 SSH 验证，向公网开放前配置 HTTPS。")
    if "admin-api" in ROLES[role]:
        bind, port = config["ADMIN_BIND"], config["ADMIN_PORT"]
        local = ipaddress.IPv4Address(bind).is_loopback
        print(f"管理端  工号 {config['ADMIN_EMPLOYEE_NO']}，监听 {bind}:{port}")
        if config["ADMIN_PUBLIC_URL"]:
            print(f"  {config['ADMIN_PUBLIC_URL']}/ （需已配置 HTTPS 代理，仅允许代理访问后端）")
        elif local:
            print("请在自己电脑执行")
            print(f"  ssh -N -L 9080:{bind}:{port} 登录用户@主机地址")
            print("再打开  http://127.0.0.1:9080/")
            print("可选远程访问  sudo ./install.sh apply --admin-bind 管理机内网IPv4")
        else:
            host = bind if bind != "0.0.0.0" else "管理机地址"
            print(f"  http://{host}:{port}/ （仅在可信内网验证，正式登录请使用 HTTPS）")
        if not local:
            print("请在防火墙和安全组限制管理入口的来源，禁止向公网直接开放 HTTP。")
    print("配置文件  /etc/dreamspace/settings.env     检查  sudo ./install.sh status")
    print("请加密备份 /etc/dreamspace、数据库及对象存储。")


def maintenance_lock(path, inherited):
    if inherited is None:
        return path.open("a")
    fd = int(inherited)
    require(fd >= 3 and os.path.samestat(os.fstat(fd), path.stat()), "升级锁与本机不一致")
    os.set_inheritable(fd, False)
    return os.fdopen(fd, "a")


def verify_units(current, role):
    for name in services(role):
        require(not (UNITS / name).is_symlink() and (UNITS / name).is_file()
                and (UNITS / name).read_bytes() == (current / name).read_bytes(),
                f"服务文件发生变化 {name}，请核对")


def run(args):
    directory(ETC, 0o700)
    directory(LOG, 0o700)
    inherited = os.environ.pop(LOCK_FD, None)
    require(inherited is None or (args.action == "update" and args.commit), "升级交接参数不完整")
    with maintenance_lock(ETC / ".lock", inherited) as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Problem("另一安装或维护进程正在运行") from None
        keys = inputs(args)
        role = keys["DS_ROLE"]
        if SWITCHING.exists():
            require(args.action in ("install", "rollback"), "有中断的切换，请先执行 sudo ./install.sh 自动恢复")
            recover(keys, resume=args.action == "install")
            if args.action == "rollback":
                return
        current, previous = state()
        if not current:
            require(args.action == "install", "请先执行 sudo ./install.sh 完成首装")
        if args.action in ("install", "apply", "upgrade", "update"):
            # Do not persist an override on an existing installation before health checks.
            bind = args.admin_bind if not current or args.action == "apply" else None
            raw = read(EDIT, SETTINGS)
            config = requested(raw, role, bind)
        if current:
            old, saved = checked(current, keys)
            if args.action == "update":
                require(config == saved, "请先核对并应用 settings.env，避免同时修改版本和配置")
                verify_units(current, role)
                # An admin may already have migrated the shared DB. Only the target
                # release can verify that ledger on a service node.
                for name in services(role):
                    require(systemctl("is-active", "--quiet", name, check=False).returncode == 0,
                            f"{name} 未运行，请先核对服务状态")
                running = verify_release(old)["commit"]
                target, planned = synchronize(args, lock, inherited is not None, role, old, running)
                if running == target:
                    print("已在目标版本，仅核验账本和服务，不重新构建或重启。")
                    host_check(old, saved, keys, "verify")
                    health(old, saved, keys, wait=3)
                    return summary(old, saved, keys)
            if args.action == "export":
                return export_node(args.output, saved, keys)
            if args.action == "install" and args.admin_bind is not None:
                require("admin-api" in ROLES[role], "只有管理机可以指定 --admin-bind")
                require(args.admin_bind == saved["ADMIN_BIND"],
                        "已有管理机修改监听地址请执行 sudo ./install.sh apply --admin-bind 本机IPv4")
            unchanged = args.action == "apply" and args.admin_bind is not None and config == saved
            if args.action in ("install", "status") or unchanged:
                if args.action == "install":
                    require(config == saved,
                            "检测到配置修改，执行 sudo ./install.sh apply 以核验并应用")
                    if verify_release(old)["commit"] != revision():
                        print("源码与运行版本不同，保留运行版本。用 update 获取并升级，或用 upgrade 部署当前源码。")
                verify_units(current, role)
                host_check(old, saved, keys, "verify")
                if args.action == "install":
                    systemctl("start", *services(role))
                health(old, saved, keys, wait=60 if args.action == "install" else 3)
                if unchanged:
                    if raw.get("ADMIN_BIND") != args.admin_bind:
                        atomic(EDIT, lines(saved))
                elif pending_settings(saved, role):
                    print("注意，settings.env 有未应用的更改。")
                return summary(old, saved, keys)
            if args.action == "rollback":
                require(previous, "没有已验证的上一版本")
                target, cfg = checked(previous, keys)
                host_check(target, cfg, keys, "verify")
                host_check(target, cfg, keys, "probe")
                activate(previous, keys)
                return summary(target, cfg, keys)
        own_units(services(role))
        if "admin-api" in ROLES[role] and not ipaddress.IPv4Address(config["ADMIN_BIND"]).is_loopback:
            print(f"管理站点将监听 {config['ADMIN_BIND']}:{config['ADMIN_PORT']}。"
                  "请确保只允许管理网或可信 HTTPS 代理访问。", flush=True)
        if not current:
            free_ports(config, role)
        elif args.action == "apply":
            check_admin_change(config, saved, role)
        if args.action == "apply":
            release = old
        else:
            require(not current or config == saved, "请先核对并应用 settings.env，避免同时修改版本和配置")
            commit = revision()
            if args.action == "update":
                require(commit == target, "源码已变化，未构建。请核对目标版本")
            print(f"\n使用 Git 提交 {commit[:12]} 构建，角色 {role}。首次需下载工具和项目依赖。", flush=True)
            log = LOG / (time.strftime("build-%Y%m%d-%H%M%S") + ".log")
            print(f"构建日志  {log}", flush=True)
            with log.open("xb") as writer:
                release = build(commit, role, writer)
            if args.action == "update":
                require(verify_release(release)["commit"] == target and migrations(release) == planned,
                        "构建版本或迁移清单与已核准提交不一致，未切换")
        version = prepare(release, config, keys)
        print("正在验证 Redis 和存储，检查数据库迁移…", flush=True)
        host_check(release, config, keys, "probe")
        if args.action == "update":
            # Building may take minutes. Don't publish using a changed identity or overwrite a new edit.
            require(inputs(args) == keys and not pending_settings(saved, role),
                    "升级期间身份或配置发生变化，请核对后重试。未执行数据库迁移。")
            verify_units(current, role)
        mode = "verify"
        if "admin-api" in ROLES[role]:
            if not current:
                mode = "init"
            elif args.action in ("upgrade", "update"):
                mode = "bootstrap"
                if migrations(old) != migrations(release):
                    require(args.backup_confirmed, "检测到迁移变化。完成备份恢复验证和兼容性评审后，使用 upgrade --backup-confirmed")
                    mode = "upgrade"
        needs_login = host_check(release, config, keys, mode)
        print("正在由 systemd 启动并核对各角色…", flush=True)
        if current and args.action in ("update", "upgrade") and migrations(old) != migrations(release):
            # The database already committed the new ledger; restoring old binaries would be unsafe.
            activate(version, keys, migrated=True, bootstrap_admin=needs_login)
        elif mode != "verify" and needs_login:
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
