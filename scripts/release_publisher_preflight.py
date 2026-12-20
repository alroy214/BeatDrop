"""Read-only BeatDrop Preview publisher preflight. Never signs or publishes."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from zipfile import BadZipFile

from release_archive import APK, verified_archive_apk
from release_candidate_provenance import verified_candidate

PACKAGE = "com.alroy.beatdrop.preview"
PLAN_FIELDS = {
    "run_id", "artifact_id", "source_sha", "archive_sha256", "apk_sha256",
    "package", "version_code", "candidate_cert_sha256", "official_cert_sha256",
}
SHA256 = re.compile(r"[a-f0-9]{64}")


def load_object(path):
    with Path(path).open("rb") as stream:
        blob = stream.read(2 * 1024 * 1024 + 1)
    if len(blob) > 2 * 1024 * 1024:
        raise ValueError("Metadata exceeds the preflight size limit")
    return json.loads(blob, object_pairs_hook=unique_pairs)


def unique_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate metadata key")
        result[key] = value
    return result


def validate_plan(plan):
    if not isinstance(plan, dict) or set(plan) != PLAN_FIELDS or plan["package"] != PACKAGE:
        raise ValueError("Expected the pinned BeatDrop Preview plan")
    if any(type(plan[key]) is not int or plan[key] <= 0 for key in ("run_id", "artifact_id")):
        raise ValueError("Invalid pinned GitHub run or artifact ID")
    if type(plan["version_code"]) is not int or not 1 <= plan["version_code"] <= 2_100_000_000:
        raise ValueError("Invalid pinned Android version code")
    for key in ("archive_sha256", "apk_sha256", "candidate_cert_sha256", "official_cert_sha256"):
        if not isinstance(plan[key], str) or not SHA256.fullmatch(plan[key]):
            raise ValueError("Expected explicitly pinned SHA-256 digests")
    if plan["candidate_cert_sha256"] == plan["official_cert_sha256"]:
        raise ValueError("An already officially signed APK belongs in the upgrade gate")


def preflight(plan, run, artifacts, archive, *, current_main_sha):
    validate_plan(plan)
    if plan["source_sha"] != current_main_sha:
        raise ValueError("Pinned source has been superseded")
    artifact_id, digest = verified_candidate(run, artifacts, run_id=plan["run_id"],
                                             current_main_sha=current_main_sha)
    if artifact_id != plan["artifact_id"] or digest != plan["archive_sha256"]:
        raise ValueError("Pinned artifact identity differs from trusted API metadata")
    apk, apk_digest = verified_archive_apk(archive, digest)
    if apk_digest != plan["apk_sha256"]:
        raise ValueError("Pinned APK digest differs from verified archive member")

    verifier = Path(__file__).resolve().with_name("verify-signed-apk.py")
    with tempfile.TemporaryDirectory(prefix="beatdrop-preflight-") as directory:
        candidate = Path(directory) / APK
        candidate.write_bytes(apk)
        subprocess.run(
            [sys.executable, str(verifier), str(candidate), "--sha256", apk_digest,
             "--certificate-sha256", plan["candidate_cert_sha256"], "--package", PACKAGE,
             "--version-code", str(plan["version_code"])],
            check=True, capture_output=True, timeout=180,
        )
    return dict(result="candidate-verified-only", signing_enabled=False, **plan)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("plan", "run", "artifacts", "archive", "current-main-sha"):
        parser.add_argument("--" + flag, required=True)
    args = parser.parse_args()
    try:
        report = preflight(load_object(args.plan), load_object(args.run),
                           load_object(args.artifacts), args.archive,
                           current_main_sha=args.current_main_sha)
    except (OSError, ValueError, BadZipFile, subprocess.SubprocessError):
        parser.exit(1, "Candidate preflight rejected; nothing was signed or published.\n")
    print(json.dumps(report, sort_keys=True))


if __name__ == "__main__":
    main()
