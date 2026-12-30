"""Exercise schema safety with local *disposable* PostgreSQL databases and the release JDBC driver."""
from __future__ import annotations

import hashlib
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


def check_v52_upgrade(work, sql, inventory, check):
    # Only the disposable copy is changed. Keep the fixture at V51 even after later releases.
    migrations = work / "database/migrations"
    v52 = migrations / "V52__multi_ai_tag_models.sql"
    digest = hashlib.sha256(v52.read_bytes()).hexdigest()
    assert digest == "7c6c34150538db20039ea48bb5b6160568dc602daee03821204a2b53906da1b8"
    for path in sorted(migrations.glob("V*__*.sql")):
        if int(path.name[1:].split("__")[0]) > 51:
            path.rename(work / path.name)
    inventory()
    template = "ds_v51_" + secrets.token_hex(6)
    subprocess.run(["createdb", template], check=True)
    url = "jdbc:postgresql://127.0.0.1:55493/"
    check("init", {"DATABASE_URL": url + template})
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    old_ledger = "SELECT * FROM dreamspace_schema_history WHERE version <= 51 ORDER BY version"
    history = sql(template, ledger)
    (work / v52.name).rename(v52)
    inventory()

    for name, display in [(" " + "甲" * 123 + " ", "甲" * 123 + " 标签分析"),
                          ("乙" * 124, "乙" * 124), ("丙" * 128, "丙" * 128)]:
        db = "ds_v52_" + secrets.token_hex(6)
        subprocess.run(["createdb", "--template", template, db], check=True)
        target = {"DATABASE_URL": url + db}
        sql(db, f"""UPDATE ai_tag_model_config SET provider_name='{name}', provider_code='test',
            provider_model_id='fixture', protocol='custom', base_url='https://example.invalid',
            encrypted_api_key='test-only', timeout_ms=9000, max_retries=2, version=7, updated_by='fixture'
            WHERE id=1""")
        legacy = "SELECT * FROM ai_tag_model_config"
        before = sql(db, legacy)
        if len(name) == 128:
            # A failure after copying the longest name must roll the whole batch back to V51.
            failure = migrations / "V999__failure.sql"
            failure.write_text("SELECT 5/0;")
            inventory()
            assert "V999" in check("upgrade", target, fail=True)
            assert sql(db, ledger) == history and sql(db, legacy) == before
            assert sql(db, "SELECT to_regclass('public.ai_tag_model_configs') IS NULL") == "t"
            failure.unlink()
            inventory()
        check("upgrade", target)
        assert sql(db, old_ledger) == history
        assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=52") == f"{v52.name}|{digest}"
        assert sql(db, """SELECT m.display_name,m.model_code,m.status,(to_jsonb(c)-'id') <@ to_jsonb(m)
            FROM ai_tag_model_configs m CROSS JOIN ai_tag_model_config c""") == f"{display}|AI_TAG_DEFAULT|active|t"
        models = "SELECT * FROM ai_tag_model_configs ORDER BY id"
        after = sql(db, models), sql(db, ledger)
        check("upgrade", target)
        check("verify", target)
        assert (sql(db, models), sql(db, ledger)) == after and sql(db, legacy) == before
        assert sql(db, """SELECT enabled,(SELECT count(*) FROM generation_tasks),
            (SELECT count(*) FROM credit_transactions) FROM system_tag_analysis_settings""") == "f|0|0"
    print("PASS V51 to V52: 123/124/128 characters, original settings and ledger, rollback, retry, idempotence")
    return db


def check_v53_upgrade(work, sql, inventory, check, db):
    # Continue from a populated V52 fixture. Newer files are still outside the manifest.
    migrations = work / "database/migrations"
    v53 = migrations / "V53__account_rewards.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    before = sql(db, ledger)
    sql(db, """WITH owner AS (INSERT INTO users(email,password_hash) VALUES('legacy@example.test','fixture') RETURNING id)
        INSERT INTO credit_accounts(user_id,available_points) SELECT id,70 FROM owner;
        INSERT INTO credit_transactions(user_id,type,points,idempotency_key)
        SELECT id,'recharge',70,'fixture-recharge' FROM users WHERE email='legacy@example.test';
        INSERT INTO credit_grants(user_id,granted_points,source,source_transaction_id)
        SELECT user_id,points,'admin_recharge',id FROM credit_transactions WHERE idempotency_key='fixture-recharge'""")
    tables = ["users", "credit_accounts", "credit_grants", "credit_transactions", "ai_tag_model_configs"]
    def business():
        return [sql(db, "SELECT * FROM " + name + " ORDER BY 1") for name in tables]
    original = business()
    (work / v53.name).rename(v53)
    failure = migrations / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert sql(db, ledger) == before and business() == original
    assert sql(db, "SELECT to_regclass('public.credit_rewards') IS NULL") == "t"
    failure.unlink()
    inventory()
    check("upgrade", target)
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version <= 52 ORDER BY version") == before
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=53") == (
        v53.name + "|" + hashlib.sha256(v53.read_bytes()).hexdigest())
    assert sql(db, """SELECT checkin_points,invite_points,revision,(SELECT count(*) FROM credit_rewards),
        (SELECT count(*) FROM reward_setting_audits),(SELECT count(*) FROM invitation_codes)
        FROM system_reward_settings""") == "20|50|1|0|0|0"
    current = sql(db, ledger)
    sql(db, "UPDATE system_reward_settings SET checkin_points=0,invite_points=100000,revision=2")
    check("upgrade", target)
    check("verify", target)
    assert sql(db, "SELECT checkin_points,invite_points,revision FROM system_reward_settings") == "0|100000|2"
    v53.rename(work / v53.name)
    inventory()
    check("verify", target, fail=True)
    check("upgrade", target, fail=True)
    assert sql(db, ledger) == current and business() == original
    (work / v53.name).rename(v53)
    inventory()
    print("PASS V52 to V53: legacy balances, settings, failure rollback, retry, idempotence and downgrade refusal")


def check_wechat_initial(db, sql):
    assert sql(db, """SELECT indisvalid AND NOT indisunique AND indpred IS NOT NULL
        FROM pg_index WHERE indexrelid='public.wechat_account_lookup'::regclass
        AND indrelid='public.user_auth_identities'::regclass""") == "t"
    assert sql(db, """SELECT enabled, revision, website_app_id='', website_secret_encrypted IS NULL,
        service_app_id='', service_secret_encrypted IS NULL, (SELECT count(*) FROM wechat_login_setting_audits)
        FROM system_wechat_login_settings""") == "f|1|t|t|t|t|0"


def check_v54_upgrade(work, sql, inventory, check, db):
    # Keep V53 accounts, linked identities and the non-default reward configuration intact.
    v54 = work / "database/migrations/V54__wechat_login.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    sql(db, """INSERT INTO user_auth_identities(user_id,provider,provider_subject)
        SELECT id,'fixture','saved-identity' FROM users WHERE email='legacy@example.test'""")
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    history = sql(db, ledger)
    def legacy():
        return [sql(db, "SELECT * FROM " + name + " ORDER BY 1") for name in
                ("users", "user_auth_identities", "credit_accounts", "credit_grants",
                 "credit_transactions", "system_reward_settings", "ai_tag_model_configs")]
    before = legacy()
    (work / v54.name).rename(v54)
    failure = v54.parent / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert sql(db, ledger) == history and legacy() == before
    assert sql(db, """SELECT to_regclass('public.system_wechat_login_settings') IS NULL
        AND to_regclass('public.wechat_login_setting_audits') IS NULL
        AND to_regclass('public.wechat_account_lookup') IS NULL""") == "t"
    failure.unlink()
    inventory()
    check("upgrade", target)
    check_wechat_initial(db, sql)
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version<=53 ORDER BY version") == history
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=54") == (
        v54.name + "|" + hashlib.sha256(v54.read_bytes()).hexdigest())
    assert legacy() == before
    sql(db, """UPDATE system_wechat_login_settings SET website_app_id='wx1111111111111111',
        website_secret_encrypted='test-only',revision=2;
        INSERT INTO wechat_login_setting_audits
            (revision,changed_by,before_enabled,after_enabled,website_changed,service_changed)
        VALUES (2,'fixture',false,false,true,false)""")
    def snapshot():
        return [sql(db, ledger), sql(db, "SELECT * FROM system_wechat_login_settings"),
                sql(db, "SELECT * FROM wechat_login_setting_audits")] + legacy()
    after = snapshot()
    check("upgrade", target)
    check("verify", target)
    assert snapshot() == after
    v54.rename(work / v54.name)
    inventory()
    check("verify", target, fail=True)
    check("upgrade", target, fail=True)
    assert snapshot() == after
    (work / v54.name).rename(v54)
    inventory()
    print("PASS V53 to V54: login off by default, identities, balances, reward settings, rollback, retry and downgrade refusal")


def check_identity_schema(db, sql):
    assert sql(db, """SELECT count(*) FROM information_schema.columns
        WHERE table_schema='public' AND table_name='users'
        AND column_name IN ('email','password_hash') AND is_nullable='YES'""") == "2"
    assert sql(db, """SELECT count(*) FROM pg_constraint
        WHERE conrelid='public.users'::regclass AND conname='users_email_credentials_ck' AND convalidated""") == "1"
    assert sql(db, "SELECT count(*) FROM user_identity_audits") == "0"
    assert sql(db, """SELECT indisvalid FROM pg_index
        WHERE indexrelid='public.user_identity_audits_user_idx'::regclass""") == "t"


def check_v55_upgrade(work, sql, inventory, check, db):
    v55 = work / "database/migrations/V55__optional_email_login_identities.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    sql(db, """INSERT INTO user_auth_identities(user_id,provider,provider_subject)
        SELECT id,'wechat_open','wx1111111111111111:legacy' FROM users WHERE email='legacy@example.test'""")
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    history = sql(db, ledger)

    def accounts():
        return [sql(db, "SELECT * FROM " + name + " ORDER BY 1") for name in
                ("users", "user_auth_identities", "credit_accounts", "credit_transactions", "credit_grants",
                 "system_reward_settings", "system_wechat_login_settings", "wechat_login_setting_audits")]

    before = accounts()
    (work / v55.name).rename(v55)
    failure = v55.parent / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert sql(db, ledger) == history and accounts() == before
    assert sql(db, "SELECT to_regclass('public.user_identity_audits') IS NULL") == "t"
    assert sql(db, """SELECT count(*) FROM pg_attribute WHERE attrelid='users'::regclass
        AND attname IN ('email','password_hash') AND attnotnull""") == "2"
    failure.unlink()
    inventory()
    check("upgrade", target)
    check_identity_schema(db, sql)
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version<=54 ORDER BY version") == history
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=55") == (
        v55.name + "|" + hashlib.sha256(v55.read_bytes()).hexdigest())
    assert accounts() == before
    # Both old and new credential rules are checked by PostgreSQL itself.
    sql(db, """DO $$ BEGIN
        BEGIN
            INSERT INTO users(email) VALUES ('incomplete@example.test');
            RAISE EXCEPTION 'email without password accepted';
        EXCEPTION WHEN check_violation THEN NULL; END;
        BEGIN
            INSERT INTO users(password_hash) VALUES ('fixture');
            RAISE EXCEPTION 'password without email accepted';
        EXCEPTION WHEN check_violation THEN NULL; END;
        BEGIN
            INSERT INTO users(email,password_hash) VALUES ('LEGACY@example.test','fixture');
            RAISE EXCEPTION 'case-insensitive uniqueness lost';
        EXCEPTION WHEN unique_violation THEN NULL; END;
    END $$;
    WITH external_accounts AS (
        INSERT INTO users(email,password_hash) VALUES (NULL,NULL),(NULL,NULL) RETURNING id
    ), identities AS (
        INSERT INTO user_auth_identities(user_id,provider,provider_subject)
        SELECT id,'wechat_open','wx1111111111111111:'||id FROM external_accounts RETURNING user_id
    ) INSERT INTO user_identity_audits(user_id,method,action) SELECT user_id,'wechat','register' FROM identities""")
    assert sql(db, "SELECT count(*) FROM user_identity_audits") == "2"

    def snapshot():
        return [sql(db, ledger), sql(db, "SELECT * FROM user_identity_audits ORDER BY id")] + accounts()

    saved = snapshot()
    check("upgrade", target)
    check("verify", target)
    assert snapshot() == saved
    v55.rename(work / v55.name)
    inventory()
    check("verify", target, fail=True)
    check("upgrade", target, fail=True)
    assert snapshot() == saved
    (work / v55.name).rename(v55)
    inventory()
    print("PASS V54 to V55: existing WeChat accounts and ledger, nullable pairs, uniqueness, rollback, retry and downgrade refusal")


def check_v56_upgrade(work, sql, inventory, check, db):
    v56 = work / "database/migrations/V56__generation_tag_analysis.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    history = sql(db, ledger)

    def preserved():
        return [sql(db, "SELECT * FROM " + table + " ORDER BY 1") for table in
                ("ai_tag_model_configs", "system_tag_analysis_settings", "inspiration_tags",
                 "generation_task_tags", "generation_tasks", "credit_accounts", "credit_transactions")]

    before = preserved()
    (work / v56.name).rename(v56)
    failure = v56.parent / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert sql(db, ledger) == history and preserved() == before
    assert sql(db, "SELECT to_regclass('public.generation_tag_analyses') IS NULL") == "t"
    failure.unlink()
    inventory()
    check("upgrade", target)
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version<=55 ORDER BY version") == history
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=56") == (
        v56.name + "|" + hashlib.sha256(v56.read_bytes()).hexdigest())
    assert sql(db, "SELECT count(*) FROM generation_tag_analyses") == "0" and preserved() == before
    upgraded = sql(db, ledger)
    check("upgrade", target)
    assert sql(db, ledger) == upgraded and preserved() == before
    sql(db, "ALTER INDEX generation_tag_analyses_due_idx RENAME TO missing_test_index")
    assert "V56" in check("verify", target, fail=True)
    sql(db, "ALTER INDEX missing_test_index RENAME TO generation_tag_analyses_due_idx")
    check("verify", target)
    v56.rename(work / v56.name)
    inventory()
    check("verify", target, fail=True)
    (work / v56.name).rename(v56)
    inventory()
    print("PASS V55 to V56: preserved configuration and ledger, no backfill, rollback, retry, drift and downgrade refusal")


def check_v57_upgrade(work, sql, inventory, check, db):
    v57 = work / "database/migrations/V57__tag_analysis_responses_protocol.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    history = sql(db, ledger)
    tables = ("ai_tag_model_configs", "ai_tag_model_config")
    constraints = """SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint
        WHERE conname IN ('ai_tag_model_config_protocol_check','ai_tag_model_configs_protocol_check')
        ORDER BY conname"""

    def preserved():
        return [sql(db, "SELECT * FROM " + table + " ORDER BY 1") for table in tables + (
            "system_tag_analysis_settings", "generation_tag_analyses", "generation_tasks",
            "ai_tag_model_configs_audits", "credit_accounts", "credit_transactions")]

    before = preserved()
    old = sql(db, constraints)
    assert "openai_responses" not in old
    (work / v57.name).rename(v57)
    failure = v57.parent / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert sql(db, ledger) == history and sql(db, constraints) == old and preserved() == before
    failure.unlink()
    inventory()
    check("upgrade", target)
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version<=56 ORDER BY version") == history
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=57") == (
        v57.name + "|" + hashlib.sha256(v57.read_bytes()).hexdigest())
    assert sql(db, constraints).count("openai_responses") == 2 and preserved() == before
    upgraded = sql(db, ledger)
    check("upgrade", target)
    assert sql(db, ledger) == upgraded and preserved() == before
    for table in tables:
        sql(db, f"""BEGIN;
            UPDATE {table} SET protocol='openai_responses';
            UPDATE {table} SET protocol='openai_chat';
            UPDATE {table} SET protocol='custom';
            DO $$ BEGIN
              UPDATE {table} SET protocol='unknown';
              RAISE EXCEPTION 'unknown protocol was accepted';
            EXCEPTION WHEN check_violation THEN NULL; END $$;
            ROLLBACK;""")
        name = table + "_protocol_check"
        sql(db, f"ALTER TABLE {table} RENAME CONSTRAINT {name} TO saved_check")
        for predicate in ("protocol IN ('openai_chat','custom')",
                          "protocol IN ('openai_chat','openai_responses','custom') OR true"):
            sql(db, f"ALTER TABLE {table} ADD CONSTRAINT {name} CHECK ({predicate})")
            assert "V57" in check("verify", target, fail=True)
            sql(db, f"ALTER TABLE {table} DROP CONSTRAINT {name}")
        sql(db, f"ALTER TABLE {table} RENAME CONSTRAINT saved_check TO {name}")
    check("verify", target)
    v57.rename(work / v57.name)
    inventory()
    check("verify", target, fail=True)
    (work / v57.name).rename(v57)
    inventory()
    assert sql(db, ledger) == upgraded and preserved() == before
    print("PASS V56 to V57: protocol checks, rollback, retry, preservation, drift, idempotence and downgrade refusal")


def check_v58_upgrade(work, sql, inventory, check, db):
    v58 = work / "database/migrations/V58__artwork_analysis_title.sql"
    target = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db}
    ledger = "SELECT * FROM dreamspace_schema_history ORDER BY version"
    history = sql(db, ledger)
    # A completed V57 result must stay completed with no generated title or requeue.
    task = uuid.uuid4()
    sql(db, f"""INSERT INTO generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status)
        SELECT '{task}',id,'before-v58','lake','1:1','1K',1,'succeeded' FROM users LIMIT 1;
        INSERT INTO generation_tag_analyses(task_id,settings_version,status,attempts,tags)
        VALUES ('{task}',1,'succeeded',1,ARRAY['lake','night','stars'])""")

    def preserved():
        rows = sql(db, "SELECT to_jsonb(a)-'title' FROM generation_tag_analyses a ORDER BY task_id")
        return rows, [sql(db, "SELECT * FROM " + table + " ORDER BY 1") for table in (
            "ai_tag_model_configs", "system_tag_analysis_settings", "generation_tasks",
            "inspiration_items", "credit_accounts", "credit_transactions")]

    before = preserved()
    column = """SELECT character_maximum_length,is_nullable FROM information_schema.columns
        WHERE table_schema='public' AND table_name='generation_tag_analyses' AND column_name='title'"""
    (work / v58.name).rename(v58)
    failure = v58.parent / "V999__failure.sql"
    failure.write_text("SELECT 1/0;")
    inventory()
    assert "V999" in check("upgrade", target, fail=True)
    assert not sql(db, column) and sql(db, ledger) == history and preserved() == before
    failure.unlink()
    inventory()
    check("upgrade", target)
    assert sql(db, column) == "15|YES" and preserved() == before
    assert sql(db, "SELECT * FROM dreamspace_schema_history WHERE version<=57 ORDER BY version") == history
    assert sql(db, "SELECT filename,sha256 FROM dreamspace_schema_history WHERE version=58") == (
        v58.name + "|" + hashlib.sha256(v58.read_bytes()).hexdigest())
    assert sql(db, "SELECT count(*) FROM generation_tag_analyses WHERE title IS NOT NULL") == "0"
    upgraded = sql(db, ledger)
    sql(db, f"""UPDATE generation_tag_analyses SET title=repeat('湖',15) WHERE task_id='{task}';
        DO $$ BEGIN
          BEGIN
            UPDATE generation_tag_analyses SET title=repeat('湖',16);
            RAISE EXCEPTION 'overlong title accepted';
          EXCEPTION WHEN string_data_right_truncation THEN NULL; END;
          BEGIN
            UPDATE generation_tag_analyses SET status='failed',tags='{{}}';
            RAISE EXCEPTION 'failed analysis retained a title';
          EXCEPTION WHEN check_violation THEN NULL; END;
        END $$""")
    check("upgrade", target)
    assert sql(db, "SELECT title FROM generation_tag_analyses") == "湖"*15
    assert sql(db, ledger) == upgraded and preserved() == before
    sql(db, "ALTER TABLE generation_tag_analyses ALTER COLUMN title TYPE varchar(16)")
    assert "V58" in check("verify", target, fail=True)
    sql(db, "ALTER TABLE generation_tag_analyses ALTER COLUMN title TYPE varchar(15)")
    sql(db, "ALTER TABLE generation_tag_analyses RENAME CONSTRAINT generation_tag_analyses_title_check TO saved_title")
    assert "V58" in check("verify", target, fail=True)
    sql(db, """ALTER TABLE generation_tag_analyses ADD CONSTRAINT generation_tag_analyses_title_check
          CHECK (title IS NULL OR btrim(title) <> '')""")
    assert "V58" in check("verify", target, fail=True)
    sql(db, "ALTER TABLE generation_tag_analyses DROP CONSTRAINT generation_tag_analyses_title_check")
    sql(db, "ALTER TABLE generation_tag_analyses RENAME CONSTRAINT saved_title TO generation_tag_analyses_title_check")
    check("verify", target)
    v58.rename(work / v58.name)
    inventory()
    check("verify", target, fail=True)
    (work / v58.name).rename(v58)
    inventory()
    assert sql(db, ledger) == upgraded and preserved() == before
    print("PASS V57 to V58: preserved analyses, title bounds, rollback, retry, drift and downgrade refusal")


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
        assert sql(db, """SELECT count(*) FROM ai_tag_model_configs WHERE model_code='AI_TAG_DEFAULT'
            AND display_name='AI 标签分析' AND status='disabled'""") == "1"
        assert sql(db, "SELECT count(*) FROM system_tag_analysis_settings WHERE id=1 AND enabled=false") == "1"
        assert sql(db, "SELECT count(*) FROM generation_tag_analyses") == "0"
        assert sql(db, "SELECT to_regclass('public.generation_tag_analyses_due_idx') IS NOT NULL") == "t"
        assert sql(db, "SELECT checkin_points,invite_points,revision FROM system_reward_settings") == "20|50|1"
        check_wechat_initial(db, sql)
        check_identity_schema(db, sql)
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
        v52_db = check_v52_upgrade(work, sql, inventory, check)
        check_v53_upgrade(work, sql, inventory, check, v52_db)
        check_v54_upgrade(work, sql, inventory, check, v52_db)
        check_v55_upgrade(work, sql, inventory, check, v52_db)
        check_v56_upgrade(work, sql, inventory, check, v52_db)
        check_v57_upgrade(work, sql, inventory, check, v52_db)
        check_v58_upgrade(work, sql, inventory, check, v52_db)


if __name__ == "__main__":
    test(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
