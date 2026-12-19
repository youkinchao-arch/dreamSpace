"""Exercise the scheduled backup wrapper without a database or file deletion."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'backup-postgres-job.sh'


class BackupJobTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        (self.root / 'scripts').mkdir()
        (self.root / '.runtime' / 'backups').mkdir(parents=True)
        self.calls = self.root / 'calls'
        for name in ('backup-postgres.sh', 'backup-postgres-status.sh', 'prune-postgres-backups.sh'):
            mode = ''
            if name.startswith('prune'):
                mode = 'printf "prune:%s\\n" "$*" >> "' + str(self.calls) + '"\n'
            else:
                mode = 'printf "%s\\n" "' + name + '" >> "' + str(self.calls) + '"\n'
            file = self.root / 'scripts' / name
            file.write_text('#!/bin/sh\nset -eu\n' + mode)
            file.chmod(0o700)

    def run_job(self, **extra):
        env = dict(os.environ,
                   BACKUP_JOB_ROOT=str(self.root),
                   BACKUP_JOB_LOCK_DIR=str(self.root / '.lock'),
                   BACKUP_JOB_LOG_DIR=str(self.root / 'logs'))
        env.update(extra)
        return subprocess.run(['bash', str(SCRIPT)], env=env, capture_output=True, text=True)

    def test_default_is_serial_and_dry_run(self):
        result = self.run_job()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.calls.read_text().splitlines(), [
            'backup-postgres.sh', 'backup-postgres-status.sh', 'prune:--dry-run'])
        logs = list((self.root / 'logs').glob('*.log'))
        self.assertEqual(len(logs), 1)
        self.assertIn('清理模式：dry-run', logs[0].read_text())
        self.assertFalse((self.root / '.lock').exists())
        self.assertEqual(logs[0].stat().st_mode & 0o777, 0o600)

    def test_failed_backup_stops_before_cleanup(self):
        backup = self.root / 'scripts' / 'backup-postgres.sh'
        backup.write_text('#!/bin/sh\nprintf "backup\n" >> "' + str(self.calls) + '"\nexit 1\n')
        backup.chmod(0o700)
        result = self.run_job()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.calls.read_text().splitlines(), ['backup'])

    def test_apply_requires_explicit_mode(self):
        result = self.run_job(BACKUP_PRUNE_MODE='apply')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.calls.read_text().splitlines()[-1], 'prune:--apply')

    def test_existing_lock_refuses_duplicate_job(self):
        (self.root / '.lock').mkdir()
        result = self.run_job()
        self.assertEqual(result.returncode, 3)
        self.assertIn('拒绝并发执行', result.stderr)
        self.assertFalse(self.calls.exists())

    def test_invalid_mode_is_rejected_before_scripts(self):
        result = self.run_job(BACKUP_PRUNE_MODE='delete')
        self.assertEqual(result.returncode, 2)
        self.assertIn('只能是 dry-run 或 apply', result.stderr)
        self.assertFalse(self.calls.exists())


if __name__ == '__main__':
    unittest.main()
