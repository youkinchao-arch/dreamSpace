#!/usr/bin/env bash
# Destructive ONLY to disposable CI services. Never use a deployment database or a reusable host.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
[[ -d /run/systemd/system && ! -e /opt/dreamspace && ! -e /etc/dreamspace ]]
umask 077
export PGUSER=dsci PGHOST=127.0.0.1 PGPORT=55493 PGDATABASE=dshost
export PGDATA="$RUNNER_TEMP/host-database" PATH="$(pg_config --bindir):$PATH"
export PGPASSWORD="$(openssl rand -hex 24)"
echo "::add-mask::$PGPASSWORD"
printf '%s\n' "$PGPASSWORD" > "$RUNNER_TEMP/db-password"
initdb -U "$PGUSER" --pwfile="$RUNNER_TEMP/db-password" --auth=scram-sha-256 -E UTF8 --locale=C
pg_ctl -l "$RUNNER_TEMP/pg.log" -o "-h 127.0.0.1 -p $PGPORT -k $RUNNER_TEMP" -w start
redis-server --port 56393 --bind 127.0.0.1 --dir "$RUNNER_TEMP" --save "" --appendonly no >"$RUNNER_TEMP/redis.log" 2>&1 &
redis=$!
python3 deploy/tests/storage.py 59092 &
storage=$!
cleanup() {
  sudo systemctl stop dreamspace-gateway dreamspace-admin-api dreamspace-user-api dreamspace-generation-worker 2>/dev/null || true
  kill -TERM "$storage" "$redis" 2>/dev/null || true
  pg_ctl -m fast -w stop
}
trap cleanup EXIT
createdb "$PGDATABASE"
export ADMIN_TEST="$(openssl rand -hex 18)"' $&!#="_%\中'
printf '::add-mask::%s\n' "${ADMIN_TEST//%/%25}"
python3 - <<'PY'
import os, secrets
from pathlib import Path
v = {"DATABASE_URL": "127.0.0.1:55493/dshost", "DATABASE_USERNAME": "dsci",
         "DATABASE_PASSWORD": os.environ["PGPASSWORD"], "REDIS_URL": "redis://127.0.0.1:56393/0",
         "OBJECT_STORAGE_ENDPOINT": "http://127.0.0.1:59092", "OBJECT_STORAGE_BUCKET": "dreamspace-test",
         "OBJECT_STORAGE_ACCESS_KEY": secrets.token_hex(20), "OBJECT_STORAGE_SECRET_KEY": secrets.token_hex(32),
         "ADMIN_PASSWORD": os.environ["ADMIN_TEST"]}
Path(os.environ["RUNNER_TEMP"],"settings.env").write_text("".join(k+"="+v+"\n" for k,v in v.items()))
PY
if [[ -n "${DS_GUEST:-}" ]]; then
  bash deploy/tests/guest.sh
  exit 0
fi
if [[ "${DS_TEST_UPDATE:-}" == 1 ]]; then
  bash deploy/tests/update-smoke.sh
  exit 0
fi
timeout 20m python3 -B deploy/tests/interactive.py
test "$(psql -XAtc "SELECT count(*) FROM admin_users WHERE status='active' AND last_login_at IS NOT NULL")" = 1
test "$(psql -XAtc "SELECT count(*) FROM admin_operation_audits WHERE request_id LIKE 'install-check-%' AND status=204")" = 1
sessions="$(redis-cli -p 56393 --scan --pattern 'dreamspace:admin:session:*')"
test -z "$sessions"
sudo test ! -e /etc/dreamspace/initial-admin.pending
sudo ./install.sh
sudo ./install.sh status
if [[ "$GITHUB_REF" == refs/heads/main ]]; then
  # A real official HTTPS fetch from the shallow checkout, pinned even if main moves.
  before=$(sudo sha256sum /etc/dreamspace/state.conf)
  sudo ./install.sh update --commit "$GITHUB_SHA"
  test "$(sudo sha256sum /etc/dreamspace/state.conf)" = "$before"
  echo "PASS official main pinned update on the installed version"
fi
check_host() {
  test "$(psql -XAtc 'select count(*) from dreamspace_schema_history')" -eq "$(find database/migrations -type f -name 'V*__*.sql' | wc -l)"
  test "$(psql -XAtc 'select count(*) from generation_tasks')" = 0
  test "$(psql -XAtc 'select count(*) from generation_image_receipts')" = 0
  test "$(psql -XAtc 'select count(*) from generation_task_references')" = 0
  test "$(psql -XAtc 'select count(*) from generation_reference_bindings')" = 0
  test "$(psql -XAtc 'select max(version) from dreamspace_schema_history')" = 70
  test "$(psql -XAtc 'select count(*) from video_task_materials')" = 0
  test "$(psql -XAtc 'select count(*) from video_material_uploads')" = 0
  test "$(psql -XAtc 'select count(*) from catalog_upgrade_v69 where completed_at is null')" = 0
  test "$(psql -XAtc 'select count(*) from video_publications')" = 0
  # The native runner installs FFmpeg. Probe the actual systemd worker, not the runner's PATH.
  test "$(psql -XAtc "SELECT count(*) FROM video_worker_capabilities
    WHERE ready AND supports_materials AND checked_at > now() - interval '90 seconds'")" = 1
  test "$(psql -XAtc 'select count(*) from credit_transactions')" = 0
  test "$(psql -XAtc 'select count(*) from generation_tag_analyses')" = 0
  test "$(psql -XAtc 'select count(*) from model_presets where version=1')" = 44
  test "$(psql -XAtc 'select count(*) from model_drafts')" = 0
  test "$(psql -XAtc 'select count(*) from model_archives')" = 0
  test "$(psql -XAtc 'select count(*) from image_publications')" = 0
  test "$(psql -XAtc 'select count(*) from image_catalog where singleton and default_id is null and legacy_id is null')" = 1
  test "$(psql -XAtc "SELECT character_maximum_length,is_nullable FROM information_schema.columns
    WHERE table_schema='public' AND table_name='generation_tag_analyses' AND column_name='title'")" = "15|YES"
  test "$(psql -XAtc "SELECT count(*) FROM pg_constraint WHERE conname IN ('ai_tag_model_config_protocol_check',
    'ai_tag_model_configs_protocol_check') AND convalidated AND pg_get_constraintdef(oid) LIKE '%openai_responses%'")" = 2
  test "$(psql -XAtc 'select enabled from system_tag_analysis_settings where id=1')" = f
  for name in admin-api user-api generation-worker gateway; do
    sudo systemctl is-enabled "dreamspace-$name"
    sudo systemctl is-active "dreamspace-$name"
  done
  curl -fsS http://127.0.0.1/healthz | grep -qx ok
  # A fresh host has no public works. Do not seed any user or billing data.
  curl -fsS 'http://127.0.0.1/api/user/inspirations/feed?category=recommended&limit=1' |
    python3 -c 'import json,sys; page=json.load(sys.stdin); assert page["items"]==[] and page.get("nextCursor") is None'
  curl -fsS 'http://127.0.0.1/api/user/inspirations/tags?category=design&limit=1' |
    python3 -c 'import json,sys; assert json.load(sys.stdin)==[]'
  # Exercise both search paths, including encoded ASCII and full-width tag prefixes.
  curl -fsS 'http://127.0.0.1/api/user/inspirations/feed?category=design&q=%23poster&limit=1' |
    python3 -c 'import json,sys; assert json.load(sys.stdin)["items"]==[]'
  curl -fsS 'http://127.0.0.1/api/user/inspirations/tags?category=recommended&q=%EF%BC%83poster&limit=1' |
    python3 -c 'import json,sys; assert json.load(sys.stdin)==[]'
  curl -fsS http://127.0.0.1:9080/healthz | grep -qx ok
  printf '%s' "$ADMIN_TEST" | python3 -I -B deploy/tests/check_admin.py http://127.0.0.1:9080
}
check_host
python3 -I -B deploy/tests/check_origins.py
sudo ./install.sh export --output /root/dreamspace.join
sudo python3 - <<'PY'
from pathlib import Path
import json
folder=Path("/etc/dreamspace")
version=folder/"versions"/json.loads((folder/"state.conf").read_text())["current"]
for f in (folder/"identity.env", folder/"settings.env", Path("/root/dreamspace.join"), *version.glob("*.env")):
    assert f.stat().st_mode & 0o777 == 0o600
    if f.name in ("user-api.env","generation-worker.env","dreamspace.join"):
        assert not any(l.startswith(("ADMIN_PASSWORD=","ADMIN_SIGNING_KEY=","ADMIN_EMPLOYEE_NO=",
                                      "ADMIN_BIND=","ADMIN_PUBLIC_URL=")) for l in f.read_text().splitlines())
        assert "ADMIN_CREDENTIAL_ENCRYPTION_KEY=" in f.read_text()
print("PASS node role isolation and file modes")
PY

# Use the real runtime adapter with the exact Redis client, without modifying any application classes.
JDK="$(find /opt/dreamspace/tools -name javac -type f -print -quit)"
export PATH="$(dirname "$JDK"):$PATH"
install_dir="$(find /opt/dreamspace/releases -mindepth 1 -maxdepth 1 -type d -print -quit)"
source_dir="$PWD"
mkdir -p "$RUNNER_TEMP/java-probe"
(
  cd "$RUNNER_TEMP/java-probe"
  jar xf "$install_dir"/services/generation-worker/target/*.jar BOOT-INF/lib
  javac -proc:none -cp "BOOT-INF/lib/*:$install_dir/host.jar" -d . "$source_dir/deploy/tests/CheckWorkers.java"
  java -cp ".:BOOT-INF/lib/*:$install_dir/host.jar" com.dreamspace.host.CheckWorkers 56393
)
python3 -B deploy/tests/check_migrations.py "$install_dir" "$install_dir/host.jar"
python3 -I -B deploy/tests/check_install_login.py
# Remove just the initial grant in the disposable fixture. The unchanged-manifest
# upgrade must restore it without replacing the manually named permission or accounts.
psql -Xq -v ON_ERROR_STOP=1 <<'SQL'
UPDATE permissions SET name='Manual audit grant' WHERE code='admin.auth';
DELETE FROM role_permissions WHERE permission_id=(SELECT id FROM permissions WHERE code='admin.auth');
SQL
admin_snapshot() {
  psql -XAtc "SELECT u.*,ur.role_id FROM admin_users u JOIN admin_user_roles ur ON ur.admin_user_id=u.id ORDER BY u.id" | sha256sum
}
gateway_revision() {
  # Verify the actual process, not just a changed systemd start timestamp.
  sudo python3 -I -B - "$(systemctl show dreamspace-gateway -p MainPID --value)" <<'PY'
import json, sys
from pathlib import Path
current = json.loads(Path("/etc/dreamspace/state.conf").read_text())["current"]
args = Path("/proc", sys.argv[1], "cmdline").read_bytes().decode().split("\0")
assert args[args.index("--config") + 1] == f"/opt/dreamspace/gateways/{current}.conf"
print(current)
PY
}
before="$(admin_snapshot)"
gateway_before=$(gateway_revision)
sudo ./install.sh upgrade
gateway_after=$(gateway_revision)
test "$gateway_before" != "$gateway_after"
test "$before" = "$(admin_snapshot)"
test "$(psql -XAtc "SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id=rp.permission_id
  JOIN roles r ON r.id=rp.role_id WHERE r.code='SUPER_ADMIN' AND p.code='admin.auth' AND p.name='Manual audit grant'")" = 1
test "$(psql -XAtc "SELECT count(*) FROM admin_operation_audits WHERE request_id LIKE 'install-check-%'")" = 1
check_host
python3 -I -B deploy/tests/check_origins.py
sudo ./install.sh rollback
test "$gateway_before" = "$(gateway_revision)"
check_host
# Generated config versions also support switching the web listener and restoring it.
sudo sed -i -e 's/^USER_PORT=80$/USER_PORT=18980/' /etc/dreamspace/settings.env
sudo ./install.sh apply
curl -fsS http://127.0.0.1:18980/healthz | grep -qx ok
sudo ./install.sh rollback
check_host
echo "PASS native install, rerun, export, upgrade, reconfiguration and rollback"

# A separate network namespace has only this point-to-point link, no external route.
(
  sudo ip netns add ds-client
  cleanup_client() {
    if [[ -n "${proxy:-}" ]]; then kill -TERM "$proxy" 2>/dev/null || true; fi
    sudo ip netns del ds-client
  }
  trap cleanup_client EXIT
  sudo ip link add ds-host type veth peer name ds-peer netns ds-client
  sudo ip addr add 192.0.2.1/30 dev ds-host
  sudo ip link set ds-host up
  sudo ip -n ds-client addr add 192.0.2.2/30 dev ds-peer
  sudo ip -n ds-client link set ds-peer up
  sudo ip -n ds-client link set lo up
  remote() {
    sudo -n ip netns exec ds-client runuser -u "$(id -un)" -- "$@"
  }
  remote_login() {
    printf '%s' "$ADMIN_TEST" | remote python3 -I -B deploy/tests/check_admin.py "$@"
  }
  refused() {
    remote python3 -I -B - "$1" <<'PY'
import errno, socket, sys
with socket.socket() as sock:
    sock.settimeout(5)
    assert sock.connect_ex(("192.0.2.1", int(sys.argv[1]))) == errno.ECONNREFUSED
PY
  }
  refused 9080
  refused 8082
  sudo ./install.sh apply --admin-bind 192.0.2.1
  sudo ./install.sh status
  sudo grep -qx 'ADMIN_BIND=192.0.2.1' /etc/dreamspace/settings.env
  remote_login http://192.0.2.1:9080
  refused 8082
  test "$(remote curl -sS --max-time 5 --noproxy '*' -o /dev/null -w '%{http_code}' http://192.0.2.1/api/admin/auth/me)" = 404

  # A repeated command and an address that isn't assigned must preserve the running version.
  invocation() { systemctl show dreamspace-gateway -p InvocationID --value; }
  previous=$(invocation)
  sudo ./install.sh apply --admin-bind 192.0.2.1
  if sudo ./install.sh apply --admin-bind 203.0.113.71; then exit 1; fi
  test -n "$previous"
  test "$previous" = "$(invocation)"
  sudo grep -qx 'ADMIN_BIND=192.0.2.1' /etc/dreamspace/settings.env

  # A real TLS terminator first preserves Host, then uses an internal address.
  cert="$RUNNER_TEMP/edge.crt"
  openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj '/CN=admin-test' -addext 'subjectAltName=IP:192.0.2.1' \
    -keyout "$RUNNER_TEMP/edge.key" -out "$cert" 2>/dev/null
  cat > "$RUNNER_TEMP/edge.conf" <<EOF
{
  admin off
  auto_https off
  persist_config off
}
https://192.0.2.1:19443 {
  bind 192.0.2.1
  tls $cert $RUNNER_TEMP/edge.key
  reverse_proxy 192.0.2.1:9080
}
https://192.0.2.1:19444 {
  bind 192.0.2.1
  tls $cert $RUNNER_TEMP/edge.key
  reverse_proxy 127.0.0.1:9080 {
    header_up Host {upstream_hostport}
  }
}
EOF
  caddy=$(find /opt/dreamspace/tools -type f -name caddy -print -quit)
  "$caddy" run --config "$RUNNER_TEMP/edge.conf" --adapter caddyfile > "$RUNNER_TEMP/edge.log" 2>&1 &
  proxy=$!
  curl -fsS --noproxy '*' --cacert "$cert" --retry 5 --retry-connrefused --max-time 5 \
    https://192.0.2.1:19443/healthz | grep -qx ok
  remote_login https://192.0.2.1:19443 "$cert"
  sudo sed -i -e 's|^ADMIN_BIND=.*|ADMIN_BIND=0.0.0.0|' \
    -e 's|^ADMIN_PUBLIC_URL=.*|ADMIN_PUBLIC_URL=https://192.0.2.1:19444|' \
    -e 's|^USER_PUBLIC_URL=.*|USER_PUBLIC_URL=https://Gallery.Example.Test:443|' /etc/dreamspace/settings.env
  sudo ./install.sh apply
  curl -fsS http://127.0.0.1:9080/healthz | grep -qx ok
  remote curl -fsS --noproxy '*' http://192.0.2.1:9080/healthz | grep -qx ok
  refused 8082
  python3 -I -B deploy/tests/check_origins.py https://192.0.2.1:19444 https://gallery.example.test
  remote_login https://192.0.2.1:19444 "$cert"
  remote_login http://192.0.2.1:9080
  sudo ./install.sh rollback
  remote_login https://192.0.2.1:19443 "$cert"
  remote_login http://192.0.2.1:9080
  sudo ./install.sh apply --admin-bind 127.0.0.1
  refused 9080
  refused 8082
  check_host
  echo "PASS remote admin, private API, HTTPS login, idempotence, rollback and return to loopback"
)
