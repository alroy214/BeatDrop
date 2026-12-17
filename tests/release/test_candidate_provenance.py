from copy import deepcopy
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import release_candidate_provenance as gate


class CandidateProvenanceTest(unittest.TestCase):
    def setUp(self):
        self.sha = "a" * 40
        self.repo = {"id": gate.REPOSITORY_ID, "full_name": gate.REPOSITORY}
        self.run = dict(id=123, head_sha=self.sha, head_branch="main", path=gate.ANDROID_WORKFLOW_PATH,
                        workflow_id=gate.ANDROID_WORKFLOW_ID, event="push", status="completed",
                        conclusion="success", run_attempt=1, repository=self.repo,
                        head_repository=dict(self.repo))
        self.artifact = dict(id=456, name=gate.CANDIDATE_NAME, expired=False, digest="sha256:" + "b" * 64,
                             workflow_run=dict(id=123, repository_id=gate.REPOSITORY_ID,
                                               head_repository_id=gate.REPOSITORY_ID,
                                               head_branch="main", head_sha=self.sha))
        self.response = dict(total_count=1, artifacts=[self.artifact])

    def verify(self):
        return gate.verified_candidate(self.run, self.response, run_id=123, current_main_sha=self.sha)

    def test_known_candidate(self):
        self.assertEqual((456, "b" * 64), self.verify())

    def test_wrong_stale_fork_failed_or_rerun(self):
        for key, value in [("head_branch", "topic"), ("head_sha", "c" * 40), ("event", "pull_request"),
                           ("conclusion", "failure"), ("run_attempt", 2), ("workflow_id", 123),
                           ("head_repository", {"id": 7}), ("run_attempt", True)]:
            with self.subTest(key=key, value=value):
                old = self.run[key]
                self.run[key] = value
                with self.assertRaises(ValueError):
                    self.verify()
                self.run[key] = old

    def test_expired_wrong_run_and_missing_digest(self):
        for key, value in [("expired", True), ("workflow_run", {"id": 122}), ("digest", None)]:
            with self.subTest(key=key):
                old = self.artifact[key]
                self.artifact[key] = value
                with self.assertRaises(ValueError):
                    self.verify()
                self.artifact[key] = old

    def test_duplicate_or_truncated_result(self):
        self.response["total_count"] = 2
        with self.assertRaises(ValueError):
            self.verify()
        self.response["artifacts"].append(deepcopy(self.artifact))
        with self.assertRaises(ValueError):
            self.verify()
