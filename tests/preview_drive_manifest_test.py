"""Synthetic aapt xmltree checks for scripts/check-preview-drive-manifest.py."""
import pathlib
import subprocess
import sys

SCRIPT = pathlib.Path(__file__).resolve().parent.parent / "scripts" / "check-preview-drive-manifest.py"


def manifest(internet=False, install=False, provider=False, drive=False):
    lines = ["N: android=http://schemas.android.com/apk/res/android",
             "  E: manifest (line=2)"]
    if internet:
        lines += ["    E: uses-permission (line=3)",
                  '      A: android:name(0x01010003)="android.permission.INTERNET"'
                  ' (Raw: "android.permission.INTERNET")']
    if install:
        lines += ["    E: uses-permission (line=4)",
                  '      A: android:name(0x01010003)="android.permission.REQUEST_INSTALL_PACKAGES"'
                  ' (Raw: "android.permission.REQUEST_INSTALL_PACKAGES")']
    lines.append("    E: application (line=5)")
    if drive:
        lines += ["      E: activity (line=6)",
                  '        A: android:name(0x01010003)="com.alroy.beatdrop.DriveDeliveryActivity"'
                  ' (Raw: "com.alroy.beatdrop.DriveDeliveryActivity")',
                  "        A: android:exported(0x01010010)=(type 0x12)0x0"]
    if provider:
        lines += ["      E: provider (line=7)",
                  '        A: android:name(0x01010003)="androidx.core.content.FileProvider"'
                  ' (Raw: "androidx.core.content.FileProvider")',
                  '        A: android:authorities(0x01010018)="com.alroy.beatdrop.preview.updates"'
                  ' (Raw: "com.alroy.beatdrop.preview.updates")']
    return "\n".join(lines) + "\n"


def run(drive, preview, text):
    return subprocess.run(
        [sys.executable, str(SCRIPT), drive, preview],
        input=text, capture_output=True, text=True).returncode


UPDATER = dict(internet=True, install=True, provider=True)
CASES = [
    # (preview_drive, preview, manifest, should_pass)
    ("false", "false", manifest(), True),
    ("false", "false", manifest(internet=True), False),
    ("false", "false", manifest(**UPDATER), False),
    ("false", "false", manifest(drive=True), False),
    ("false", "true", manifest(**UPDATER), True),
    ("false", "true", manifest(), False),
    ("false", "true", manifest(internet=True, install=True), False),
    ("false", "true", manifest(drive=True, **UPDATER), False),  # Preview carries Drive by default
    ("true", "true", manifest(drive=True, **UPDATER), False),
    ("true", "true", manifest(**UPDATER), True),
    ("true", "true", manifest(drive=True, internet=True), False),
    ("true", "false", manifest(drive=True, **UPDATER), False),
]

for drive, preview, text, should_pass in CASES:
    code = run(drive, preview, text)
    assert (code == 0) == should_pass, (drive, preview, text, code)
print("preview_drive_manifest_test: ok")
