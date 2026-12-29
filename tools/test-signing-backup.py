#!/usr/bin/env python3
import hashlib
import importlib.util
import pathlib
import secrets
import subprocess
import tempfile
import unittest
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('backup', ROOT / 'tools/save-signing-backup.py')
backup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(backup)

class BackupTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.source = pathlib.Path(cls.temp.name) / 'source'
        cls.source.mkdir()
        (cls.source / 'key-password').write_text(secrets.token_hex(24) + '\n')
        subprocess.run(['keytool', '-genkeypair', '-keystore', str(cls.source / 'readaloud.p12'),
            '-storetype', 'PKCS12', '-storepass:file', str(cls.source / 'key-password'),
            '-keypass:file', str(cls.source / 'key-password'), '-alias', 'readaloud',
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '2', '-dname', 'CN=Disposable backup test'],
            check=True, capture_output=True)
        cert = subprocess.check_output(['keytool', '-exportcert', '-keystore', str(cls.source / 'readaloud.p12'),
            '-storepass:file', str(cls.source / 'key-password'), '-alias', 'readaloud'])
        (cls.source / 'certificate-sha256').write_text(hashlib.sha256(cert).hexdigest() + '\n')

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def test_backup_round_trip_and_repeat_preserve_original_key(self):
        with tempfile.TemporaryDirectory() as out:
            originals = {n: (self.source / n).read_bytes() for n in backup.NAMES}
            first = backup.save_backup(self.source, out)
            original_archive = first.read_bytes()
            with zipfile.ZipFile(first) as archive:
                for name, data in originals.items():
                    self.assertEqual(archive.read(name), data)
            second = backup.save_backup(self.source, out)
            self.assertEqual(first, second)
            self.assertEqual(original_archive, second.read_bytes())
            for name, data in originals.items():
                self.assertEqual((self.source / name).read_bytes(), data)

    def test_existing_different_backup_is_preserved(self):
        with tempfile.TemporaryDirectory() as out:
            existing = pathlib.Path(out) / 'FW-ReadAloud-Signing-Backup.zip'
            existing.write_bytes(b'Existing unrelated backup')
            saved = backup.save_backup(self.source, out)
            self.assertNotEqual(saved, existing)
            self.assertEqual(existing.read_bytes(), b'Existing unrelated backup')

    def test_missing_key_stops_without_creating_a_backup(self):
        with tempfile.TemporaryDirectory() as out:
            with self.assertRaises(ValueError):
                backup.save_backup(pathlib.Path(out) / 'missing', pathlib.Path(out) / 'destination')
            self.assertFalse((pathlib.Path(out) / 'destination').exists())

    def test_mismatched_certificate_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            source = pathlib.Path(temp) / 'source'
            source.mkdir()
            for name in backup.NAMES:
                (source / name).write_bytes((self.source / name).read_bytes())
            (source / 'certificate-sha256').write_text('0' * 64)
            with self.assertRaises(ValueError):
                backup.save_backup(source, pathlib.Path(temp) / 'destination')

    def test_setup_contains_no_apk_downloader_or_installer_launch(self):
        source = (ROOT / 'tools/setup-termux.sh').read_text()
        self.assertNotIn('termux-open', source)
        self.assertNotIn('gh release download', source)
        self.assertNotIn('application/vnd.android.package-archive', source)

if __name__ == '__main__':
    unittest.main()
