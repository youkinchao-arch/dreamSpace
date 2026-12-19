import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("policy", Path(__file__).resolve().parents[1] / "check-source.py")
policy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(policy)


class SourcePolicyTest(unittest.TestCase):
    def test_gallery_integrity_and_document_links(self):
        manifest = b'{"items":[{"file":"a.webp","sha256":"digest"}]}'
        self.assertFalse(policy.check_gallery(manifest, {policy.GALLERY + "a.webp": "digest"}))
        for invalid in ({}, {policy.GALLERY + "a.webp": "changed"}, {"b.webp": "digest"}):
            self.assertTrue(policy.check_gallery(manifest, invalid))
        self.assertTrue(policy.check_gallery(b"{}", {}))
        md = b"[doc](../a.md#test) [web](https://example.invalid) [section](#here)"
        self.assertEqual(list(policy.local_links("docs/guide/help.md", md)), ["docs/a.md"])

    def test_scope_and_credentials(self):
        for path in (".env", ".runtime/db.dump", "dump.rdb", "nohup.out", "apps/user-web/.test-dist/a.js",
                     "services/generation-worker/src/test/java/example/LiveImageReplayTest.java",
                     "apps/user-web/dist.rollback/assets/test.js", "apps/user-web/public/demo-user/index.html",
                     "apps/user-web/src/../../test.js", "docs/product/evidence/user.png", "database/dev/seed.sql",
                     "deploy/.env", "scripts/__pycache__/tmp.py", "services/a/target/app.jar", "private.key"):
            self.assertFalse(policy.allowed(path), path)
        for path in ("apps/user-web/src/App.vue", ".env.example", "scripts/start.sh",
                     "services/shared-kernel/src/main/java/com/dreamspace/shared/Example.java"):
            self.assertTrue(policy.allowed(path), path)
        for data in (b"ghp_" + b"x" * 40, b"-----BEGIN " + b"PRIVATE KEY-----",
                     b"redis://" + b"test:private@localhost", b"\x00", b"\xff"):
            self.assertTrue(policy.findings("README.md", "100644", data))
        self.assertTrue(policy.findings(".env.example", "100644", b"ADMIN_PASSWORD=x"))
        self.assertTrue(policy.findings("README.md", "120000", b"link"))
        self.assertFalse(policy.findings("README.md", "100644", b"ok"))

    def test_scans_staged_bytes_even_when_worktree_was_fixed(self):
        original = policy.ROOT
        self.addCleanup(setattr, policy, "ROOT", original)
        with tempfile.TemporaryDirectory() as tmp:
            policy.ROOT = root = Path(tmp)
            subprocess.run(["git", "init", "--quiet", tmp], check=True)
            path = root / "README.md"
            path.write_bytes(b"ghp_" + b"a" * 40)
            subprocess.run(["git", "add", "README.md"], cwd=tmp, check=True)
            path.write_bytes(b"clean now")
            entry, = policy.index_entries()
            issues = policy.findings(*entry)
            self.assertIn("token", str(issues))
            self.assertNotIn("a" * 40, str(issues))
