import hashlib
from pathlib import Path
import sys
import tempfile
import unittest
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import release_archive as gate


class ReleaseArchiveTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.TemporaryDirectory()
        self.addCleanup(self.root.cleanup)
        self.path = Path(self.root.name) / "candidate.zip"
        self.apk = b"synthetic APK bytes"
        self.sha = hashlib.sha256(self.apk).hexdigest()
        self.sums = f"{self.sha}  {gate.APK}\n"

    def archive(self, sums, extra=None, apk_name=gate.APK):
        with ZipFile(self.path, "w") as z:
            z.writestr(apk_name, self.apk)
            z.writestr(gate.SUMS, sums)
            if extra:
                z.writestr(extra, b"extra")
        return hashlib.sha256(self.path.read_bytes()).hexdigest()

    def test_archive_digest_and_manifest_match(self):
        expected = self.archive(self.sums)
        self.assertEqual((self.apk, self.sha), gate.verified_archive_apk(self.path, expected))
        with self.assertRaisesRegex(ValueError, "Archive digest mismatch"):
            gate.verified_archive_apk(self.path, "0" * 64)

    def test_unexpected_member_path(self):
        for kwargs in [{"extra": "unrelated"}, {"apk_name": "../" + gate.APK}]:
            with self.subTest(kwargs=kwargs):
                expected = self.archive(self.sums, **kwargs)
                with self.assertRaisesRegex(ValueError, "Unexpected or duplicate"):
                    gate.verified_archive_apk(self.path, expected)

    def test_member_hash_and_manifest_name(self):
        for invalid in [self.sums.replace(self.sha, "0" * 64), self.sums.replace(gate.APK, "unrelated.apk")]:
            expected = self.archive(invalid)
            with self.assertRaisesRegex(ValueError, "does not match"):
                gate.verified_archive_apk(self.path, expected)
