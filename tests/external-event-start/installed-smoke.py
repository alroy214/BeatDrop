"""Verify the actual #146 Preview only with a synthetic ordinary Android sender."""
import re
import subprocess
import sys
import os
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PUBLISHER = "com.alroy.beatdrop.preview"
CALLER = "com.alroy.eventproof.externalcaller"
STOP_PERMISSION = "android.permission.POST_NOTIFICATIONS"

def adb(*args):
    return subprocess.check_output(("adb", *map(str, args)), text=True, timeout=20)

def shell(*args):
    return adb("shell", *args)

def wait(what, condition, seconds=25):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        value = condition()
        if value:
            return value
        time.sleep(.35)
    raise AssertionError(f"Timed out: {what}")

def focus_lines():
    return [line.strip() for line in shell("dumpsys", "window", "displays").splitlines()
            if re.search(r"\bmCurrentFocus\s*=", line)]

def resumed_lines():
    return [line.strip() for line in shell("dumpsys", "activity", "activities").splitlines()
            if re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]", line)]

def current_window():
    return {"focus": focus_lines(), "resumed": resumed_lines()}

def caller_focused():
    component = re.compile(re.escape(CALLER) + r"/(?:\.Caller|" +
                           re.escape(CALLER) + r"\.Caller)\b")
    return all(any(component.search(line) for line in lines)
               for lines in (focus_lines(), resumed_lines()))

def diagnostic_hook(kind, failure, trace):
    try:
        print("FOCUS DIAGNOSTIC:", current_window(), flush=True)
        dumped = shell("uiautomator", "dump", "/sdcard/fixture-failure.xml")
        if "dumped to:" in dumped:
            tree = ET.fromstring(adb("exec-out", "cat", "/sdcard/fixture-failure.xml"))
            print("VISIBLE LABELS:", [node.get("text") for node in tree.iter("node")
                                      if node.get("text")][:24], flush=True)
        diagnostic_dir = Path(os.environ["RUNNER_TEMP"]) / "owned-event-diagnostic"
        diagnostic_dir.mkdir(exist_ok=True)
        with (diagnostic_dir/"synthetic-window.png").open("wb") as file:
            subprocess.run(("adb", "exec-out", "screencap", "-p"), stdout=file,
                           check=True, timeout=10)
    except Exception as diagnostic_failure:
        print("Diagnostic partially unavailable:", diagnostic_failure, flush=True)
    sys.__excepthook__(kind, failure, trace)

sys.excepthook = diagnostic_hook

def launch(app, activity):
    result = shell("am", "start", "-W", "-n", f"{app}/.{activity}")
    print(f"Launch {app}/.{activity}: {result.strip()}", flush=True)
    assert re.search(r"(?m)^Status: ok\s*$", result), result

def coordinates(label):
    dumped = shell("uiautomator", "dump", "/sdcard/window.xml")
    # Do not reuse the previous screen when UIAutomator could not make a fresh dump.
    if "dumped to:" not in dumped:
        return None
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/window.xml"))
    except ET.ParseError:
        return None
    for node in root.iter("node"):
        if node.get("text") != label:
            continue
        bounds = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
        if len(bounds) == 4:
            l, t, r, b = bounds
            return ((l+r)//2, (t+b)//2)
    return None

def tap(label):
    x, y = wait(f"visible element {label}", lambda: coordinates(label))
    shell("input", "tap", x, y)
    return x, y

def monitors():
    dump = shell("dumpsys", "activity", "services", PUBLISHER)
    return [line for line in dump.splitlines()
            if "ServiceRecord{" in line and re.search(re.escape(PUBLISHER) + r"/(?:com\.alroy\.beatdrop\.)?\.?(?:EventMonitorService)\b", line)]

def assert_no_start(seconds=4):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        assert caller_focused(), current_window()
        assert not monitors(), "private monitor started unexpectedly"
        time.sleep(.35)

root = Path(sys.argv[1])
adb("install", root/"BeatDrop-candidate.apk")
adb("install", root/"caller.apk")
shell("pm", "grant", PUBLISHER, "android.permission.READ_MEDIA_VIDEO")
shell("pm", "grant", PUBLISHER, STOP_PERMISSION)
result = shell("am", "start", "-W", "-n", PUBLISHER + "/com.alroy.beatdrop.MainActivity")
assert re.search(r"(?m)^Status: ok\s*$", result), result
launch(CALLER, "Caller")
wait("synthetic sender owns focus and resumed activity", caller_focused)
adb("logcat", "-c")
tap("Request BeatDrop START")
until = time.monotonic() + 15
while time.monotonic() < until and not monitors():
    assert caller_focused(), current_window()
    time.sleep(.35)
if not monitors():
    log = adb("logcat", "-d", "-v", "brief")
    relevant = [line for line in log.splitlines()
                if "beatdrop" in line.lower() and
                re.search(r"FGS|foreground service|ForegroundServiceStartNotAllowed", line, re.I)]
    for line in relevant[-12:]:
        print(line, flush=True)
    raise AssertionError("START did not produce an event monitor; no fallback or bypass attempted")
assert caller_focused(), current_window()
tap("Request BeatDrop START")
assert caller_focused() and len(monitors()) == 1, (current_window(), monitors())
shell("cmd", "statusbar", "expand-notifications")
x, y = wait("BeatDrop Event active notification", lambda: coordinates("Event active"))
if coordinates("Stop event") is None:
    shell("input", "swipe", x, y, x, y+150, 400)
tap("Stop event")
wait("BeatDrop monitor stopped", lambda: not monitors())
print("PASS: actual BeatDrop Preview START from synthetic visible UID, unchanged caller window, one Monitor, notification Stop", flush=True)
