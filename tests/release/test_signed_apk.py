import hashlib
import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "verify-signed-apk.py"
SPEC = importlib.util.spec_from_file_location("verify_signed_apk", SCRIPT)
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)


class SignedApkGateTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.apk = Path(self.directory.name) / "candidate.apk"
        self.apk.write_bytes(b"fixture only; Android CLI mocked")
        self.sha = hashlib.sha256(self.apk.read_bytes()).hexdigest()
        self.cert = "a" * 64
        self.package = "com.alroy.beatdrop.preview"
        self.version = "100123"
        self.signer = f"Signer #1 certificate SHA-256 digest: {self.cert}"
        self.summary = f"{self.package} {self.version} 1.0-preview"

    def verify(self):
        return verifier.verify(self.apk, self.sha, self.cert, self.package, self.version)

    def test_matching_expected_identity(self):
        with patch.object(verifier, "tool_output", side_effect=[self.signer, self.summary]) as sdk:
            self.assertEqual(self.sha, self.verify())
            self.assertEqual(["apksigner", "verify", "-Werr", "--print-certs"], sdk.call_args_list[0].args[0][:-1])

    def test_changed_file_rejected_before_tools(self):
        self.apk.write_bytes(b"changed")
        with patch.object(verifier, "tool_output") as sdk:
            with self.assertRaisesRegex(ValueError, "file SHA-256 mismatch"):
                self.verify()
            sdk.assert_not_called()

    def test_wrong_extra_or_unrecognized_signer(self):
        for observed in [self.signer.replace(self.cert, "b" * 64),
                         self.signer + f"\nSigner #2 certificate SHA-256 digest: {self.cert}",
                         self.signer[:-1]]:
            with self.subTest(observed=observed):
                with patch.object(verifier, "tool_output", return_value=observed):
                    with self.assertRaisesRegex(ValueError, "signer|certificate"):
                        self.verify()

    def test_wrong_package_or_version(self):
        for observed in [self.summary.replace(".preview", ""), self.summary.replace(self.version, "100122")]:
            with self.subTest(observed=observed):
                with patch.object(verifier, "tool_output", side_effect=[self.signer, observed]):
                    with self.assertRaisesRegex(ValueError, "package or version"):
                        self.verify()

    def test_failed_signature_tool_does_not_use_its_output(self):
        with patch.object(verifier.subprocess, "run", side_effect=subprocess.CalledProcessError(
            1, "apksigner", output=self.signer
        )):
            with self.assertRaisesRegex(ValueError, "apksigner could not verify"):
                self.verify()
