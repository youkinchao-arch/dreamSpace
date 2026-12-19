import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('migration_manifest', Path(__file__).resolve().parents[1] / 'create-migration-manifest.py')
manifest = importlib.util.module_from_spec(spec)
spec.loader.exec_module(manifest)


class MigrationManifestTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.directory = self.root / 'database/migrations'
        self.directory.mkdir(parents=True)

    def write(self, name, sql='select 1;'):
        (self.directory / name).write_text(sql)

    def test_duplicate_versions_are_rejected_before_manifest_creation(self):
        self.write('V19__pricing.sql')
        self.write('V19__request.sql')
        with self.assertRaisesRegex(SystemExit, 'V19'):
            manifest.collect(self.root)

    def test_numeric_sort_hash_and_archive_exclusion(self):
        self.write('V10__later.sql')
        self.write('V2__first.sql')
        archive = self.root / 'database/legacy-migrations'
        archive.mkdir()
        (archive / 'V2__duplicate.sql').write_text('select 1;')
        entries = manifest.collect(self.root)
        self.assertEqual([row['path'] for row in entries], ['database/migrations/V2__first.sql', 'database/migrations/V10__later.sql'])
        self.assertEqual(entries[0]['sha256'], manifest.sha256(self.directory / 'V2__first.sql'))

    def test_invalid_version_and_empty_file_are_rejected(self):
        for name, sql in [('V0__zero.sql', 'select 1;'), ('bad.sql', 'select 1;'), ('V1__empty.sql', '')]:
            with self.subTest(name=name):
                self.write(name, sql)
                with self.assertRaises(SystemExit):
                    manifest.collect(self.root)
                (self.directory / name).unlink()


if __name__ == '__main__':
    unittest.main()
