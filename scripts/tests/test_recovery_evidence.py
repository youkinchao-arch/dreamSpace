"""Exercise evidence publication with stub PostgreSQL commands; no database access."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'verify-postgres-backup.sh'

class RecoveryEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.bin = self.root / 'bin'
        self.bin.mkdir()
        self.archive = self.root / 'dreamspace_dev-20261002T010203Z.dump'
        self.archive.write_bytes(b'stub archive')
        self.sha = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        Path(str(self.archive) + '.sha256').write_text(f'{self.sha}  {self.archive.name}\n')
        self.env = dict(os.environ, PATH=f'{self.bin}:{os.environ["PATH"]}',
                        PGDATABASE='dreamspace_dev', RESTORE_TEST_DATABASE='dreamspace_restore_test')
        self.env.pop('PGPASSWORD', None)
        for name in ('createdb', 'dropdb', 'pg_restore'):
            self.stub(name, f'printf "%s\\n" {name} >> "{self.root / "calls"}"\n')
        self.stub('psql', 'printf "237,526,237,237\\n"\n')

    def stub(self, name, body):
        file = self.bin / name
        file.write_text('#!/bin/sh\n' + body)
        file.chmod(0o700)

    def run_script(self):
        return subprocess.run(['bash', str(SCRIPT), str(self.archive)], env=self.env,
                              capture_output=True, text=True)

    def test_success_atomic_private_evidence(self):
        result = self.run_script()
        self.assertEqual(result.returncode, 0, result.stderr)
        evidence = self.root / 'recovery-drill.properties'
        fields = dict(line.split('=', 1) for line in evidence.read_text().splitlines())
        self.assertEqual(fields['status'], 'passed')
        self.assertEqual(fields['archive_sha256'], self.sha)
        self.assertEqual(fields['restored_generation_tasks'], '237')
        self.assertEqual(evidence.stat().st_mode & 0o777, 0o600)
        self.assertEqual(list(self.root.glob('.recovery-drill.*')), [])
        self.assertIn('dropdb', (self.root / 'calls').read_text())

    def test_count_mismatch_does_not_publish(self):
        self.stub('psql', 'case "$*" in *--dbname=dreamspace_dev*) echo 237,526,237,237;; *) echo 208,468,208,208;; esac\n')
        result = self.run_script()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('237,526,237,237', result.stderr)
        self.assertNotIn('unbound variable', result.stderr)
        self.assertFalse((self.root / 'recovery-drill.properties').exists())
        self.assertIn('dropdb', (self.root / 'calls').read_text())

    def test_restore_failure_preserves_last_success(self):
        evidence = self.root / 'recovery-drill.properties'
        evidence.write_text('previous success')
        self.stub('pg_restore', 'exit 1\n')
        self.assertNotEqual(self.run_script().returncode, 0)
        self.assertEqual(evidence.read_text(), 'previous success')
        self.assertIn('dropdb', (self.root / 'calls').read_text())

    def test_changed_archive_cannot_publish_success(self):
        self.stub('pg_restore', f'echo changed >> "{self.archive}"\n')
        self.assertNotEqual(self.run_script().returncode, 0)
        self.assertFalse((self.root / 'recovery-drill.properties').exists())

if __name__ == '__main__':
    unittest.main()
