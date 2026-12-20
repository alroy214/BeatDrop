"""Installed proof for two synthetic APKs; never interacts with real apps/accounts."""
import re
import subprocess
import sys
import os
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PUBLISHER = "com.alroy.eventproof.publisher"
CALLER = "com.alroy.eventproof.caller"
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
            if "ServiceRecord{" in line and PUBLISHER + "/.Monitor" in line]

def assert_no_start(seconds=4):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        assert caller_focused(), current_window()
        assert not monitors(), "private monitor started unexpectedly"
        time.sleep(.35)

root = Path(sys.argv[1])
# Installing in this order declares the custom lab signature permission before use.
adb("install", root/"publisher.apk")
adb("install", root/"caller.apk")
launch(PUBLISHER, "Setup")  # Creates notification channel without granting or arming.
launch(CALLER, "Caller")
wait("synthetic caller focus", caller_focused)
tap("Start synthetic event")
assert_no_start()
print("PASS: unarmed notification-denied caller opens no publisher activity and starts no monitor", flush=True)

shell("pm", "grant", PUBLISHER, STOP_PERMISSION)
launch(PUBLISHER, "Setup")
tap("Authorize one synthetic start")
launch(CALLER, "Caller")
wait("synthetic caller focus", caller_focused)
tap("Start synthetic event")
wait("private monitor", monitors)
assert caller_focused(), current_window()
tap("Start synthetic event")
assert caller_focused(), current_window()
assert len(monitors()) == 1, monitors()
shell("cmd", "statusbar", "expand-notifications")
x, y = wait("active event notification", lambda: coordinates("Synthetic event active"))
if coordinates("Stop event") is None:
    shell("input", "swipe", x, y, x, y+150, 400)  # Expand the one notification.
tap("Stop event")
wait("private monitor halted", lambda: not monitors())
shell("input", "keyevent", "KEYCODE_BACK")
wait("caller focus again after closing notification drawer", caller_focused)
tap("Start synthetic event")
assert_no_start()
print("PASS: visible caller stayed in its window, one monitor started, notification Stop worked, consumed start could not restart", flush=True)
