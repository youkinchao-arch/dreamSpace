#!/bin/bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [[ -n "${NODE_BIN:-}" ]]; then
  [[ -x "$NODE_BIN" ]] || { echo "错误：NODE_BIN 指定的 Node 不可执行" >&2; exit 1; }
else
  NODE_BIN="$(command -v node || true)"
  if [[ -z "$NODE_BIN" ]]; then
    for candidate in \
      "$ROOT_DIR/.runtime/node/bin/node" \
      "$HOME/.cache/codex-runtimes/codex-primary-runtime/dependencies/node/bin/node" \
      /opt/homebrew/bin/node /usr/local/bin/node; do
      if [[ -x "$candidate" ]]; then NODE_BIN="$candidate"; break; fi
    done
  fi
  [[ -n "$NODE_BIN" ]] || { echo "错误：未找到 Node，请通过 NODE_BIN 指定现有 Node 路径" >&2; exit 1; }
fi

[[ -f "$ROOT_DIR/.runtime/local-services.mjs" ]] || { echo "错误：缺少 .runtime/local-services.mjs 启动器" >&2; exit 1; }
[[ -f "$ROOT_DIR/.runtime/serve-built-web.mjs" ]] || { echo "错误：缺少 .runtime/serve-built-web.mjs 页面服务" >&2; exit 1; }

cd "$ROOT_DIR"
echo '正在启动 PostgreSQL、Redis、三个后端和两个前端……'
if "$NODE_BIN" "$ROOT_DIR/.runtime/local-services.mjs" start; then
  printf '\n启动成功\n用户端：http://127.0.0.1:5173/\n管理端：http://127.0.0.1:5174/\n'
else
  status=$?
  printf '\n启动失败，请查看日志：%s/Library/Logs/dreamSpace-again/\n' "$HOME" >&2
  exit "$status"
fi
