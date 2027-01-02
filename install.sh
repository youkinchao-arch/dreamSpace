#!/usr/bin/env bash
# MengMo AI host entry point. Secrets are read only by Python from the terminal or a protected data file.
set -euo pipefail
umask 077
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
export LANG=C.UTF-8
unset CDPATH PYTHONPATH PYTHONHOME
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"

case "${1:-}" in
  -h|--help)
    cat <<'HELP'
梦貘 AI · Linux 主机安装
  sudo ./install.sh                 首次运行按提示填写 PostgreSQL、Redis、对象存储和管理员初始密码
  sudo ./install.sh --admin-bind 本机内网IPv4  首装时允许管理网访问，默认仅本机
  sudo ./install.sh apply --admin-bind 本机内网IPv4  修改管理站点监听地址，设为 127.0.0.1 可恢复
  sudo ./install.sh status          核对服务、入口、迁移数量、最高版本和 Worker 媒体能力
  sudo ./install.sh apply           应用 /etc/dreamspace/settings.env 的修改
  sudo ./install.sh update          从官方 main 一键升级，同版本只检查
  sudo ./install.sh update --commit 40位提交号  固定版本，多节点使用同一提交
  sudo ./install.sh update --commit 40位提交号 --backup-confirmed  原管理机新增迁移，已验证备份恢复和兼容性
  sudo ./install.sh upgrade         从当前检出的 Git 提交构建并升级
  sudo ./install.sh upgrade --backup-confirmed  原管理机有新增迁移时使用，须先验证备份恢复和兼容性
  sudo ./install.sh rollback        上一版通过当前数据库账本核验后才可切回，不回退数据库
  sudo ./install.sh export --output /root/dreamspace.join
  sudo ./install.sh --role server --join /root/dreamspace.join
可选的首装配置文件使用 --config /root/dreamspace.env，模板见 .env.example。
在原克隆目录执行 update。先升级原管理机，再逐台升级其他节点。分离 HEAD 需指定 --commit。
新增迁移需原管理机明确确认。--backup-confirmed 不会创建备份或验证恢复。
管理机可在 /etc/dreamspace/settings.env 设置 ADMIN_BIND、ADMIN_PORT 和 ADMIN_PUBLIC_URL。
远程访问请先限制安全组来源，生产登录使用 HTTPS。不要将管理端 HTTP 端口直接开放到公网。
请参阅 docs/operations/deployment.md 了解独立管理机、用户节点和 Worker。
HELP
    exit 0 ;;
esac

fail() { printf '安装已停止。%s\n' "$*" >&2; exit 1; }
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 && -r /etc/os-release ]] ||
  fail '请在支持的 x86_64 Linux 主机执行。本机开发启动仍用 scripts/start.sh。'
[[ $EUID -eq 0 ]] || fail '请使用 sudo ./install.sh，或由 root 运行。'
[[ -d /run/systemd/system ]] || fail '需要使用 systemd 的 Linux 主机。'
# shellcheck disable=SC1091
. /etc/os-release
case "$ID:$VERSION_ID" in
  ubuntu:22.04|ubuntu:24.04|debian:12|debian:13) family=apt ;;
  rocky:9|rocky:9.*|almalinux:9|almalinux:9.*) family=dnf ;;
  *) fail '支持 Ubuntu 22.04/24.04、Debian 12/13、Rocky Linux 9 和 AlmaLinux 9。' ;;
esac
standalone=false
if [[ "${1:-}" == update ]]; then
  [[ -f /etc/dreamspace/identity.env && -f /etc/dreamspace/state.conf ]] ||
    fail '本机未完成安装，请先核对身份与版本记录。新主机请执行 sudo ./install.sh。'
fi
if [[ ! -f "$root/deploy/install.py" || ! -d "$root/.git" ]]; then
  [[ "${1:-}" != update ]] || fail '请在已安装主机的原 Git 克隆目录执行 sudo ./install.sh update。'
  [[ ! -e "$root/.git" && ! -e "$root/deploy" && ! -e "$root/services" ]] ||
    fail '源码不完整。请用 Git 获取 main，或在空目录单独运行 install.sh。'
  [[ ! -e dreamSpace && ! -L dreamSpace ]] ||
    fail '当前目录已有 dreamSpace，未覆盖。若为已下载的工程，请执行 cd dreamSpace && sudo ./install.sh。'
  standalone=true
fi
if [[ ! -f /etc/dreamspace/identity.env || "$standalone" == true ]] || ! command -v python3 >/dev/null; then
  printf '正在准备系统工具，保留现有数据库、Redis 和系统语言运行时。\n'
  if [[ "$family" == apt ]]; then
    export DEBIAN_FRONTEND=noninteractive
    apt-get -o Acquire::Retries=3 -o DPkg::Lock::Timeout=180 update -qq
    apt-get -o Acquire::Retries=3 -o DPkg::Lock::Timeout=180 install -y -qq --no-install-recommends \
      ca-certificates curl git python3 tar gzip passwd util-linux fontconfig libfreetype6 tzdata
  else
    required=(ca-certificates git python3 tar gzip shadow-utils util-linux fontconfig freetype tzdata)
    if ! command -v curl >/dev/null; then required+=(curl-minimal); fi
    dnf -y -q install "${required[@]}"
  fi
fi
if [[ "$standalone" == true ]]; then
  printf '正在获取梦貘 AI main 源码，安装后请进入 %s/dreamSpace 管理服务。\n' "$PWD"
  caller=()
  if [[ -n "${SUDO_USER:-}" && "$SUDO_USER" != root ]]; then
    caller=(runuser -u "$SUDO_USER" --)
  fi
  "${caller[@]}" env -i PATH="$PATH" LANG="$LANG" GIT_TERMINAL_PROMPT=0 \
    GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 git -c core.hooksPath=/dev/null \
    clone --depth 1 --branch main https://github.com/youkinchao-arch/dreamSpace.git dreamSpace
  root="$PWD/dreamSpace"
  cd -- "$root"
fi
exec /usr/bin/python3 -I -B "$root/deploy/install.py" "$@"
