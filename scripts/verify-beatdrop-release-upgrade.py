"""Public, non-signing verification gate for an existing BeatDrop release lane."""
import argparse
from pathlib import Path
import re
import subprocess
import sys

PACKAGES = {"preview": "com.alroy.beatdrop.preview", "stable": "com.alroy.beatdrop"}
SHA = re.compile(r"[0-9a-f]{64}")
CODES = re.compile(r"[1-9][0-9]{0,9}")


def validate_codes(previous, candidate):
    if (not CODES.fullmatch(previous) or not CODES.fullmatch(candidate)
            or not 1 <= int(previous) < int(candidate) <= 2100000000):
        raise ValueError("Expected an increasing Android version code")


def validate(args):
    if not all(SHA.fullmatch(value) for value in
               (args.official_cert, args.previous_sha, args.candidate_sha)):
        raise ValueError("Expected trusted lowercase SHA-256 values")
    validate_codes(args.previous_code, args.candidate_code)
    verifier = Path(__file__).resolve().with_name("verify-signed-apk.py")
    for path, digest, code in (
        (args.previous, args.previous_sha, args.previous_code),
        (args.candidate, args.candidate_sha, args.candidate_code),
    ):
        subprocess.run([
            sys.executable, str(verifier), path,
            "--sha256", digest, "--certificate-sha256", args.official_cert,
            "--package", PACKAGES[args.channel], "--version-code", code,
        ], check=True, timeout=180)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--channel", choices=PACKAGES, required=True)
    for name in ("official-cert", "previous", "previous-sha", "previous-code",
                 "candidate", "candidate-sha", "candidate-code"):
        parser.add_argument("--" + name, required=True)
    try:
        validate(parser.parse_args())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Release verification failed: {error}\n")
