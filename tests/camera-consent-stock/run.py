"""Ordinary UI acceptance on a private disposable stock emulator; no permission force-grants."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OWNER = "com.alroy.beatdrop.preview"
CALLER = "com.alroy.eventproof.externalcaller"
WINDOW = "/data/local/tmp/beatdrop-camera-consent-stock.xml"
WORK = Path(sys.argv[1])
SYNTHETIC_SIGNER = sys.argv[2]
assert re.fullmatch(r"[a-f0-9]{64}", SYNTHETIC_SIGNER)

def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], text=True, timeout=24)

def shell(*args):
    return adb("shell", *args)

def wait(what, verdict, sec=24):
    end = time.monotonic() + sec
    while time.monotonic() < end:
        result = verdict()
        if result:
            return result
        time.sleep(.35)
    raise AssertionError(f"Timed out: {what}")

def read_ui():
    output = shell("uiautomator", "dump", WINDOW)
    if "dumped to:" not in output:
        return []
    try:
        return list(ET.fromstring(adb("exec-out", "cat", WINDOW)).iter("node"))
    except ET.ParseError:
        return []

def center(node):
    coords = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
    if len(coords) != 4:
        return None
    left,top,right,bottom = coords
    return ((left+right)//2,(top+bottom)//2) if right > left and bottom > top else None

def target(label, owner=None):
    for node in read_ui():
        if owner is not None and node.get("package") != owner:
            continue
        if (node.get("text") or "").casefold() == label.casefold():
            return center(node)
    return None

def tap(label, owner=None, scroll=False):
    coords = target(label, owner)
    if coords is None and scroll:
        scroll_up()
    x,y = coords or wait("visible " + label, lambda: target(label, owner))
    shell("input", "tap", x, y)
    return x,y

def stock_permission(resources, labels):
    def find():
        for node in read_ui():
            if node.get("package") not in ("com.android.permissioncontroller",
                                           "com.google.android.permissioncontroller"):
                continue
            resource = (node.get("resource-id") or "").split("/")[-1]
            name = (node.get("text") or "").casefold()
            if resource in resources or name in labels:
                return center(node)
        return None
    x,y = wait("normal Android permission choice", find)
    shell("input", "tap", x, y)

def permission_granted(name):
    return re.search(re.escape(name) + r": granted=true\b", shell("dumpsys", "package", OWNER)) is not None

def launch(component):
    result = shell("am", "start", "-W", "-n", component)
    assert re.search(r"(?m)^Status: ok\s*$", result), component

def focus_caller():
    windows = shell("dumpsys", "window", "displays").splitlines()
    activities = shell("dumpsys", "activity", "activities").splitlines()
    return (any("mCurrentFocus" in line and CALLER + "/" in line for line in windows)
            and any(re.search(r"(topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]", line)
                    and CALLER + "/" in line for line in activities))

def diagnostic(kind, value, trace):
    try:
        nodes = read_ui()
        print("FIXTURE_UI_DIAGNOSTIC:", [(n.get("package"), (n.get("text") or "")[:120])
              for n in nodes if n.get("text")][:16], flush=True)
    except Exception:
        pass
    sys.__excepthook__(kind, value, trace)

sys.excepthook = diagnostic

def monitors():
    lines = shell("dumpsys", "activity", "services", OWNER).splitlines()
    return [line for line in lines if "ServiceRecord{" in line and
            re.search(re.escape(OWNER) + r"/(?:com\.alroy\.beatdrop\.)?\.?(?:EventMonitorService)\b", line)]

def reject(label):
    assert focus_caller()
    tap(label, CALLER)
    deadline = time.monotonic() + 4
    while time.monotonic() < deadline:
        assert focus_caller(), "Unexpected activity change for rejected START"
        assert not monitors(), "Monitor started for rejected START"
        time.sleep(.4)

def dimensions():
    return tuple(map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1]))

def scroll_up():
    w,h=dimensions()
    shell("input", "swipe", w//2, h*4//5, w//2, h*2//5, 350)

def open_shade():
    # Same stock system-UI navigation as the earlier owned #147 fixture.
    # Opens the panel only; no permission, identity, app state, or notification is modified.
    shell("cmd", "statusbar", "expand-notifications")

def enable_notifications_in_settings():
    resource = "android.provider.extra.APP_PACKAGE"
    result = shell("am", "start", "-W", "-a", "android.settings.APP_NOTIFICATION_SETTINGS",
                   "--es", resource, OWNER)
    assert re.search(r"(?m)^Status: ok\s*$", result), "Android app notification Settings did not open"
    def notification_switch():
        nodes = [n for n in read_ui() if n.get("package") == "com.android.settings"]
        texts = [(n.get("text") or "").casefold() for n in nodes]
        if not any("beatdrop preview" in label for label in texts):
            return None
        labels = [n for n in nodes if (n.get("text") or "").casefold() in
                  {"all beatdrop preview notifications", "allow notifications"}]
        switches = [n for n in nodes if n.get("checkable") == "true"
                    and n.get("checked") == "false"
                    and ((n.get("class") or "").endswith("Switch")
                         or (n.get("resource-id") or "").split("/")[-1] in ("switch_widget", "switch_bar"))]
        if len(switches) == 1:
            return center(switches[0])
        if len(labels) == 1:
            return center(labels[0])
        return None
    if not permission_granted("android.permission.POST_NOTIFICATIONS"):
        x,y = wait("visible BeatDrop Preview notification switch in Android Settings", notification_switch)
        shell("input", "tap", x, y)
    wait("notification permission enabled through Android Settings",
         lambda: permission_granted("android.permission.POST_NOTIFICATIONS"))

def approve_camera():
    launch(OWNER + "/com.alroy.beatdrop.MainActivity")
    tap("Settings", OWNER, True)
    tap("Allow Owned test camera to start events", OWNER, True)
    def certificate_matches():
        return any(SYNTHETIC_SIGNER in (n.get("text") or "") and CALLER in (n.get("text") or "")
                   for n in read_ui() if n.get("package") == OWNER)
    wait("visible product confirmation showing actual fixture identity", certificate_matches)
    tap("Allow this camera", OWNER)
    wait("persisted camera approval state", lambda: target("Manage Owned test camera event access", OWNER))

def stop_from_notification():
    assert focus_caller(), "Only the actual foreground fixture should open the notification shade"
    def owns_foreground_notification():
        dump = shell("dumpsys", "activity", "services", OWNER)
        return "isForeground=true" in dump and re.search(r"foregroundId=4101\b", dump)
    wait("BeatDrop owning its real foreground notification", owns_foreground_notification)
    print("PASS Android reports BeatDrop foreground service and its package-owned notification ID", flush=True)
    open_shade()
    def find_notification():
        nodes = read_ui()
        for n in nodes:
            if n.get("package") == "com.android.systemui" and n.get("text") == "Event active":
                return center(n)
        return None
    x,y = wait("real active-event notification", find_notification)
    if target("End event", "com.android.systemui") is None:
        shell("input", "swipe", x, y, x, y+180, 360)
    tap("End event", "com.android.systemui")
    wait("service stopped from notification", lambda: not monitors())
    # Close shade using the normal system UI navigation command.
    shell("cmd", "statusbar", "collapse")
    wait("owned caller remains the foreground activity after notification Stop", focus_caller)

assert shell("getprop", "ro.kernel.qemu").strip() == "1"
assert shell("id", "-u").strip() == "2000", "Require ordinary unprivileged shell"
assert shell("getprop", "ro.build.version.sdk").strip() == "35"
adb("install", WORK / "beatdrop-debug.apk")
adb("install", WORK / "caller.apk")
launch(OWNER + "/com.alroy.beatdrop.MainActivity")
tap("Choose video access", OWNER, True)
stock_permission({"permission_allow_all_button", "permission_allow_button"}, {"allow all", "allow"})
wait("user-granted full video permission", lambda: permission_granted("android.permission.READ_MEDIA_VIDEO"))
enable_notifications_in_settings()
assert not monitors(), "Consent setup must not start BeatDrop's monitor"
print("PASS stock app video dialog and Android notification Settings granted access; no baseline event started", flush=True)

# Pre-approval and unshared identity rejections are preserved in run 50832587879;
# this fresh disposable install focuses only on accepted START, real Stop, and revocation.
approve_camera()
launch(CALLER + "/.Caller")
wait("approved fixture caller focused", focus_caller)
tap("Request with sender identity", CALLER)
def focused_monitor():
    assert focus_caller(), "Visible fixture lost focus during START"
    return len(monitors()) == 1
try:
    wait("one approved event monitor with foreground sender unchanged", focused_monitor, 18)
except AssertionError:
    log = adb("logcat", "-d", "-v", "brief")
    for line in [s for s in log.splitlines() if OWNER in s and re.search(r"FGS|foreground service", s, re.I)][-12:]:
        print(line, flush=True)
    raise
tap("Request with sender identity", CALLER)
assert focused_monitor()
stop_from_notification()
print("PASS approved Android identity started exactly one monitor without changing foreground; notification Stop worked", flush=True)

launch(OWNER + "/com.alroy.beatdrop.MainActivity")
tap("Settings", OWNER, True)
tap("Manage Owned test camera event access", OWNER, True)
tap("Remove camera approval", OWNER)
wait("visible camera approval removed", lambda: target("Allow Owned test camera to start events", OWNER))
launch(CALLER + "/.Caller")
wait("fixture caller focused after revocation", focus_caller)
reject("Request with sender identity")
print("PASS revoked camera is denied; stock signed synthetic fixture only, no real camera test", flush=True)
