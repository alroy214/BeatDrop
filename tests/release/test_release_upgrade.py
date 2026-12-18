import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "verify_upgrade", Path(__file__).resolve().parents[2] /
    "scripts" / "verify-beatdrop-release-upgrade.py")
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class ReleaseUpgradeTest(unittest.TestCase):
    def setUp(self):
        self.args = SimpleNamespace(
            channel="preview", official_cert="0" * 64,
            previous="before.apk", previous_sha="1" * 64, previous_code="100201",
            candidate="after.apk", candidate_sha="2" * 64, candidate_code="100206")

    @patch.object(gate.subprocess, "run")
    def test_both_apks_must_match_same_official_cert_and_preview_id(self, run):
        gate.validate(self.args)
        self.assertEqual(run.call_count, 2)
        for call, apk, digest, code in zip(
                run.call_args_list, ("before.apk", "after.apk"),
                ("1" * 64, "2" * 64), ("100201", "100206")):
            self.assertEqual(call.args[0][2:], [
                apk, "--sha256", digest, "--certificate-sha256", "0" * 64,
                "--package", "com.alroy.beatdrop.preview", "--version-code", code])
            self.assertTrue(call.kwargs["check"])

    @patch.object(gate.subprocess, "run")
    def test_first_or_downgrade_and_missing_pin_stop_before_verification(self, run):
        for field, value in (("previous_code", "0"), ("candidate_code", "100200"),
                             ("candidate_code", "100201"), ("official_cert", "")):
            with self.subTest(field=field, value=value):
                old = getattr(self.args, field)
                setattr(self.args, field, value)
                with self.assertRaises(ValueError):
                    gate.validate(self.args)
                setattr(self.args, field, old)
        run.assert_not_called()

    @patch.object(gate.subprocess, "run")
    def test_wrong_prior_signature_stops_before_candidate(self, run):
        run.side_effect = gate.subprocess.CalledProcessError(1, "verify")
        with self.assertRaises(gate.subprocess.CalledProcessError):
            gate.validate(self.args)
        self.assertEqual(run.call_count, 1)
