"""Patch only a throwaway ordinary debug build fixture, never the tracked product."""
from pathlib import Path
import sys

root = Path(sys.argv[1])
owner = "com.alroy.eventproof.externalcaller"
def exact(relative, old, new):
    target = root / relative
    source = target.read_text()
    if source.count(old) != 1:
        raise AssertionError(f"{relative}: expected exactly one fixture substitution")
    target.write_text(source.replace(old, new))

exact("app/src/main/java/com/alroy/beatdrop/CameraEventPolicy.java",
      'CAMERA_GO = "com.google.android.apps.cameralite";',
      f'CAMERA_GO = "{owner}";')
exact("app/src/previewModule/AndroidManifest.xml", 'android:name="com.google.android.apps.cameralite"',
      f'android:name="{owner}"')
exact("app/src/main/res/values/strings.xml", 'name="camera_start_go">Camera Go',
      'name="camera_start_go">Owned test camera')
print("BEATDROP_STOCK_FIXTURE_ONLY_SUBSTITUTIONS=owned_package,visibility_query,display_label")
