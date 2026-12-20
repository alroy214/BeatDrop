import hashlib
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import release_candidate_provenance as metadata
import release_publisher_preflight as gate


class PublisherPreflightTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.archive = Path(root.name) / "candidate.zip"
        apk = b"synthetic bytes for archive and verifier-boundary tests"
        self.sha = hashlib.sha256(apk).hexdigest()
        with ZipFile(self.archive, "w") as archive:
            archive.writestr(gate.APK, apk)
            archive.writestr("SHA256SUMS", f"{self.sha}  {gate.APK}\n")
        digest = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        source = "1" * 40
        repo = {"id": metadata.REPOSITORY_ID, "full_name": metadata.REPOSITORY}
        self.plan = dict(run_id=123, artifact_id=456, source_sha=source, archive_sha256=digest,
                         apk_sha256=self.sha, package=gate.PACKAGE, version_code=100289,
                         candidate_cert_sha256="c" * 64, official_cert_sha256="d" * 64)
        self.run = dict(id=123, head_sha=source, head_branch="main", path=metadata.ANDROID_WORKFLOW_PATH,
                        workflow_id=metadata.ANDROID_WORKFLOW_ID, event="push", status="completed",
                        conclusion="success", run_attempt=1, repository=repo, head_repository=dict(repo))
        self.artifacts = dict(total_count=1, artifacts=[dict(
            id=456, name=metadata.CANDIDATE_NAME, expired=False, digest="sha256:" + digest,
            workflow_run=dict(id=123, repository_id=repo["id"], head_repository_id=repo["id"],
                              head_branch="main", head_sha=source),
        )])

    def verify(self, current=None):
        return gate.preflight(self.plan, self.run, self.artifacts, self.archive,
                              current_main_sha=current or self.plan["source_sha"])

    @patch.object(gate.subprocess, "run")
    def test_calls_only_the_pinned_candidate_verifier_and_cannot_sign(self, verifier):
        result = self.verify()
        self.assertIs(result["signing_enabled"], False)
        self.assertEqual("candidate-verified-only", result["result"])
        command = verifier.call_args.args[0]
        self.assertEqual("verify-signed-apk.py", Path(command[1]).name)
        self.assertEqual(
            ["--sha256", self.sha, "--certificate-sha256", "c" * 64,
             "--package", gate.PACKAGE, "--version-code", "100289"],
            command[3:],
        )
        self.assertNotIn("d" * 64, command)

    @patch.object(gate.subprocess, "run")
    def test_rejects_stale_source_pr_build_and_artifact_substitution(self, verifier):
        with self.assertRaisesRegex(ValueError, "superseded"):
            self.verify(current="2" * 40)
        self.run["event"] = "pull_request"
        with self.assertRaisesRegex(ValueError, "current main"):
            self.verify()
        self.run["event"] = "push"
        self.plan["artifact_id"] = 999
        with self.assertRaisesRegex(ValueError, "Pinned artifact"):
            self.verify()
        verifier.assert_not_called()

    @patch.object(gate.subprocess, "run")
    def test_rejects_missing_pin_wrong_package_and_pinned_apk_mismatch(self, verifier):
        pin = self.plan.pop("official_cert_sha256")
        with self.assertRaises(ValueError):
            self.verify()
        self.plan["official_cert_sha256"] = pin
        self.plan["package"] = "com.alroy.beatdrop"
        with self.assertRaises(ValueError):
            self.verify()
        self.plan["package"] = gate.PACKAGE
        self.plan["apk_sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "Pinned APK"):
            self.verify()
        verifier.assert_not_called()
