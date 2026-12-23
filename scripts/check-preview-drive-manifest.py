"""Check the final Android manifest without depending on artifact signing or OAuth.

Usage: aapt dump xmltree <apk> AndroidManifest.xml |
           python3 scripts/check-preview-drive-manifest.py <preview_drive> <preview>

Three intended shapes (see the manifest selection in app/build.gradle):
  default (preview=false, preview_drive=false):
      no Drive activity, no INTERNET, no updater install permission/provider.
  Preview (preview=true, preview_drive=false):
      official Preview updater only: INTERNET, REQUEST_INSTALL_PACKAGES and
      the .updates FileProvider; still no Drive activity.
  Drive Preview (preview=true, preview_drive=true, opt-in only):
      Drive activity (non-exported) plus the Preview updater pieces above.
"""
import re
import sys


def elements(lines, kind):
    block = None
    depth = 0
    for raw in lines:
        value = raw.lstrip()
        indent = len(raw) - len(value)
        if block is not None and indent <= depth:
            yield block
            block = None
        if re.match(r"E: " + kind + r"(?:\s|$)", value):
            block = []
            depth = indent
        elif block is not None and indent == depth + 2 and value.startswith("A: "):
            block.append(value)
    if block is not None:
        yield block


def attr_is(attrs, name, value_pattern):
    return any(
        re.match(r"A: android:" + name + r"\([^)]*\)=\"" + value_pattern + r"\"", attr)
        for attr in attrs
    )


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("true", "false") \
            or sys.argv[2] not in ("true", "false"):
        raise SystemExit("Usage: check-preview-drive-manifest.py <preview_drive> <preview>")
    drive = sys.argv[1] == "true"
    preview = sys.argv[2] == "true"
    if drive and not preview:
        raise SystemExit("Drive Preview requires a Preview build")
    lines = sys.stdin.read().splitlines()
    if not any(re.match(r"\s*E: manifest\s", line) for line in lines):
        raise SystemExit("No Android manifest found")
    activity = [
        attrs for attrs in elements(lines, "activity")
        if attr_is(attrs, "name", r"(?:com\.alroy\.beatdrop)?\.DriveDeliveryActivity")
    ]
    permissions = list(elements(lines, "uses-permission"))
    has_internet = any(
        attr_is(attrs, "name", r"android\.permission\.INTERNET")
        for attrs in permissions
    )
    has_install = any(
        attr_is(attrs, "name", r"android\.permission\.REQUEST_INSTALL_PACKAGES")
        for attrs in permissions
    )
    updater_provider = [
        attrs for attrs in elements(lines, "provider")
        if attr_is(attrs, "name", r"androidx\.core\.content\.FileProvider")
        and attr_is(attrs, "authorities", r"[^\\\"]*\.updates")
    ]
    if drive:
        if len(activity) != 1 or not has_internet:
            raise SystemExit("Drive Preview must include its activity and INTERNET")
        if not any(re.match(r"A: android:exported\([^)]*\)=\(type 0x12\)0x0(?:\s|$)", attr) for attr in activity[0]):
            raise SystemExit("Drive activity must be explicitly non-exported")
    elif activity:
        raise SystemExit("Non-Drive build unexpectedly includes Drive")
    if preview:
        if not (has_internet and has_install and len(updater_provider) == 1):
            raise SystemExit(
                "Preview build must include the updater INTERNET, "
                "REQUEST_INSTALL_PACKAGES and .updates FileProvider")
    elif has_internet or has_install or updater_provider:
        raise SystemExit("Default build unexpectedly includes INTERNET or the Preview updater")


if __name__ == "__main__":
    main()
