"""Synthetic-APK tests for scripts/verify-store-preview-apks.py.

Builds minimal dex files (header + string_ids) inside zip APKs so the
verifier's accept/reject decisions are tested without an Android SDK.
The real APK shapes are asserted in CI on the built artifacts.
"""
import importlib.util
import pathlib
import struct
import tempfile
import unittest
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location(
    "verify_apks", ROOT / "scripts/verify-store-preview-apks.py")
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


def make_dex(strings):
    header_size = 0x70
    ids_offset = header_size
    data_offset = ids_offset + 4 * len(strings)
    blob = bytearray(b"\x00" * data_offset)
    blob[0:8] = b"dex\n035\x00"
    struct.pack_into("<II", blob, 0x38, len(strings), ids_offset)
    for i, text in enumerate(strings):
        struct.pack_into("<I", blob, ids_offset + 4 * i, len(blob))
        encoded = text.encode()
        assert len(encoded) < 128
        blob += bytes([len(text)]) + encoded + b"\x00"
    return bytes(blob)


def make_apk(path, dex_strings, manifest_text, extra=None):
    with zipfile.ZipFile(path, "w") as apk:
        apk.writestr("classes.dex", make_dex(dex_strings))
        apk.writestr("AndroidManifest.xml", manifest_text.encode("utf-16-le"))
        apk.writestr("resources.arsc", "Regular".encode("utf-16-le"))
        for name, content in (extra or {}).items():
            apk.writestr(name, content)


STORE_DEX = ["Lcom/alroy/beatdrop/DriveDeliveryActivity;",
             "https://www.googleapis.com/auth/drive.file", "Regular", "beatdrop-delivery-queue-"]
STORE_MANIFEST = ("com.alroy.beatdrop.DriveDeliveryActivity "
                  "android.permission.INTERNET")
FULL_DEX = ["Lcom/alroy/beatdrop/xposed/BeatDropModule;"]
FULL_EXTRA = {
    "META-INF/xposed/module.prop": "minApiVersion=102\n",
    "META-INF/xposed/java_init.list": "com.alroy.beatdrop.xposed.BeatDropModule\n",
    "META-INF/xposed/scope.list": "com.alroy.beatdrop\n",
}


class StorePreviewApksTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.store = str(pathlib.Path(self.dir.name) / "store.apk")
        self.full = str(pathlib.Path(self.dir.name) / "full.apk")

    def test_clean_store_and_full_pass(self):
        make_apk(self.store, STORE_DEX, STORE_MANIFEST)
        make_apk(self.full, FULL_DEX, "com.alroy.beatdrop.preview", FULL_EXTRA)
        verify.check_store(self.store)
        verify.check_full(self.full)

    def test_store_rejects_module_metadata(self):
        make_apk(self.store, STORE_DEX, STORE_MANIFEST,
                 {"META-INF/xposed/module.prop": "minApiVersion=102\n"})
        with self.assertRaises(SystemExit):
            verify.check_store(self.store)

    def test_store_rejects_root_strings(self):
        for bad in ("su", "/system/bin/su", "com.topjohnwu.magisk",
                    "am force-stop com.google.android.GoogleCamera",
                    "Lcom/alroy/beatdrop/xposed/BeatDropModule;"):
            make_apk(self.store, STORE_DEX + [bad], STORE_MANIFEST)
            with self.assertRaises(SystemExit, msg=bad):
                verify.check_store(self.store)

    def test_store_requires_drive(self):
        make_apk(self.store, ["Regular", "beatdrop-delivery-queue-"], "android.permission.INTERNET")
        with self.assertRaises(SystemExit):
            verify.check_store(self.store)

    def test_full_requires_module_metadata(self):
        make_apk(self.full, FULL_DEX, "com.alroy.beatdrop.preview")
        with self.assertRaises(SystemExit):
            verify.check_full(self.full)


if __name__ == "__main__":
    unittest.main()
