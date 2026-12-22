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
timeout 20m python3 -B deploy/tests/interactive.py
test "$(psql -XAtc "SELECT count(*) FROM admin_users WHERE status='active' AND last_login_at IS NOT NULL")" = 1
test "$(psql -XAtc "SELECT count(*) FROM admin_operation_audits WHERE request_id LIKE 'install-check-%' AND status=204")" = 1
sessions="$(redis-cli -p 56393 --scan --pattern 'dreamspace:admin:session:*')"
test -z "$sessions"
sudo test ! -e /etc/dreamspace/initial-admin.pending
sudo ./install.sh
sudo ./install.sh status
check_host() {
  test "$(psql -XAtc 'select count(*) from dreamspace_schema_history')" = 46
  test "$(psql -XAtc 'select count(*) from generation_tasks')" = 0
  test "$(psql -XAtc 'select count(*) from credit_transactions')" = 0
  for name in admin-api user-api generation-worker gateway; do
    sudo systemctl is-enabled "dreamspace-$name"
    sudo systemctl is-active "dreamspace-$name"
  done
  curl -fsS http://127.0.0.1/healthz | grep -qx ok
  curl -fsS http://127.0.0.1:9080/healthz | grep -qx ok
  python3 - <<'PY'
import os, json, urllib.request, urllib.error
base="http://127.0.0.1:9080"
data=json.dumps({"employeeNo":"admin","password":os.environ["ADMIN_TEST"]}).encode()
headers={"Content-Type":"application/json","Origin":base}
with urllib.request.urlopen(urllib.request.Request(base+"/api/admin/auth/login", data=data, headers=headers),timeout=10) as r:
    token=json.load(r)["token"]
headers["Authorization"]="Bearer "+token
for path in ("/api/admin/auth/me","/api/admin/operations/release-preflight"):
    with urllib.request.urlopen(urllib.request.Request(base+path,headers=headers),timeout=10) as r:
        resp=json.load(r)
        if path.endswith("/me"): assert resp["employeeNo"]=="admin"
        else:
            assert not [c["code"] for c in resp["checks"] if c["status"]=="critical"], "preflight"
with urllib.request.urlopen(urllib.request.Request(base+"/api/admin/auth/logout",data=b"{}",headers=headers),timeout=10) as r:
    assert r.status == 204
print("PASS admin login, authorization, artifact inventory and logout")
PY
}
check_host
sudo ./install.sh export --output /root/dreamspace.join
sudo python3 - <<'PY'
from pathlib import Path
import json
folder=Path("/etc/dreamspace")
version=folder/"versions"/json.loads((folder/"state.conf").read_text())["current"]
for f in (folder/"identity.env", folder/"settings.env", Path("/root/dreamspace.join"), *version.glob("*.env")):
    assert f.stat().st_mode & 0o777 == 0o600
    if f.name in ("user-api.env","generation-worker.env","dreamspace.join"):
        assert not any(l.startswith(("ADMIN_PASSWORD=","ADMIN_SIGNING_KEY=","ADMIN_EMPLOYEE_NO=")) for l in f.read_text().splitlines())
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
before="$(admin_snapshot)"
sudo ./install.sh upgrade
test "$before" = "$(admin_snapshot)"
test "$(psql -XAtc "SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id=rp.permission_id
  JOIN roles r ON r.id=rp.role_id WHERE r.code='SUPER_ADMIN' AND p.code='admin.auth' AND p.name='Manual audit grant'")" = 1
test "$(psql -XAtc "SELECT count(*) FROM admin_operation_audits WHERE request_id LIKE 'install-check-%'")" = 1
check_host
sudo ./install.sh rollback
check_host
# Generated config versions also support switching the web listener and restoring it.
sudo sed -i -e 's/^USER_PORT=80$/USER_PORT=18980/' /etc/dreamspace/settings.env
sudo ./install.sh apply
curl -fsS http://127.0.0.1:18980/healthz | grep -qx ok
sudo ./install.sh rollback
check_host
echo "PASS native install, rerun, export, upgrade, reconfiguration and rollback"
