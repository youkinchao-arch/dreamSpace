#!/usr/bin/env bash
set -euo pipefail
failures=0
check() {
  local name="$1" url="$2" expected="$3" response
  if response="$(curl --connect-timeout 2 --max-time 6 --fail --silent "$url")" &&
    printf '%s' "$response" | grep -Eq "$expected"; then
    echo "PASS $name $url"
  else
    echo "FAIL $name $url" >&2
    failures=$((failures + 1))
  fi
}
check '用户端页面' 'http://127.0.0.1:5173/' '<div id="vue-root"'
check '管理端页面' 'http://127.0.0.1:5174/' '<div id="app"'
check '公开灵感分页接口' 'http://127.0.0.1:5173/api/user/inspirations/feed?category=recommended&limit=1' '"items"'
check '公开灵感标签接口' 'http://127.0.0.1:5173/api/user/inspirations/tags?limit=1' '^\['
for port in 8081 8082 8083; do
  check '后端健康（含数据库/Redis）' "http://127.0.0.1:$port/actuator/health" '"status"[[:space:]]*:[[:space:]]*"UP"'
  check '后端标识' "http://127.0.0.1:$port/actuator/info" '"service"[[:space:]]*:[[:space:]]*"dream-space"'
done
# No default passwords or login writes: protected endpoints must reject anonymous requests.
for entry in '5173:user' '5174:admin'; do
  port="${entry%:*}"
  role="${entry#*:}"
  response="$(curl --connect-timeout 2 --max-time 6 --silent -w '\n%{http_code}' "http://127.0.0.1:$port/api/$role/auth/me" || true)"
  if [[ "${response##*$'\n'}" == 401 ]] && [[ "$response" == *UNAUTHORIZED* || "$response" == *Unauthorized* ]]; then
    echo "PASS $role API 代理及未登录鉴权 :$port"
  else
    echo "FAIL $role API 代理或未登录鉴权 :$port" >&2
    failures=$((failures + 1))
  fi
done
if ((failures > 0)); then echo "检查失败：$failures 项，请检查 ~/Library/Logs/dreamSpace-again/" >&2; exit 1; fi
echo '检查通过：前后台页面、三个后端、双端 API 代理及未登录鉴权（不代表全部业务功能验收通过）。'
