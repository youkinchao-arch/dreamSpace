#!/usr/bin/env bash
set -euo pipefail

# Read-only production launch preflight. This checks presence and basic shape only;
# it never prints values or connects to PostgreSQL, Redis, object storage, or providers.
failures=0
checks=0
pass() { checks=$((checks + 1)); printf 'PASS %s\n' "$1"; }
fail() { checks=$((checks + 1)); failures=$((failures + 1)); printf 'FAIL %s\n' "$1" >&2; }
required() {
  local name="$1" value="${!1-}"
  if [[ -n "${value//[[:space:]]/}" ]]; then pass "$name 已设置"; else fail "$name 未设置"; fi
}

case ",${SPRING_PROFILES_ACTIVE:-}," in
  *,prod,*|*,production,*) pass 'Spring production profile 已启用' ;;
  *) fail 'SPRING_PROFILES_ACTIVE 必须包含 prod 或 production' ;;
esac

required DATABASE_URL
if [[ "${DATABASE_URL:-}" =~ ^jdbc:postgresql://[^[:space:]]+ ]]; then pass 'DATABASE_URL 格式为 PostgreSQL JDBC URL'; else fail 'DATABASE_URL 必须是 PostgreSQL JDBC URL'; fi
required REDIS_URL
if [[ "${REDIS_URL:-}" =~ ^rediss?://[^[:space:]]+ ]]; then pass 'REDIS_URL 使用 redis:// 或 rediss://'; else fail 'REDIS_URL 必须使用 redis:// 或 rediss://'; fi

required QUEUE_STREAM
required QUEUE_GROUP
queue_lease="${QUEUE_LEASE_SECONDS:-}"
if [[ "$queue_lease" =~ ^[0-9]+$ && $queue_lease -ge 1 && $queue_lease -le 3600 ]]; then pass 'QUEUE_LEASE_SECONDS 在 1-3600 范围'; else fail 'QUEUE_LEASE_SECONDS 必须为 1-3600 的整数'; fi
queue_batch="${QUEUE_BATCH_SIZE:-}"
if [[ "$queue_batch" =~ ^[0-9]+$ && $queue_batch -ge 1 && $queue_batch -le 100 ]]; then pass 'QUEUE_BATCH_SIZE 在 1-100 范围'; else fail 'QUEUE_BATCH_SIZE 必须为 1-100 的整数'; fi
concurrency_node="${CONCURRENCY_PER_NODE:-}"
concurrency_platform="${CONCURRENCY_PLATFORM:-}"
if [[ "$concurrency_node" =~ ^[0-9]+$ && "$concurrency_platform" =~ ^[0-9]+$ && $concurrency_node -ge 1 && $concurrency_node -le 256 && $concurrency_platform -ge $concurrency_node && $concurrency_platform -le 10000 ]]; then pass '并发上限在有效范围'; else fail 'CONCURRENCY_PER_NODE/CONCURRENCY_PLATFORM 配置无效'; fi

required ADMIN_EMPLOYEE_NO
required ADMIN_PASSWORD
if [[ -n "${ADMIN_PASSWORD:-}" && "${ADMIN_PASSWORD}" != 'ChangeMe2099!' ]]; then pass 'ADMIN_PASSWORD 已替换开发默认值'; else fail 'ADMIN_PASSWORD 仍为空或使用开发默认值'; fi
required ADMIN_SIGNING_KEY
admin_signing_key="${ADMIN_SIGNING_KEY:-}"
if [[ ${#admin_signing_key} -ge 32 && "$admin_signing_key" != 'dev-only-change-this-key' ]]; then pass 'ADMIN_SIGNING_KEY 已替换默认值且长度不少于 32'; else fail 'ADMIN_SIGNING_KEY 仍为空、使用默认值或长度不足 32'; fi
required ADMIN_CREDENTIAL_ENCRYPTION_KEY
if python3 -c 'import base64,os; v=os.environ.get("ADMIN_CREDENTIAL_ENCRYPTION_KEY", ""); d=base64.b64decode(v, validate=True); raise SystemExit(0 if len(d)==32 else 1)' >/dev/null 2>&1; then
  pass 'ADMIN_CREDENTIAL_ENCRYPTION_KEY 是 32 字节 Base64 AES-256 密钥'
else
  fail 'ADMIN_CREDENTIAL_ENCRYPTION_KEY 不是有效的 32 字节 Base64 密钥'
fi

required OBJECT_STORAGE_BACKEND
case "${OBJECT_STORAGE_BACKEND:-}" in
  s3|s3-compatible) pass '对象存储使用 S3-compatible 后端' ;;
  *) fail 'OBJECT_STORAGE_BACKEND 必须为 s3 或 s3-compatible' ;;
esac
required OBJECT_STORAGE_BUCKET
required OBJECT_STORAGE_ENDPOINT
if [[ "${OBJECT_STORAGE_ENDPOINT:-}" =~ ^https?://[^/@[:space:]]+(:[0-9]+)?(/[^[:space:]]*)?$ ]]; then pass 'OBJECT_STORAGE_ENDPOINT 是 HTTP(S) endpoint'; else fail 'OBJECT_STORAGE_ENDPOINT 必须是有效的 HTTP(S) endpoint'; fi
required OBJECT_STORAGE_ACCESS_KEY
required OBJECT_STORAGE_SECRET_KEY

required USER_DEMO_USERNAME
if [[ -n "${USER_DEMO_USERNAME:-}" && "${USER_DEMO_USERNAME}" != 'demo-user' ]]; then pass 'USER_DEMO_USERNAME 已替换演示默认值'; else fail 'USER_DEMO_USERNAME 仍为空或使用演示默认值'; fi
required USER_DEMO_PASSWORD
if [[ -n "${USER_DEMO_PASSWORD:-}" && "${USER_DEMO_PASSWORD}" != 'demo-pass' ]]; then pass 'USER_DEMO_PASSWORD 已替换演示默认值'; else fail 'USER_DEMO_PASSWORD 仍为空或使用演示默认值'; fi
required USER_DEMO_ID
if [[ -n "${USER_DEMO_ID:-}" && "${USER_DEMO_ID}" != '00000000-0000-0000-0000-000000000001' ]]; then pass 'USER_DEMO_ID 已替换演示默认值'; else fail 'USER_DEMO_ID 仍为空或使用演示默认值'; fi

if (( failures > 0 )); then
  printf '生产配置预检未通过：%d/%d 项失败。未进行网络连接或任何写入。\n' "$failures" "$checks" >&2
  exit 1
fi
printf '生产配置预检通过：%d 项。此结果只说明环境变量形状符合门禁，不代表服务连通、密钥安全托管或生产验收。\n' "$checks"
