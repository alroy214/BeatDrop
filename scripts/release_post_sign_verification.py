"""Read-only check for a protected BeatDrop Preview signer's handoff."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

from release_archive import MAX_APK, verified_archive_apk
from release_publisher_preflight import load_object, preflight, SHA256

# V2/V3 signing blocks are outside the ZIP entries. Do not ignore arbitrary META-INF data.
V1_SIGNER_ENTRY = re.compile(r"META-INF/(?:MANIFEST[.]MF|[A-Z0-9_-]{1,8}[.](?:SF|RSA|DSA|EC))")
MAX_PAYLOAD = 256 * 1024 * 1024


def app_payload(stream):
    """Compare decompressed payload bytes, not compression or signing metadata."""
    with ZipFile(stream) as apk:
        seen = set()
        entries = {}
        total = 0
        for entry in apk.infolist():
            name = entry.filename
            plain = name.removesuffix("/")
            if (not plain or entry.orig_filename != name or name in seen or name.startswith("/") or "\\" in name
                    or any(part in ("", ".", "..") for part in plain.split("/"))):
                raise ValueError("APK contains an ambiguous ZIP entry")
            seen.add(name)
            total += entry.file_size
            if total > MAX_PAYLOAD:
                raise ValueError("APK payload exceeds the verification limit")
            if V1_SIGNER_ENTRY.fullmatch(name):
                continue
            with apk.open(entry) as source:
                entries[name] = hashlib.file_digest(source, "sha256").hexdigest()
    if "AndroidManifest.xml" not in entries:
        raise ValueError("APK has no application manifest")
    return entries


def validate_handoff(plan, run, artifacts, archive, *, current_main_sha, preflight_report,
                     signed_apk, signed_sha256):
    if not isinstance(signed_sha256, str) or not SHA256.fullmatch(signed_sha256):
        raise ValueError("Expected the protected signer's final APK digest")
    verified = preflight(plan, run, artifacts, archive, current_main_sha=current_main_sha)
    if preflight_report != verified or preflight_report.get("signing_enabled") is not False:
        raise ValueError("Candidate preflight report no longer matches the approved inputs")
    apk = Path(signed_apk).resolve(strict=True)
    if not apk.is_file() or not 1 <= apk.stat().st_size <= MAX_APK:
        raise ValueError("Signed APK is not within the expected size limit")
    verifier = Path(__file__).resolve().with_name("verify-signed-apk.py")
    subprocess.run(
        [sys.executable, str(verifier), str(apk), "--sha256", signed_sha256,
         "--certificate-sha256", plan["official_cert_sha256"], "--package", plan["package"],
         "--version-code", str(plan["version_code"])],
        check=True, capture_output=True, timeout=180,
    )
    candidate, _ = verified_archive_apk(archive, plan["archive_sha256"])
    if app_payload(io.BytesIO(candidate)) != app_payload(apk):
        raise ValueError("Signed APK contains a different application payload")
    return {**verified, "result": "signed-handoff-verified-only", "channel": "preview",
            "signed_apk_sha256": signed_sha256, "publication_enabled": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("plan", "run", "artifacts", "archive", "current-main-sha",
                 "preflight-report", "signed-apk", "signed-sha256"):
        parser.add_argument("--" + name, required=True)
    args = parser.parse_args()
    try:
        result = validate_handoff(
            load_object(args.plan), load_object(args.run), load_object(args.artifacts),
            args.archive, current_main_sha=args.current_main_sha,
            preflight_report=load_object(args.preflight_report), signed_apk=args.signed_apk,
            signed_sha256=args.signed_sha256,
        )
    except (OSError, ValueError, BadZipFile, subprocess.SubprocessError):
        parser.exit(1, "Signed handoff rejected; nothing was published.\n")
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    main()
