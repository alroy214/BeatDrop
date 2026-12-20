import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import release_candidate_provenance as metadata
import release_post_sign_verification as post_sign
import release_publisher_preflight as candidate


class ProtectedHandoffSequenceTest(unittest.TestCase):
    def test_contract_is_non_executable_and_places_verification_after_protected_stage(self):
        manifest = json.loads((ROOT / "docs/release/beatdrop-preview-protected-handoff.json").read_text())
        self.assertIs(manifest["executable"], False)
        self.assertIs(manifest["publication_enabled"], False)
        self.assertEqual("unconfigured", manifest["approval_state"])
        self.assertEqual(candidate.PACKAGE, manifest["package"])
        self.assertEqual(metadata.REPOSITORY, manifest["repository"])
        self.assertEqual(metadata.ANDROID_WORKFLOW_ID, manifest["candidate_workflow_id"])
        self.assertEqual(metadata.CANDIDATE_NAME, manifest["candidate_artifact"])
        workflow = (ROOT / metadata.ANDROID_WORKFLOW_PATH).read_text()
        self.assertIn("  " + manifest["candidate_job"] + ":", workflow)
        self.assertIn("vars." + manifest["candidate_enable_variable"] + " == 'true'", workflow)
        self.assertIn("name: " + metadata.CANDIDATE_NAME, workflow)
        self.assertEqual(["candidate", "protected_signer", "independent_post_sign"],
                         [phase["id"] for phase in manifest["phases"]])
        self.assertIsNone(manifest["phases"][1]["verifier"])

    @patch.object(candidate.subprocess, "run")
    def test_actual_read_only_stages_agree_on_a_synthetic_handoff(self, verifier):
        source, candidate_cert, official_cert = "1" * 40, "2" * 64, "3" * 64
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            original = root / candidate.APK
            final = root / "signed.apk"
            for path, sig in ((original, "CERT.SF"), (final, "SIGNED.SF")):
                with ZipFile(path, "w") as apk:
                    apk.writestr("AndroidManifest.xml", b"synthetic manifest")
                    apk.writestr("classes.dex", b"synthetic payload")
                    apk.writestr("META-INF/" + sig, sig)
            apk_digest = hashlib.sha256(original.read_bytes()).hexdigest()
            archive = root / "candidate.zip"
            with ZipFile(archive, "w") as zip_file:
                zip_file.write(original, candidate.APK)
                zip_file.writestr("SHA256SUMS", f"{apk_digest}  {candidate.APK}\n")
            archive_digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            digest_after = hashlib.sha256(final.read_bytes()).hexdigest()
            repo = dict(id=metadata.REPOSITORY_ID, full_name=metadata.REPOSITORY)
            plan = dict(run_id=123, artifact_id=456, source_sha=source, archive_sha256=archive_digest,
                        apk_sha256=apk_digest, package=candidate.PACKAGE, version_code=100289,
                        candidate_cert_sha256=candidate_cert, official_cert_sha256=official_cert)
            run = dict(id=123, head_sha=source, head_branch="main", path=metadata.ANDROID_WORKFLOW_PATH,
                       workflow_id=metadata.ANDROID_WORKFLOW_ID, event="push", status="completed",
                       conclusion="success", run_attempt=1, repository=repo, head_repository=dict(repo))
            artifacts = dict(total_count=1, artifacts=[dict(
                id=456, name=metadata.CANDIDATE_NAME, expired=False, digest="sha256:" + archive_digest,
                workflow_run=dict(id=123, repository_id=repo["id"], head_repository_id=repo["id"],
                                  head_branch="main", head_sha=source),
            )])
            report = candidate.preflight(plan, run, artifacts, archive, current_main_sha=source)
            output = post_sign.validate_handoff(plan, run, artifacts, archive, current_main_sha=source,
                                                preflight_report=report, signed_apk=final,
                                                signed_sha256=digest_after)
            self.assertEqual(digest_after, output["signed_apk_sha256"])
            self.assertIs(output["publication_enabled"], False)
            calls = [entry.args[0] for entry in verifier.call_args_list]
            self.assertEqual([candidate_cert, candidate_cert, official_cert],
                             [args[args.index("--certificate-sha256") + 1] for args in calls])
            self.assertEqual([apk_digest, apk_digest, digest_after],
                             [args[args.index("--sha256") + 1] for args in calls])
            with self.assertRaisesRegex(ValueError, "superseded"):
                post_sign.validate_handoff(plan, run, artifacts, archive, current_main_sha="4" * 40,
                                           preflight_report=report, signed_apk=final,
                                           signed_sha256=digest_after)
            self.assertEqual(3, verifier.call_count)
