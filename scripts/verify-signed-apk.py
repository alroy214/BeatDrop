"""Verify a BeatDrop APK against expectations from a trusted release job."""

import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import sys


PACKAGE_NAMES = {"com.alroy.beatdrop", "com.alroy.beatdrop.preview"}
SIGNER_DIGEST = re.compile(r"Signer #([1-9][0-9]*) certificate SHA-256 digest: ([a-fA-F0-9]{64})")
HEX = re.compile(r"[a-fA-F0-9]{64}")
VERSION = re.compile(r"[1-9][0-9]{0,9}")


def tool_output(command):
    try:
        result = subprocess.run(command, check=True, capture_output=True, text=True, timeout=60)
    except (OSError, subprocess.SubprocessError) as error:
        raise ValueError(f"{command[0]} could not verify the candidate") from error
    return result.stdout


def verify(apk, expected_sha, expected_cert, package, version):
    if not HEX.fullmatch(expected_sha) or not HEX.fullmatch(expected_cert):
        raise ValueError("Expected SHA-256 values must be 64 hexadecimal characters")
    if package not in PACKAGE_NAMES or not VERSION.fullmatch(version) or int(version) > 2100000000:
        raise ValueError("Expected BeatDrop package or version code is invalid")
    apk = Path(apk).resolve(strict=True)
    if not apk.is_file() or apk.suffix != ".apk":
        raise ValueError("Candidate must be an APK file")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    if digest != expected_sha.lower():
        raise ValueError("Candidate file SHA-256 mismatch")
    cert_output = tool_output(["apksigner", "verify", "-Werr", "--print-certs", str(apk)])
    fingerprints = [
        SIGNER_DIGEST.fullmatch(line)
        for line in cert_output.splitlines()
        if line.startswith("Signer #") and " certificate SHA-256 digest:" in line
    ]
    if len(fingerprints) != 1 or fingerprints[0] is None:
        raise ValueError("Candidate must have exactly one valid signer fingerprint")
    if fingerprints[0].group(2).lower() != expected_cert.lower():
        raise ValueError("Signing certificate SHA-256 mismatch")
    summary = tool_output(["apkanalyzer", "apk", "summary", str(apk)]).strip().split(None, 2)
    if len(summary) != 3 or summary[:2] != [package, version]:
        raise ValueError("APK package or version code mismatch")
    return digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--certificate-sha256", required=True)
    parser.add_argument("--package", required=True)
    parser.add_argument("--version-code", required=True)
    args = parser.parse_args()
    try:
        print(verify(args.apk, args.sha256, args.certificate_sha256, args.package, args.version_code))
    except (OSError, ValueError) as error:
        parser.exit(1, f"Rejected: {error}\n")


if __name__ == "__main__":
    sys.exit(main())
