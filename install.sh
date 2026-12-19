#!/usr/bin/env bash
# Dream Space host entry point. Secrets are read only by Python from the terminal or a protected data file.
set -euo pipefail
umask 077
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
export LANG=C.UTF-8
unset CDPATH PYTHONPATH PYTHONHOME
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"

case "${1:-}" in
  -h|--help)
    cat <<'HELP'
造梦空间 · Linux 主机安装
  sudo ./install.sh                 首次运行按提示填写 PostgreSQL、Redis、对象存储和管理员初始密码
  sudo ./install.sh status          核对本机服务、入口、迁移和 Worker 消费
  sudo ./install.sh apply           应用 /etc/dreamspace/settings.env 的修改
  sudo ./install.sh upgrade         从当前检出的 Git 提交构建并升级
  sudo ./install.sh rollback        核验并回到上一版，保留数据库
  sudo ./install.sh export --output /root/dreamspace.join
  sudo ./install.sh --role server --join /root/dreamspace.join
可选的首装配置文件使用 --config /root/dreamspace.env，模板见 .env.example。
请参阅 docs/operations/deployment.md 了解独立管理机、用户节点和 Worker。
HELP
    exit 0 ;;
esac

fail() { printf '安装已停止。%s\n' "$*" >&2; exit 1; }
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 && -r /etc/os-release ]] ||
  fail '请在支持的 x86_64 Linux 主机执行。本机开发启动仍用 scripts/start.sh。'
[[ $EUID -eq 0 ]] || fail '请使用 sudo ./install.sh，或由 root 运行。'
[[ -d /run/systemd/system ]] || fail '需要使用 systemd 的 Linux 主机。'
[[ -f "$root/deploy/install.py" && -d "$root/.git" ]] ||
  fail '请使用 git clone 获取完整的 main 源码，在工程根目录执行 ./install.sh。'

# shellcheck disable=SC1091
. /etc/os-release
case "$ID:$VERSION_ID" in
  ubuntu:22.04|ubuntu:24.04|debian:12|debian:13) family=apt ;;
  rocky:9|rocky:9.*|almalinux:9|almalinux:9.*) family=dnf ;;
  *) fail '支持 Ubuntu 22.04/24.04、Debian 12/13、Rocky Linux 9 和 AlmaLinux 9。' ;;
esac
if [[ ! -f /etc/dreamspace/identity.env ]] || ! command -v python3 >/dev/null; then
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
exec /usr/bin/python3 -I -B "$root/deploy/install.py" "$@"
