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
from build import BOOT, ROOT, jar_path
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
    pg = {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + db,
          "DATABASE_USERNAME": os.environ["PGUSER"], "DATABASE_PASSWORD": os.environ["PGPASSWORD"]}
    java = shutil.which("java")
    with tempfile.TemporaryDirectory() as folder:
        work = Path(folder)
        shutil.copytree(release / "database/migrations", work / "database/migrations")
        def inventory():
            subprocess.run([sys.executable, ROOT / "scripts/create-migration-manifest.py", "--root", work],
                           stdout=subprocess.DEVNULL, check=True)

        def check(mode, extra=None, *, fail=False, start=False):
            cmd = [java, "-Dloader.path=" + str(helper), "-Dloader.main=com.dreamspace.host.HostCheck",
                   "-cp", release / jar_path("generation-worker"), BOOT, mode]
            p = subprocess.Popen(cmd, cwd=work, env={**pg, **keys, **(extra or {})},
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            if start:
                return p
            text = p.communicate(timeout=90)[0]
            assert pg["DATABASE_PASSWORD"] not in text and keys["ADMIN_CREDENTIAL_ENCRYPTION_KEY"] not in text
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
        assert sql(db, "SELECT count(*) FROM dreamspace_schema_history") == "46"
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
        check("upgrade", {"DS_ROLE": "worker"}, fail=True)
        check("upgrade")
        assert sql(db, "SELECT count(*) FROM dreamspace_schema_history") == "47"
        extra.unlink()
        inventory()
        check("verify", fail=True)
        unmanaged = "ds_unmanaged_" + secrets.token_hex(6)
        subprocess.run(["createdb", unmanaged], check=True)
        sql(unmanaged, "create table keep_me(id int); insert into keep_me values (1)")
        check("init", {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:55493/" + unmanaged}, fail=True)
        assert sql(unmanaged, "select count(*) from keep_me") == "1"
        assert sql(unmanaged, "SELECT count(*) FROM pg_tables WHERE schemaname='public'") == "1"
        print("PASS migration rollback, serialized init, key/role guard, drift, upgrade, downgrade refusal and unmanaged DB")


if __name__ == "__main__":
    test(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
