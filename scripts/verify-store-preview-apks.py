#!/usr/bin/env python3
"""Verify the two final BeatDrop builds (issue #220) from the APKs.

Usage:
    python3 scripts/verify-store-preview-apks.py \
        --store BeatDrop-store.apk --full BeatDrop-candidate.apk

Store (Drive Regular, any Google user) must contain the Drive delivery
activity and INTERNET, and must not contain the Xposed module
(META-INF/xposed metadata or module classes), the camera-button broker
components, the Preview updater install permission, or any root code
path strings (su binary paths, root managers, force-stop commands).
Full (Preview / Root-Xposed) must still carry the Xposed module
metadata and entry class, so the split cannot silently gut it.

Dex strings are parsed from string_ids, not substring-scanned, so an
exact "su" process name is caught without false positives from longer
strings that merely contain those letters.
"""
import argparse
import struct
import sys
import zipfile

STORE_FORBIDDEN_SUBSTRINGS = [
    "com/alroy/beatdrop/xposed",
    "beatdropmodule",
    "photosbackuphook",
    "photoslinkcapturehook",
    "libxposed",
    "lsposed",
    "magisk",
    "kernelsu",
    "/system/bin/su",
    "/system/xbin/su",
    "/sbin/su",
    "/su/bin/su",
    "/data/adb",
    "am force-stop",
    "uid=0(",
    "cameraeventbrokerservice",
    "cameraeventstartservice",
    "externaleventstartreceiver",
]
STORE_FORBIDDEN_EXACT = {"su"}
STORE_MANIFEST_FORBIDDEN = [
    "magisk", "kernelsu", "CameraEventBrokerService",
    "CameraEventStartService", "ExternalEventStartReceiver",
    "REQUEST_INSTALL_PACKAGES",
]
# Resource values (not names): the store overrides must have replaced
# the full build's root/module wording in every locale.
STORE_RESOURCE_FORBIDDEN = ["LSPosed", "Magisk", "KernelSU", "Check root"]


def dex_strings(data):
    """All strings from one dex file's string_ids table."""
    if len(data) < 0x40 or not data.startswith(b"dex\n"):
        raise ValueError("not a dex file")
    size, offset = struct.unpack_from("<II", data, 0x38)
    strings = []
    for i in range(size):
        (string_offset,) = struct.unpack_from("<I", data, offset + 4 * i)
        pos = string_offset
        # uleb128 UTF-16 length, then MUTF-8 bytes, NUL terminated.
        while data[pos] & 0x80:
            pos += 1
        pos += 1
        end = data.index(b"\x00", pos)
        strings.append(data[pos:end].decode("utf-8", "replace"))
    return strings


def apk_parts(path):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        dex = [n for n in names
               if n.startswith("classes") and n.endswith(".dex")]
        strings = []
        for name in dex:
            strings.extend(dex_strings(apk.read(name)))
        manifest = apk.read("AndroidManifest.xml")
        resources = apk.read("resources.arsc") if "resources.arsc" in names else b""
        entries = {n: apk.read(n) for n in names
                   if n.startswith("META-INF/xposed/")}
    return names, strings, manifest, resources, entries


def contains_text(blob, text):
    return text.encode() in blob or text.encode("utf-16-le") in blob


def fail(message):
    raise SystemExit(f"FAIL: {message}")


def check_store(path):
    names, strings, manifest, resources, xposed_entries = apk_parts(path)
    if xposed_entries:
        fail(f"store APK contains Xposed metadata: {sorted(xposed_entries)}")
    if not contains_text(manifest, "DriveDeliveryActivity"):
        fail("store APK manifest has no DriveDeliveryActivity")
    if not contains_text(manifest, "android.permission.INTERNET"):
        fail("store APK manifest has no INTERNET permission")
    for text in STORE_MANIFEST_FORBIDDEN:
        if contains_text(manifest, text):
            fail(f"store APK manifest still references {text}")
    lowered = [s.lower() for s in strings]
    for needle in STORE_FORBIDDEN_SUBSTRINGS:
        hit = next((s for s in lowered if needle in s), None)
        if hit is not None:
            fail(f"store dex contains forbidden string {hit!r} (matched {needle!r})")
    exact = STORE_FORBIDDEN_EXACT.intersection(strings)
    if exact:
        fail(f"store dex contains forbidden exact string(s): {sorted(exact)}")
    if not any("DriveDeliveryActivity" in s for s in strings):
        fail("store dex has no DriveDeliveryActivity class")
    if not any("drive.file" in s for s in strings):
        fail("store dex has no drive.file OAuth scope")
    if not any("beatdrop-delivery-queue" in s for s in strings):
        fail("store dex has no Muse queue transfer file convention")
    for text in STORE_RESOURCE_FORBIDDEN:
        if contains_text(resources, text):
            fail(f"store resources still contain {text!r}")
    print(f"PASS store: Drive activity + drive.file scope present; "
          f"no Xposed metadata/classes, broker, updater or root strings "
          f"({len(strings)} dex strings, {len(names)} entries) [{path}]")


def check_full(path):
    names, strings, manifest, resources, xposed_entries = apk_parts(path)
    for required in ("META-INF/xposed/module.prop",
                     "META-INF/xposed/java_init.list",
                     "META-INF/xposed/scope.list"):
        if required not in xposed_entries:
            fail(f"full APK is missing {required}")
    if b"minApiVersion" not in xposed_entries["META-INF/xposed/module.prop"]:
        fail("full APK module.prop has no minApiVersion")
    if b"BeatDropModule" not in xposed_entries["META-INF/xposed/java_init.list"]:
        fail("full APK java_init.list does not name the module entry")
    if not any("com/alroy/beatdrop/xposed/BeatDropModule" in s for s in strings):
        fail("full dex has no BeatDropModule class")
    print(f"PASS full: Xposed metadata + BeatDropModule present "
          f"({len(strings)} dex strings, {len(names)} entries) [{path}]")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--store", required=True, help="Store APK path")
    parser.add_argument("--full", required=True,
                        help="Full (Preview/Root-Xposed) APK path")
    args = parser.parse_args()
    check_store(args.store)
    check_full(args.full)


if __name__ == "__main__":
    main()
