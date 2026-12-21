#!/usr/bin/env python3
"""Read-only prerequisite gate for Issue #155. Does not start the test."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import sys

PREVIEW = "com.alroy.beatdrop.preview"
CAMERA = "com.google.android.apps.cameralite"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(*argv):
    try:
        return subprocess.run(argv, text=True, check=True, capture_output=True,
                              timeout=15).stdout.strip()
    except (OSError, subprocess.SubprocessError) as error:
        raise RuntimeError(f"{argv[0]} verification failed") from error


def verify_file(args, prefix, package):
    path, digest, signer, version = (
        getattr(args, f"{prefix}_{key}") for key in ("apk", "sha256", "signer", "version")
    )
    require(path is not None and path.is_file() and path.suffix.lower() == ".apk",
            f"{prefix}: exact local APK missing")
    require(re.fullmatch("[a-f0-9]{64}", digest or "") and
            re.fullmatch("[a-f0-9]{64}", signer or "") and
            re.fullmatch("[0-9]+", version or ""),
            f"{prefix}: expected SHA-256, signer or version missing/untrusted")
    with path.open("rb") as stream:
        require(hashlib.file_digest(stream, "sha256").hexdigest() == digest,
                f"{prefix}: APK SHA-256 mismatch")
    manifest = run("aapt", "dump", "badging", str(path))
    require(re.search(r"(?m)^package: name='" + re.escape(package) +
                      r"' versionCode='" + version + r"'", manifest),
            f"{prefix}: APK package/version mismatch")
    signing = run("apksigner", "verify", "--print-certs", str(path))
    actual = re.findall(r"(?m)^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", signing)
    require([value.lower() for value in actual] == [signer],
            f"{prefix}: exact single APK signer not verified")


def verify_installed(serial, package, digest):
    # No install/replacement, rooting, broadcasts, app launch or permission commands.
    adb = ("adb", "-s", serial, "shell")
    location = run(*adb, "pm", "path", "--user", "0", package)
    match = re.fullmatch(r"package:(/data/app/[A-Za-z0-9_./~+=-]+/base\.apk)", location)
    require(match, f"{package}: expected one installed base APK")
    path = match.group(1)
    require(".." not in Path(path).parts, f"{package}: unexpected APK path")
    actual = run(*adb, "sha256sum", path).split()
    require(actual and actual[0] == digest, f"{package}: installed bytes differ from approved APK")


def preflight(args):
    verify_file(args, "beatdrop", PREVIEW)
    verify_file(args, "camera", CAMERA)
    require(args.authorized_camera_action and args.authorized_camera_action.strip(),
            "Camera Go: no authorized in-camera action evidence; do not start test")
    if args.inputs_only:
        return
    require(re.fullmatch(r"[A-Za-z0-9_.:-]{1,128}", args.serial or ""),
            "An explicitly approved device serial is required")
    verify_installed(args.serial, PREVIEW, args.beatdrop_sha256)
    verify_installed(args.serial, CAMERA, args.camera_sha256)
    require(args.normal_setup_confirmed,
            "Complete normal app onboarding and permissions; confirm no active BeatDrop event")
    require(run("adb", "-s", args.serial, "shell", "getprop", "ro.build.version.sdk").isdigit(),
            "Android version not verified")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for prefix in ("beatdrop", "camera"):
        parser.add_argument(f"--{prefix}-apk", type=Path)
        for suffix in ("sha256", "signer", "version"):
            parser.add_argument(f"--{prefix}-{suffix}")
    parser.add_argument("--serial")
    parser.add_argument("--inputs-only", action="store_true",
                        help="check both APKs and reviewed action before provision/boot; no device access")
    parser.add_argument("--authorized-camera-action",
                        help="reviewed evidence identifier, not proof produced by this script")
    parser.add_argument("--normal-setup-confirmed", action="store_true",
                        help="operator confirms ordinary permission onboarding and idle session")
    try:
        args = parser.parse_args()
        preflight(args)
    except (OSError, RuntimeError) as error:
        print(f"PRECONDITION_FAILED: {error}", file=sys.stderr)
        return 1
    print("APK_INPUTS_VERIFIED; device/setup/recording NOT TESTED" if args.inputs_only
          else "PRECONDITIONS_VERIFIED; Camera Go recording/button NOT TESTED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
