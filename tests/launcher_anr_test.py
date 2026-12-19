#!/usr/bin/env python3
"""Synthetic fixtures for scripts/launcher-anr.py (issue #51)."""
import importlib.util
import pathlib
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location(
    "launcher_anr",
    pathlib.Path(__file__).resolve().parent.parent / "scripts" / "launcher-anr.py")
launcher_anr = importlib.util.module_from_spec(spec)
spec.loader.exec_module(launcher_anr)


def nodes(*specs):
    xml = "<hierarchy>" + "".join(
        '<node package="{package}" resource-id="{rid}" text="{text}" '
        'clickable="{clickable}" bounds="{bounds}" />'.format(
            package=s.get("package", "android"),
            rid=s["rid"], text=s["text"],
            clickable=s.get("clickable", "true"),
            bounds=s.get("bounds", "[105,1443][975,1527]"))
        for s in specs) + "</hierarchy>"
    return list(ET.fromstring(xml).iter("node"))


TITLE = {"rid": "android:id/alertTitle",
         "text": "Pixel Launcher isn't responding", "clickable": "false"}

# Shape from the failed main run 50205978771: button1/button3 dialog.
point = launcher_anr.close_point(nodes(
    TITLE,
    {"rid": "android:id/message", "text": "Close app", "clickable": "false"},
    {"rid": "android:id/button3", "text": "Wait",
     "bounds": "[105,1359][975,1443]"},
    {"rid": "android:id/button1", "text": "Close app"}))
assert point == (540, 1485), point

# App-error dialog variant: aerr_close.
point = launcher_anr.close_point(nodes(
    TITLE, {"rid": "android:id/aerr_close", "text": "Close app"}))
assert point == (540, 1485), point

# Anything else must not produce a tap point.
assert launcher_anr.close_point(nodes(
    {"rid": "android:id/alertTitle", "text": "BeatDrop isn't responding",
     "clickable": "false"},
    {"rid": "android:id/button1", "text": "Close app"},
    {"rid": "android:id/button3", "text": "Wait"})) is None
assert launcher_anr.close_point(nodes(
    TITLE,
    {"rid": "android:id/button1", "text": "Close app", "clickable": "false"},
    {"rid": "android:id/button3", "text": "Wait"})) is None
assert launcher_anr.close_point(nodes(
    TITLE, TITLE,
    {"rid": "android:id/aerr_close", "text": "Close app"})) is None
assert launcher_anr.close_point(nodes(
    TITLE,
    {"rid": "android:id/aerr_close", "text": "Close app",
     "package": "com.example.other"})) is None
assert launcher_anr.close_point(nodes(
    TITLE,
    {"rid": "android:id/aerr_close", "text": "Close app",
     "bounds": "[0,0][0,0]"})) is None
# button1 shape without the Wait button is not the ANR dialog.
assert launcher_anr.close_point(nodes(
    TITLE, {"rid": "android:id/button1", "text": "Close app"})) is None
# Normal app UI: no dialog at all.
assert launcher_anr.close_point(nodes(
    {"rid": "android:id/content", "text": "LSPosed module: loaded in BeatDrop.",
     "package": "com.alroy.beatdrop"})) is None

print("LauncherAnrTest OK")
