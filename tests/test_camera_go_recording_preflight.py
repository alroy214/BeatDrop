import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

SPEC = importlib.util.spec_from_file_location(
    "preflight", Path(__file__).parents[1] / "scripts/camera-go-recording-preflight.py")
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class PromptOrder(unittest.TestCase):
    def args(self, **kwargs):
        values = dict(beatdrop_apk=None, beatdrop_signer=None, beatdrop_version=None, beatdrop_sha256="b" * 64, camera_sha256="c" * 64,
                      authorized_camera_action="accepted-review", serial="emulator-5554",
                      normal_setup_confirmed=True, inputs_only=False)
        return SimpleNamespace(**(values | kwargs))

    def test_missing_build_stops_before_tools_or_camera(self):
        with patch.object(MODULE, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "beatdrop: exact local APK missing"):
                MODULE.preflight(self.args())
            run.assert_not_called()

    def test_unverified_action_stops_before_adb(self):
        with patch.object(MODULE, "verify_file") as verify, patch.object(MODULE, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "no authorized in-camera action"):
                MODULE.preflight(self.args(authorized_camera_action=None))
            self.assertEqual([call.args[1] for call in verify.call_args_list], ["beatdrop", "camera"])
            run.assert_not_called()

    def test_missing_or_wrong_installed_preview_stops_before_camera(self):
        for output in ("", "package:/data/app/preview-1/base.apk",):
            with (self.subTest(output=output), patch.object(MODULE, "verify_file"),
                  patch.object(MODULE, "run", side_effect=[output, "different  /ignored"]) as run):
                with self.assertRaises(RuntimeError):
                    MODULE.preflight(self.args())
                self.assertEqual(run.call_args_list[0].args[-1], MODULE.PREVIEW)
                self.assertNotIn(MODULE.CAMERA, str(run.call_args_list))

    def test_inputs_only_requires_both_before_device_access(self):
        with (patch.object(MODULE, "verify_file") as verify,
              patch.object(MODULE, "run") as run):
            MODULE.preflight(self.args(inputs_only=True, serial=None, normal_setup_confirmed=False))
            self.assertEqual([c.args[1] for c in verify.call_args_list], ["beatdrop", "camera"])
            run.assert_not_called()

    def test_both_installs_before_normal_setup_and_android_check(self):
        track = Mock()
        track.run.return_value = "37"
        with (patch.object(MODULE, "verify_file", track.file),
              patch.object(MODULE, "verify_installed", track.installed),
              patch.object(MODULE, "run", track.run)):
            with self.assertRaisesRegex(RuntimeError, "onboarding"):
                MODULE.preflight(self.args(normal_setup_confirmed=False))
            self.assertEqual([c[0] for c in track.mock_calls],
                             ["file", "file", "installed", "installed"])
            track.reset_mock()
            MODULE.preflight(self.args())
            self.assertEqual([c[0] for c in track.mock_calls],
                             ["file", "file", "installed", "installed", "run"])
            self.assertEqual([c.args[1] for c in track.installed.call_args_list],
                             [MODULE.PREVIEW, MODULE.CAMERA])


if __name__ == "__main__":
    unittest.main()
