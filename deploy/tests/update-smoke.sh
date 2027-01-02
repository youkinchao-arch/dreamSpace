#!/usr/bin/env bash
# A fresh GitHub runner with its own local PostgreSQL, Redis and private storage fixture.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$RUNNER_ENVIRONMENT" == github-hosted && "$DS_TEST_UPDATE" == 1 ]]
[[ -d /run/systemd/system && ! -e /opt/dreamspace && ! -e /etc/dreamspace ]]
[[ "$PGHOST" == 127.0.0.1 && "$PGPORT" == 55493 && "$PGDATABASE" == dshost ]]
[[ "$(psql -XAtc 'show data_directory')" == "$RUNNER_TEMP/host-database" ]]
umask 077

# Install the actual published V54, not a new build with the last SQL file removed.
old=9c52b4bcba55fdb9c4d6f50bd865390229baccc0
mirror="$RUNNER_TEMP/releases"
node="$RUNNER_TEMP/host"
git merge-base --is-ancestor "$old" "$GITHUB_SHA"
git clone -q --no-checkout --shared . "$mirror"
git -C "$mirror" checkout -q -B main "$old"
git clone -q --depth 1 --branch main "file://$mirror" "$node"
cd "$node"
test "$(git rev-parse HEAD)" = "$old"
sudo install -m 600 "$RUNNER_TEMP/settings.env" /root/test-settings.env
sudo ./install.sh --config /root/test-settings.env
sudo ./install.sh status

ledger() { psql -XAtc 'SELECT * FROM dreamspace_schema_history WHERE version <= 54 ORDER BY version' | sha256sum; }
configuration() { sudo sha256sum /etc/dreamspace/{identity,settings}.env; }
state() { sudo sha256sum /etc/dreamspace/state.conf; }
invocations() {
  systemctl show -p InvocationID --value dreamspace-{admin-api,user-api,generation-worker,gateway}.service
}
release() {
  sudo python3 -I -B - <<'PY'
import json
from pathlib import Path
etc = Path("/etc/dreamspace")
current = json.loads((etc / "state.conf").read_text())["current"]
name = json.loads((etc / "versions" / current / "metadata").read_text())["release"]
print(json.loads((Path("/opt/dreamspace/releases") / name / "inventory.json").read_text())["commit"])
PY
}
expect_failure() {
  local message="$1"
  shift
  if "$@" </dev/null >"$RUNNER_TEMP/refusal.log" 2>&1; then
    echo "Expected a protected stop." >&2
    exit 1
  fi
  grep -Fq -- "$message" "$RUNNER_TEMP/refusal.log" || { cat "$RUNNER_TEMP/refusal.log"; exit 1; }
}
test "$(release)" = "$old"
test "$(psql -XAtc 'SELECT count(*),max(version) FROM dreamspace_schema_history')" = '51|54'
before=$(state)
original=$(configuration)
history=$(ledger)
initial=$(invocations)
test -n "$initial"

# Only the disposable mirror uses a file URL. There is no runtime override of the trusted repository.
git -C "$mirror" checkout -q -B main "$GITHUB_SHA"
git -C "$mirror" config user.name "Installer CI"
git -C "$mirror" config user.email "installer@example.invalid"
sed -i "s|^OFFICIAL = .*|OFFICIAL = \"file://$mirror\"|" "$mirror/deploy/update.py"
git -C "$mirror" commit -qam "Use the disposable main mirror for this test"
target=$(git -C "$mirror" rev-parse HEAD)
git fetch origin main
git merge --ff-only --no-overwrite-ignore "$target"
test "$(git rev-parse HEAD)" = "$target"
expect_failure "--backup-confirmed" sudo ./install.sh update --commit "$target"
test "$(state)" = "$before"
test "$(invocations)" = "$initial"
test "$(configuration)" = "$original"
test "$(ledger)" = "$history"
test "$(find /opt/dreamspace/releases -mindepth 1 -maxdepth 1 -type d | wc -l)" = 1
echo "PASS V54 host, first installer refresh and unconfirmed migration stopped before build"

# Rehearse a real restore into another isolated database before confirming this fixture.
pg_dump --format=custom --file="$RUNNER_TEMP/v54.dump" "$PGDATABASE"
createdb dsrestore
pg_restore --exit-on-error --dbname=dsrestore "$RUNNER_TEMP/v54.dump"
test "$(PGDATABASE=dsrestore ledger)" = "$history"
test "$(psql -XAt -d dsrestore -c 'SELECT count(*) FROM admin_users')" = 1
sudo tar -cf /root/host-before.tar -C /etc dreamspace
sudo tar -df /root/host-before.tar -C /etc dreamspace
echo "PASS isolated restore of V54 ledger, administrator and host configuration archive comparison"

# Fail the ledger insert after V70 SQL. The entire V55 through V70 batch must roll back.
psql -Xq -v ON_ERROR_STOP=1 <<'SQL'
CREATE FUNCTION reject_test_migration() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'CI transaction check'; END$$;
CREATE TRIGGER reject_test_migration BEFORE INSERT ON dreamspace_schema_history
  FOR EACH ROW WHEN (NEW.version = 70) EXECUTE FUNCTION reject_test_migration();
SQL
expect_failure "数据库迁移 V70" sudo ./install.sh update --commit "$target" --backup-confirmed
test "$(psql -XAtc "SELECT to_regclass('public.video_material_uploads') IS NULL")" = t
test "$(psql -XAtc "SELECT to_regclass('public.catalog_upgrade_v69') IS NULL")" = t
test "$(psql -XAtc "SELECT count(*) FROM permissions WHERE code='models.transfer'")" = 0
test "$(psql -XAtc "SELECT to_regclass('public.generation_task_references') IS NULL")" = t
test "$(psql -XAtc "SELECT to_regclass('public.generation_image_receipts') IS NULL")" = t
test "$(psql -XAtc "SELECT to_regclass('public.image_catalog') IS NULL")" = t
test "$(psql -XAtc "SELECT to_regclass('public.model_presets') IS NULL")" = t
test "$(psql -XAtc "SELECT count(*) FROM pg_constraint WHERE conname IN ('ai_tag_model_config_protocol_check',
  'ai_tag_model_configs_protocol_check') AND pg_get_constraintdef(oid) LIKE '%openai_responses%'")" = 0
test "$(psql -XAtc "SELECT to_regclass('public.user_identity_audits') IS NULL")" = t
test "$(psql -XAtc "SELECT to_regclass('public.generation_tag_analyses') IS NULL")" = t
test "$(state)" = "$before"
test "$(invocations)" = "$initial"
test "$(configuration)" = "$original"
test "$(ledger)" = "$history"
psql -Xq -v ON_ERROR_STOP=1 -c 'DROP TRIGGER reject_test_migration ON dreamspace_schema_history; DROP FUNCTION reject_test_migration()'
sudo ./install.sh status
# Force a failed activation after the V70 ledger is committed. The original
# release cannot process V70 material bindings and must never be restarted by recovery.
dropin=/etc/systemd/system/dreamspace-gateway.service.d
sudo mkdir "$dropin"
printf '[Service]\nRestart=no\nExecStartPre=/usr/bin/false\n' | sudo tee "$dropin/ci.conf" >/dev/null
expect_failure "数据库已升级，服务切换未完成" sudo ./install.sh update --commit "$target" --backup-confirmed
test "$(psql -XAtc 'SELECT max(version) FROM dreamspace_schema_history')" = 70
test "$(state)" = "$before"
sudo test -s /etc/dreamspace/switching.conf
expect_failure "不能回退旧程序" sudo ./install.sh rollback
sudo unlink "$dropin/ci.conf"
sudo rmdir "$dropin"
sudo systemctl daemon-reload
sudo ./install.sh
sudo test ! -f /etc/dreamspace/switching.conf
echo "PASS V70 post-migration failure and verified same-candidate recovery"
sudo ./install.sh status
test "$(psql -XAtc 'SELECT count(*) FROM video_task_materials')" = 0
test "$(release)" = "$target"
test "$(psql -XAtc 'SELECT count(*) FROM dreamspace_schema_history')" = "$(find database/migrations -name 'V*__*.sql' | wc -l)"
test "$(psql -XAtc 'SELECT count(*) FROM catalog_upgrade_v69 WHERE completed_at IS NULL')" = 0
test "$(psql -XAtc "SELECT r.code FROM role_permissions rp JOIN roles r ON r.id=rp.role_id
  JOIN permissions p ON p.id=rp.permission_id WHERE p.code='models.transfer'")" = SUPER_ADMIN
test "$(psql -XAtc 'SELECT count(*) FROM generation_tag_analyses')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM model_presets WHERE version=1')" = 44
test "$(psql -XAtc 'SELECT count(*) FROM model_drafts')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM model_archives')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM image_publications')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM generation_task_references')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM generation_image_receipts')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM generation_reference_bindings')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM image_catalog WHERE singleton AND default_id IS NULL AND legacy_id IS NULL')" = 1
test "$(psql -XAtc "SELECT character_maximum_length,is_nullable FROM information_schema.columns
    WHERE table_schema='public' AND table_name='generation_tag_analyses' AND column_name='title'")" = "15|YES"
test "$(psql -XAtc "SELECT count(*) FROM pg_constraint WHERE conname IN ('ai_tag_model_config_protocol_check',
  'ai_tag_model_configs_protocol_check') AND convalidated AND pg_get_constraintdef(oid) LIKE '%openai_responses%'")" = 2
test "$(psql -XAtc 'SELECT enabled FROM system_tag_analysis_settings WHERE id=1')" = f
test "$(configuration)" = "$original"
test "$(ledger)" = "$history"
test "$(psql -XAtc 'SELECT count(*) FROM admin_users')" = 1
printf '%s' "$ADMIN_TEST" | python3 -I -B deploy/tests/check_admin.py http://127.0.0.1:9080
updated=$(state)
running=$(invocations)
test "$updated" != "$before"
test "$running" != "$initial"
expect_failure "数据库比本地迁移新" sudo ./install.sh rollback
sudo ./install.sh update --commit "$target"
test "$(state)" = "$updated"
test "$(invocations)" = "$running"
echo "PASS V54 upgrade, failed transaction, retry, downgrade refusal and idempotent update"

# A subsequent main release has the same migrations. Deny the new gateway start only.
git -C "$mirror" commit --allow-empty -qm "Same migrations, next release"
next=$(git -C "$mirror" rev-parse HEAD)
work=$(systemctl show -p WorkingDirectory --value dreamspace-gateway.service)
[[ "$work" == /opt/dreamspace/releases/* ]]
dropin=/etc/systemd/system/dreamspace-gateway.service.d
sudo mkdir "$dropin"
printf '[Service]\nRestart=no\nExecStartPre=/usr/bin/test . -ef %s\n' "$work" | sudo tee "$dropin/ci.conf" >/dev/null
expect_failure "上一版服务与配置已恢复并通过检查" sudo ./install.sh update
test "$(git rev-parse HEAD)" = "$next"
test "$(release)" = "$target"
test "$(state)" = "$updated"
test "$(configuration)" = "$original"
test "$(ledger)" = "$history"
sudo unlink "$dropin/ci.conf"
sudo rmdir "$dropin"
sudo systemctl daemon-reload
sudo ./install.sh status
sudo ./install.sh update --commit "$next"
test "$(release)" = "$next"
sudo ./install.sh rollback
test "$(release)" = "$target"
sudo ./install.sh status
test "$(configuration)" = "$original"
test "$(ledger)" = "$history"
test "$(psql -XAtc 'SELECT count(*) FROM generation_tasks')" = 0
test "$(psql -XAtc 'SELECT count(*) FROM credit_transactions')" = 0
echo "PASS fast-forward, installer handoff, systemd failure recovery, pinned retry and compatible rollback"
