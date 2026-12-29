"""Exercise schema safety with local *disposable* PostgreSQL databases and the release JDBC driver."""
from __future__ import annotations

import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from build import BASE_ENV, BOOT, ROOT, jar_path
from settings import identity


def test(release, helper):
    assert os.environ.get("PGHOST") == "127.0.0.1" and os.environ.get("PGPORT") == "55493"
    assert os.environ.get("PGDATABASE") in ("dshost", "dsverify")
    for name in ("PGDATA", "PGUSER", "PGPASSWORD"):
        assert os.environ[name]

    def sql(db, statement):
        return subprocess.check_output(["psql", "-d", db, "-XAtq", "-v", "ON_ERROR_STOP=1", "-c", statement],
                                       text=True).strip()

    assert Path(sql(os.environ["PGDATABASE"], "show data_directory")).resolve() == Path(os.environ["PGDATA"]).resolve()
    db = "ds_safety_" + secrets.token_hex(6)
    subprocess.run(["createdb", db], check=True)
    keys = identity("all")
    admin_credentials = {"ADMIN_EMPLOYEE_NO": "safety-admin", "ADMIN_PASSWORD": secrets.token_hex(20)}
    pg = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db,
          "DATABASE_USERNAME": os.environ["PGUSER"], "DATABASE_PASSWORD": os.environ["PGPASSWORD"]}
    java = shutil.which("java")
    with tempfile.TemporaryDirectory() as folder:
        work = Path(folder)
        shutil.copytree(release / "database/migrations", work / "database/migrations")
        expected = len(list((work / "database/migrations").glob("V*__*.sql")))
        def inventory():
            subprocess.run([sys.executable, ROOT / "scripts/create-migration-manifest.py", "--root", work],
                           stdout=subprocess.DEVNULL, check=True)

        def check(mode, extra=None, *, fail=False, start=False):
            overrides = extra or {}
            control = overrides.get("DS_ROLE", keys["DS_ROLE"]) in ("all", "admin")
            setup = control and mode in ("init", "bootstrap", "upgrade")
            app = "admin-api" if setup else "generation-worker"
            entry = "InstallAdmin" if setup else "HostCheck"
            cmd = [java, "-Dloader.path=" + str(helper), "-Dloader.main=com.dreamspace.host." + entry,
                   "-cp", release / jar_path(app), BOOT, mode]
            initial = {**admin_credentials, "DS_INITIAL_ADMIN_ID": str(uuid.uuid4())} if setup else {}
            # Match the installer's UTF-8 locale even on a minimal Linux runner.
            environment = {**BASE_ENV, **pg, **keys, **initial, **overrides}
            p = subprocess.Popen(cmd, cwd=work, env=environment,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8")
            if start:
                return p
            text = p.communicate(timeout=90)[0]
            assert all(secret not in text for secret in (pg["DATABASE_PASSWORD"],
                keys["ADMIN_CREDENTIAL_ENCRYPTION_KEY"], admin_credentials["ADMIN_PASSWORD"]))
            assert (p.returncode != 0) == fail, text
            return text

        inventory()
        extra = work / "database/migrations/V999__failure.sql"
        extra.write_text("CREATE TABLE migration_should_rollback(v int); SELECT 5/0;")
        inventory()
        assert "V999" in check("init", fail=True)
        assert sql(db, "SELECT count(*) FROM pg_tables WHERE schemaname='public'") == "0"
        extra.unlink()
        inventory()
        first, second = check("init", start=True), check("init", start=True)
        results = [p.communicate(timeout=120)[0] for p in (first, second)]
        assert not first.returncode and not second.returncode, results
        assert sql(db, "SELECT count(*) FROM dreamspace_schema_history") == str(expected)
        assert sql(db, "SELECT count(*) FROM ai_tag_model_config WHERE id=1 AND provider_code='' AND encrypted_api_key IS NULL") == "1"
        assert sql(db, """SELECT to_regclass('public.ai_tag_model_configs') IS NOT NULL
            AND to_regclass('public.ai_tag_model_configs_audits') IS NOT NULL""") == "t"
        assert sql(db, "SELECT count(*) FROM ai_tag_model_configs WHERE status='active'") == "0"
        assert sql(db, "SELECT count(*) FROM ai_tag_model_configs WHERE model_code='AI_TAG_DEFAULT' AND status='disabled'") == "1"
        assert sql(db, "SELECT count(*) FROM system_tag_analysis_settings WHERE id=1 AND enabled=false") == "1"
        assert sql(db, """SELECT string_agg(name,',' ORDER BY CASE slug
            WHEN 'design' THEN 1 WHEN 'portrait' THEN 2 WHEN 'anime' THEN 3
            WHEN 'photography' THEN 4 WHEN 'illustration' THEN 5 ELSE 99 END)
            FROM inspiration_tags WHERE status='active'""") == "设计,人像,动漫,摄影,插画"
        assert int(sql(db, "SELECT count(*) FROM inspiration_tag_aliases")) >= 5
        assert sql(db, "SELECT to_regclass('public.generation_task_tags') IS NOT NULL") == "t"
        assert sql(db, "SELECT to_regclass('public.ai_tag_model_configuration_audits') IS NOT NULL AND to_regclass('public.system_tag_analysis_setting_audits') IS NOT NULL") == "t"
        assert sum("ADMIN_LOGIN_CHECK_REQUIRED" in output for output in results) == 1
        assert sum("ADMIN_BOOTSTRAP_EXISTING" in output for output in results) == 1
        assert all(admin_credentials["ADMIN_PASSWORD"] not in output for output in results)
        assert sql(db, "SELECT count(*) FROM admin_users") == "1"
        assert sql(db, """SELECT count(*) FROM admin_user_roles ur JOIN roles r ON r.id=ur.role_id
            JOIN admin_users u ON u.id=ur.admin_user_id WHERE u.employee_no='safety-admin'
            AND u.status='active' AND r.code='SUPER_ADMIN' AND u.password_hash LIKE '$2a$%'""") == "1"
        audit = """SELECT p.id,p.name,r.code FROM role_permissions rp JOIN roles r ON r.id=rp.role_id
            JOIN permissions p ON p.id=rp.permission_id WHERE p.code='admin.auth' ORDER BY r.code"""
        assert sql(db, audit).split("|")[2:] == ["SUPER_ADMIN"]
        pending = {"DS_INITIAL_ADMIN_ID": sql(db, "SELECT id FROM admin_users")}
        assert "ADMIN_LOGIN_CHECK_REQUIRED" in check("bootstrap", pending)
        assert "ADMIN_BOOTSTRAP_EXISTING" in check("bootstrap", {**pending, "ADMIN_PASSWORD": secrets.token_hex(20)})
        # Simulate an operator-chosen name and a disabled account. Neither the original
        # credentials nor a different configured employee may change the account or role.
        sql(db, """UPDATE admin_users SET display_name='历史工号',status='disabled';
                   UPDATE permissions SET name='手工补权' WHERE code='admin.auth'""")
        existing = """SELECT u.*,ur.role_id FROM admin_users u
            LEFT JOIN admin_user_roles ur ON ur.admin_user_id=u.id ORDER BY u.id,ur.role_id"""
        account_before, audit_before = sql(db, existing), sql(db, audit)
        changed = {"ADMIN_EMPLOYEE_NO": "other", "ADMIN_PASSWORD": secrets.token_hex(20)}
        assert "ADMIN_BOOTSTRAP_EXISTING" in check("bootstrap", changed)
        assert "ADMIN_BOOTSTRAP_EXISTING" in check("bootstrap", pending)
        assert sql(db, existing) == account_before and sql(db, audit) == audit_before
        # A missing binding is repaired even with an existing account and a manually named permission.
        remove_grant = """DELETE FROM role_permissions rp USING permissions p
            WHERE rp.permission_id=p.id AND p.code='admin.auth'"""
        sql(db, remove_grant)
        assert "ADMIN_BOOTSTRAP_EXISTING" in check("bootstrap")
        assert sql(db, existing) == account_before and sql(db, audit) == audit_before
        check("verify")
        check("verify", {"DS_NODE_ID": str(uuid.uuid4())}, fail=True)
        check("verify", {"DS_ROLE": "worker", "DS_NODE_ID": str(uuid.uuid4())})
        check("verify", {"ADMIN_CREDENTIAL_ENCRYPTION_KEY": identity("all")["ADMIN_CREDENTIAL_ENCRYPTION_KEY"]}, fail=True)
        old = next((work/"database/migrations").glob("V1__*.sql"))
        original = old.read_bytes()
        old.write_bytes(original + b"\n-- tampered\n")
        check("verify", fail=True)
        inventory()
        check("upgrade", fail=True)
        old.write_bytes(original)
        extra.write_text("CREATE TABLE migration_upgrade_test(v int);")
        inventory()
        check("verify", fail=True)
        check("bootstrap", fail=True)
        assert sql(db, "SELECT count(*) FROM dreamspace_schema_history") == str(expected)
        check("upgrade", {"DS_ROLE": "worker"}, fail=True)
        check("upgrade")
        assert sql(db, "SELECT count(*) FROM dreamspace_schema_history") == str(expected + 1)
        extra.unlink()
        inventory()
        check("verify", fail=True)
        unmanaged = "ds_unmanaged_" + secrets.token_hex(6)
        subprocess.run(["createdb", unmanaged], check=True)
        sql(unmanaged, "create table keep_me(id int); insert into keep_me values (1)")
        check("init", {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + unmanaged}, fail=True)
        assert sql(unmanaged, "select count(*) from keep_me") == "1"
        assert sql(unmanaged, "SELECT count(*) FROM pg_tables WHERE schemaname='public'") == "1"

        # Recreate a pre-fix empty installation in a separate disposable database.
        empty = "ds_empty_admin_" + secrets.token_hex(6)
        subprocess.run(["createdb", empty], check=True)
        target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + empty}
        check("init", target)
        sql(empty, "DELETE FROM admin_user_roles; DELETE FROM admin_users; " + remove_grant
            + "; DELETE FROM permissions WHERE code='admin.auth'")
        status = check("verify", target)
        assert "管理工号表为空" in status, status
        assert sql(empty, "SELECT count(*) FROM admin_users") == "0"
        assert sql(empty, "SELECT count(*) FROM permissions WHERE code='admin.auth'") == "0"
        check("bootstrap", {**target, "DS_NODE_ID": str(uuid.uuid4())}, fail=True)
        check("bootstrap", {**target, "DS_ROLE": "worker"}, fail=True)
        check("bootstrap", {**target, "ADMIN_PASSWORD": ""}, fail=True)
        sql(empty, """CREATE FUNCTION reject_admin_role() RETURNS trigger LANGUAGE plpgsql AS $$
                       BEGIN RAISE EXCEPTION 'injected rollback'; END$$;
                     CREATE TRIGGER reject_admin_role BEFORE INSERT ON admin_user_roles
                       FOR EACH ROW EXECUTE FUNCTION reject_admin_role()""")
        check("bootstrap", target, fail=True)
        assert sql(empty, "SELECT count(*) FROM admin_users") == "0"
        assert sql(empty, "SELECT count(*) FROM permissions WHERE code='admin.auth'") == "0"
        sql(empty, "DROP TRIGGER reject_admin_role ON admin_user_roles; DROP FUNCTION reject_admin_role()")
        assert "ADMIN_LOGIN_CHECK_REQUIRED" in check("bootstrap", {**target, "DS_ROLE": "admin"})
        assert "ADMIN_BOOTSTRAP_EXISTING" in check("bootstrap", target)
        assert sql(empty, "SELECT count(*) FROM admin_users") == "1"
        assert sql(empty, audit).split("|")[2:] == ["SUPER_ADMIN"]
        assert sql(empty, "SELECT count(*) FROM dreamspace_schema_history") == str(expected)
        print("PASS migration rollback, serialized account bootstrap, manual RBAC preservation, admin transaction recovery, key/role guard, drift, upgrade, downgrade refusal and unmanaged DB")


if __name__ == "__main__":
    test(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
