"""Validate official API metadata before a future protected BeatDrop publisher.

Caller must fetch both GitHub API responses and the current trusted main ref
directly, not from candidate artifacts or self-reported metadata. This module
neither downloads nor publishes. An archive digest is not the APK digest.
"""

import re

REPOSITORY_ID = 1495688042
REPOSITORY = "alroy214/BeatDrop"
ANDROID_WORKFLOW_ID = 452880875
ANDROID_WORKFLOW_PATH = ".github/workflows/android.yml"
CANDIDATE_NAME = "beatdrop-trusted-preview-candidate"


def _matches(record, expected):
    return isinstance(record, dict) and all(
        type(record.get(key)) is type(value) and record[key] == value
        for key, value in expected.items()
    )


def verified_candidate(run, response, *, run_id, current_main_sha):
    """Return (artifact ID, archive SHA-256) for one successful current main run."""
    if (type(run_id) is not int or run_id <= 0 or not isinstance(current_main_sha, str)
            or re.fullmatch(r"[a-f0-9]{40}", current_main_sha) is None):
        raise ValueError("Invalid trusted run expectations")
    expected_run = {
        "id": run_id, "head_sha": current_main_sha, "head_branch": "main",
        "path": ANDROID_WORKFLOW_PATH, "workflow_id": ANDROID_WORKFLOW_ID,
        "event": "push", "status": "completed", "conclusion": "success",
        # GitHub artifact metadata does not identify the producing run attempt.
        "run_attempt": 1,
    }
    expected_repo = {"id": REPOSITORY_ID, "full_name": REPOSITORY}
    if (not _matches(run, expected_run) or not _matches(run.get("repository"), expected_repo)
            or not _matches(run.get("head_repository"), expected_repo)):
        raise ValueError("Run is not the trusted successful current main build")
    artifacts = response.get("artifacts") if isinstance(response, dict) else None
    if (not isinstance(artifacts, list) or not 1 <= len(artifacts) <= 100
            or not _matches(response, {"total_count": len(artifacts)})
            or not all(isinstance(item, dict) for item in artifacts)):
        raise ValueError("Incomplete artifact metadata")
    candidates = [item for item in artifacts if item.get("name") == CANDIDATE_NAME]
    if len(candidates) != 1:
        raise ValueError("Expected one candidate artifact")
    item = candidates[0]
    expected_origin = {"id": run_id, "repository_id": REPOSITORY_ID, "head_repository_id": REPOSITORY_ID,
                       "head_branch": "main", "head_sha": current_main_sha}
    artifact_id, digest = item.get("id"), item.get("digest")
    if (not _matches(item, {"expired": False}) or not _matches(item.get("workflow_run"), expected_origin)
            or type(artifact_id) is not int or artifact_id <= 0 or not isinstance(digest, str)
            or re.fullmatch(r"sha256:[a-f0-9]{64}", digest) is None):
        raise ValueError("Candidate artifact has no verified archive identity")
    return artifact_id, digest.removeprefix("sha256:")


def validate_upgrade_identity(*, candidate_package, candidate_code, candidate_cert,
                              previous_package, previous_code, previous_cert):
    """Require an upgrade of the last trusted release in the same package lane.

    Input must come from independently verified APKs. This narrow check does not
    authorize first publication, key rotation, or moving between package lanes.
    """
    packages = {"com.alroy.beatdrop", "com.alroy.beatdrop.preview"}
    if (not isinstance(candidate_package, str) or candidate_package not in packages
            or candidate_package != previous_package):
        raise ValueError("Release package mismatch")
    if (type(candidate_code) is not int or type(previous_code) is not int
            or not 1 <= previous_code < candidate_code <= 2100000000):
        raise ValueError("Release must increase the previous verified version code")
    if (not isinstance(candidate_cert, str) or not isinstance(previous_cert, str)
            or re.fullmatch(r"[a-fA-F0-9]{64}", candidate_cert) is None
            or candidate_cert.lower() != previous_cert.lower()):
        raise ValueError("Release signing certificate mismatch")
