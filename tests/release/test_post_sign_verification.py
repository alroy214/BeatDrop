import hashlib
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import release_post_sign_verification as gate


def fixture(**entries):
    stream = io.BytesIO()
    with ZipFile(stream, "w") as apk:
        for name, data in entries.items():
            apk.writestr(name, data)
    return stream.getvalue()


class PostSignVerificationTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.path = Path(root.name) / "signed.apk"
        self.plan = dict(package="com.alroy.beatdrop.preview", version_code=100289,
                         archive_sha256="a" * 64, official_cert_sha256="b" * 64)
        self.report = dict(self.plan, result="candidate-verified-only", signing_enabled=False)
        self.payload = {"AndroidManifest.xml": b"test manifest", "classes.dex": b"test code",
                        "META-INF/services/example.Service": b"configuration"}
        self.candidate = fixture(**self.payload, **{"META-INF/CERT.SF": b"old signing metadata"})

    def verify(self, report=None):
        digest = hashlib.sha256(self.path.read_bytes()).hexdigest()
        return gate.validate_handoff(self.plan, {}, {}, "candidate.zip", current_main_sha="1" * 40,
                                     preflight_report=self.report if report is None else report,
                                     signed_apk=self.path, signed_sha256=digest)

    @patch.object(gate.subprocess, "run")
    @patch.object(gate, "verified_archive_apk")
    @patch.object(gate, "preflight")
    def test_rechecks_gate_and_official_identity_then_returns_disabled_audit(self, preflight, archive, verify):
        preflight.return_value = self.report
        archive.return_value = (self.candidate, "a" * 64)
        self.path.write_bytes(fixture(**self.payload, **{"META-INF/OFFICIAL.RSA": b"new signing metadata"}))
        result = self.verify()
        self.assertFalse(result["publication_enabled"])
        self.assertEqual("preview", result["channel"])
        self.assertEqual("1" * 40, preflight.call_args.kwargs["current_main_sha"])
        command = verify.call_args.args[0]
        self.assertEqual("verify-signed-apk.py", Path(command[1]).name)
        self.assertEqual(["--sha256", result["signed_apk_sha256"], "--certificate-sha256", "b" * 64,
                          "--package", self.plan["package"], "--version-code", "100289"], command[3:])

    @patch.object(gate.subprocess, "run")
    @patch.object(gate, "verified_archive_apk")
    @patch.object(gate, "preflight")
    def test_rejects_stale_receipt_and_changed_payload_even_with_matching_metadata(self, preflight, archive, verify):
        preflight.return_value = self.report
        archive.return_value = (self.candidate, "a" * 64)
        self.path.write_bytes(fixture(**(self.payload | {"META-INF/services/example.Service": b"changed"})))
        with self.assertRaisesRegex(ValueError, "no longer matches"):
            self.verify(dict(self.report, version_code=100288))
        verify.assert_not_called()
        with self.assertRaisesRegex(ValueError, "different application payload"):
            self.verify()

    def test_rejects_ambiguous_archive_paths(self):
        payload = dict(self.payload, **{"../classes.dex": b"ambiguous"})
        with self.assertRaisesRegex(ValueError, "ambiguous ZIP entry"):
            gate.app_payload(io.BytesIO(fixture(**payload)))
