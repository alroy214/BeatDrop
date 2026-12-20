"""Exercise BeatDrop's real marked-video Sharesheet with synthetic emulator media only."""
import base64
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import os
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from zoneinfo import ZoneInfo


ROOT = Path(__file__).resolve().parent.parent
REMOTE_XML = "/data/local/tmp/beatdrop-local-share-smoke.xml"
LIBRARY_SHARE = "Share marked videos"
CONFIRMATION = "Share 1 marked video?"
VIDEOS = ("BeatDrop-synthetic-selected.mp4", "BeatDrop-synthétic-unselected.mp4")


def adb(*args):
    return subprocess.run(
        ["adb", *args], check=True, capture_output=True, timeout=25
    ).stdout.decode("utf-8", errors="replace")


def until(description, attempt, *, seconds=45):
    deadline = time.monotonic() + seconds
    last = None
    while time.monotonic() < deadline:
        try:
            result = attempt()
            if result:
                return result
        except (subprocess.SubprocessError, ET.ParseError) as error:
            last = type(error).__name__
        time.sleep(0.6)
    raise AssertionError(f"Timed out waiting for {description} (last transport result: {last})")


def snapshot():
    output = adb("shell", "uiautomator", "dump", REMOTE_XML)
    if REMOTE_XML not in output or re.search(r"\berror\b", output, flags=re.IGNORECASE):
        raise ET.ParseError("UI hierarchy not available yet")
    return ET.fromstring(adb("exec-out", "cat", REMOTE_XML))


def nodes(root, label, *, starts=False, attribute=None):
    found = []
    for node in root.iter("node"):
        name = node.get("text", "")
        if (name.startswith(label) if starts else name.casefold() == label.casefold()):
            if attribute is None or node.get(attribute[0]) == attribute[1]:
                found.append(node)
    return found


def tap(label, *, starts=False, button=False, resource_id=None, hold=False):
    def target():
        for node in nodes(snapshot(), label, starts=starts, attribute=("enabled", "true")):
            if button and not node.get("class", "").endswith("Button"):
                continue
            if resource_id and node.get("resource-id") != resource_id:
                continue
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bounds:
                left, top, right, bottom = map(int, bounds.groups())
                if right > left and bottom > top:
                    return (left + right) // 2, (top + bottom) // 2
        return None

    x, y = until(f"clickable {label!r}", target)
    if hold:
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "800")
    else:
        adb("shell", "input", "tap", str(x), str(y))



def tap_bottom_tab(label):
    # Tap the Material item itself, not the decorative label's rectangle.
    def target():
        bars = [node for node in snapshot().iter("node")
                if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")]
        if len(bars) != 1:
            return None
        hits = []
        for node in bars[0].iter("node"):
            if node is bars[0] or node.get("clickable") != "true" or node.get("enabled") != "true":
                continue
            if node.get("content-desc", "").casefold() != label.casefold() and not nodes(node, label):
                continue
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bounds:
                left, top, right, bottom = map(int, bounds.groups())
                if right > left and bottom > top:
                    hits.append(((left + right) // 2, (top + bottom) // 2))
        return hits[0] if len(hits) == 1 else None

    x, y = until(f"clickable bottom tab {label!r}", target)
    adb("shell", "input", "tap", str(x), str(y))


def find_settings_control(predicate, description):
    # Scroll only when the requested Settings control is not visible.
    sizes = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    width, height = map(int, sizes[-1])
    for attempt in range(13):
        tree = until(f"Settings hierarchy while finding {description!r}", snapshot)
        for node in tree.iter("node"):
            if not predicate(node):
                continue
            bound = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bound:
                left, top, right, bottom = map(int, bound.groups())
                if right > left and bottom > top and node.get("enabled") == "true":
                    return node, (left + right) // 2, (top + bottom) // 2
        if attempt < 12:
            top, bottom = height // 3, height * 3 // 4
            start, end = (bottom, top) if attempt < 6 else (top, bottom)
            adb("shell", "input", "swipe", str(width // 2), str(start),
                str(width // 2), str(end), "350")
    raise AssertionError(f"Settings control missing: {description!r}")


def assert_recording_readiness(video_label, notification_label):
    until("BeatDrop Settings before checking recording readiness",
          lambda: nodes(snapshot(), "App language"))
    for label in ("Before recording", video_label, notification_label):
        find_settings_control(lambda node: node.get("text") == label, label)
    assert not nodes(until("Settings hierarchy after recording readiness", snapshot), "Cancel")
    # Leave Settings at its normal entry position for later navigation checks.
    find_settings_control(lambda node: node.get("text") == "App language", "App language")


def tap_picker_control(label):
    _, x, y = find_settings_control(
        lambda node: label in (node.get("text"), node.get("content-desc")), label
    )
    adb("shell", "input", "tap", str(x), str(y))


def exercise_manual_palette_hebrew(package):
    palette = {"צבע הדגשה": "3B82F6", "רקע": "0F172A", "טקסט": "CBD5E1"}

    def current_colors():
        actual = {}
        for role in palette:
            tap_picker_control(role)
            node, _, _ = find_settings_control(
                lambda node: node.get("class") == "android.widget.EditText"
                and re.fullmatch(r"#?\s*[0-9A-F]{6}", node.get("text") or ""),
                "six-digit hex field in the open color editor",
            )
            actual[role] = node.get("text").lstrip("#").strip()
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            until("color editor dismissed", lambda: not nodes(snapshot(), "החלת צבע"))
        return actual

    def assert_colors(description, expected):
        actual = current_colors()
        if actual != expected:
            raise AssertionError(f"{description}: expected {expected!r}, got {actual!r}")

    def reopen():
        adb("shell", "am", "force-stop", package)
        start_library(package)
        tap("הגדרות")
        until("Hebrew settings are visible after restart", lambda: nodes(snapshot(), "שפת האפליקציה"))

    # The candidate is a release APK: verify the values shown when reopening
    # each editor rather than attempting to read its private preferences.
    defaults = current_colors()
    if any(defaults[role] == color for role, color in palette.items()):
        raise AssertionError(f"The fixture must change all three default colors: {defaults!r}")
    for role, hex_color in palette.items():
        tap_picker_control(role)
        tap_picker_control("צבע #" + hex_color)
        tap_picker_control("החלת צבע")
    assert_colors("all three manual colors applied independently", palette)
    reopen()
    assert_colors("manual colors survive a cold start", palette)
    tap_picker_control("שחזור ברירות מחדל: ערכת נושא")
    tap_picker_control("שחזור ברירות המחדל")
    assert_colors("reset restores all three initial values", defaults)
    reopen()
    assert_colors("color reset survives a cold start", defaults)
    reopen()
    print("PASS: Hebrew RTL shared picker applies, persists and resets all three manual colors.", flush=True)


def exercise_language_and_appearance(package):
    tap("Settings")
    tap("App language", button=True)
    tap("עברית")
    until("Settings uses Hebrew and shows its selected choice",
          lambda: nodes(snapshot(), "שפת האפליקציה") and nodes(snapshot(), "עברית"))
    def rtl_navigation():
        tree = snapshot()
        video = nodes(tree, "סרטונים")
        settings = nodes(tree, "הגדרות")
        if not (video and settings):
            return False
        def x(node):
            return int(node.get("bounds").split(",")[0][1:])
        return any(x(node) < x(video[-1]) for node in settings)
    until("bottom navigation mirrors in Hebrew", rtl_navigation)
    exercise_manual_palette_hebrew(package)
    tap("שפת האפליקציה", button=True)
    tap("Español")
    until("Settings uses Spanish and shows its selected choice",
          lambda: nodes(snapshot(), "Idioma de la aplicación") and nodes(snapshot(), "Español"))
    section = until("canonical appearance panel is shown in Spanish",
                    lambda: nodes(snapshot(), "Tema"))
    assert section
    adb("shell", "am", "force-stop", package)
    until("Spanish survives a cold start", lambda: start_spanish_library(package))
    tap("Ajustes")
    tap("Idioma de la aplicación", button=True)
    tap("English")
    until("Settings returns to English", lambda: nodes(snapshot(), "App language"))
    tap("App language", button=True)
    tap("Follow system")
    until("Settings follows the emulator language", lambda: nodes(snapshot(), "App language"))
    until("Settings shows System language as the selected option",
          lambda: nodes(snapshot(), "System language") and not nodes(snapshot(), "Done", attribute=("clickable", "true")))
    tap_bottom_tab("Videos")
    until("Videos after leaving hosted Settings", lambda: nodes(snapshot(), "Local videos"))
    print("PASS: language from Settings, RTL navigation, locale persistence and palette control.", flush=True)


def start_spanish_library(package):
    if not is_foreground(r"com\.alroy\.beatdrop.*MainActivity"):
        adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity")
    return nodes(snapshot(), "Videos locales")


def is_foreground(component_pattern):
    activities = adb("shell", "dumpsys", "activity", "activities")
    return any(
        re.search(component_pattern, line)
        for line in activities.splitlines()
        if re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]", line)
    )


def input_focus_lines():
    # WindowManager routes "displays" to DisplayContent's dump, whose
    # mCurrentFocus tracks the input window; "windows" only lists windows.
    displays = adb("shell", "dumpsys", "window", "displays")
    return [line.strip() for line in displays.splitlines()
            if re.search(r"\bmCurrentFocus\s*=", line)]


def input_focus_matches(component_pattern):
    return any(re.search(component_pattern, line) for line in input_focus_lines())


def check_library(count, package):
    root = snapshot()
    marks = [
        node for node in root.iter("node")
        if re.search(rf"^Videos: \d+ · Marked: {count}$", node.get("text", ""))
    ]
    return (
        bool(marks)
        and bool(nodes(root, LIBRARY_SHARE, attribute=("enabled", str(bool(count)).lower())))
        and is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
    )


def start_library(package):
    output = adb("shell", "am", "start", "-W", "-n", package + "/com.alroy.beatdrop.MainActivity")
    if "Status: ok" not in output:
        raise AssertionError("BeatDrop did not start")


def seed_media():
    encoded = ROOT / "tests" / "fixtures" / "synthetic-local-share.mp4.b64"
    payload = base64.b64decode(encoded.read_text().strip(), validate=True)
    with tempfile.TemporaryDirectory(prefix="beatdrop-smoke-") as directory:
        local = Path(directory) / "synthetic.mp4"
        adb("shell", "mkdir", "-p", "/storage/emulated/0/Movies")
        expected = []
        for index, name in enumerate(VIDEOS):
            # A legal MP4 free box distinguishes the clips without changing playback.
            clip = payload + b"\x00\x00\x00\x0cfree" + index.to_bytes(4, "big")
            local.write_bytes(clip)
            expected.append(hashlib.sha256(clip).hexdigest())
            remote = "/storage/emulated/0/Movies/" + name
            adb("push", str(local), remote)
        # A provider call's shell rendering isn't a reliable representation
        # of its returned Bundle. Verify the actual indexed rows instead.
        for name in VIDEOS:
            adb("shell", "content", "call", "--uri", "content://media/",
                "--method", "scan_file", "--arg", "/storage/emulated/0/Movies/" + name)
            query = ('content query --uri content://media/external/video/media '
                     '--projection _id:_display_name --where "_display_name=\'' + name + '\'"')
            until(f"MediaStore video row for {name}", lambda: name in adb("shell", query))

    return expected


RECEIVER_LABEL = "BeatDrop Test Receiver"
RECEIVER_COMPONENT = r"com\.alroy\.beatdrop\.testreceiver/[^ ]*SmokeReceiver"

def tap_test_receiver():
    def receiver_target():
        for node in snapshot().iter("node"):
            labels = (node.get("text", ""), node.get("content-desc", ""))
            if not any(RECEIVER_LABEL in value for value in labels):
                continue
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bounds:
                left, top, right, bottom = map(int, bounds.groups())
                if right > left and bottom > top:
                    return ((left + right) // 2, (top + bottom) // 2)
        return None

    def expand_sheet():
        sizes = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
        width, height = map(int, sizes[-1])
        adb("shell", "input", "swipe", str(width // 2), str(height * 87 // 100),
            str(width // 2), str(height * 35 // 100), "380")

    for _ in range(3):
        try:
            x, y = until("visible synthetic receiver in Sharesheet", receiver_target, seconds=5)
            adb("shell", "input", "tap", str(x), str(y))
            return
        except AssertionError:
            if not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"):
                raise
            expand_sheet()
    tree = snapshot()
    raise AssertionError("Synthetic receiver not shown by Sharesheet. Visible labels: " +
                         repr([node.get("text") or node.get("content-desc")
                               for node in tree.iter("node")
                               if node.get("text") or node.get("content-desc")]))


def exercise_receiver(expected):
    # This is the system Sharesheet, not an explicit launch or a mock.
    tap(LIBRARY_SHARE, button=True)
    tap("Share video", button=True)
    until("system Sharesheet focused before selecting test receiver",
          lambda: input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
    tap_test_receiver()
    until("separate test app received the share", lambda: is_foreground(RECEIVER_COMPONENT))
    result = "DECODED AND RECEIVED " + ",".join(expected)
    until("receiver read exactly the expected videos in order", lambda: nodes(snapshot(), result))
    print(f"PASS: Sharesheet delivered {len(expected)} verified and decodable synthetic clip(s) to the test app.",
          flush=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    until("Back returns to the BeatDrop library", lambda: nodes(snapshot(), "Local videos"))



def exercise_backlog_deleted_clip(package):
    # The separate disposable clip has a real MP4 movie-header creation date. Check
    # actual MediaStore indexing before relying on the fixture in the Backlog matcher.
    source = ROOT / "tests" / "fixtures" / "synthetic-local-share.mp4.b64"
    clip = bytearray(base64.b64decode(source.read_text().strip(), validate=True))
    movie_header = clip.index(b"mvhd")
    assert clip.count(b"mvhd") == 1 and clip[movie_header + 4] == 0
    epoch = int(datetime(2026, 1, 14, 12, tzinfo=timezone.utc).timestamp())
    mp4_time = (epoch + 2082844800).to_bytes(4, "big")
    clip[movie_header + 8:movie_header + 16] = mp4_time * 2
    filename = "BeatDrop-backlog-availability-smoke.mp4"
    remote = "/storage/emulated/0/Movies/" + filename

    def scan():
        adb("shell", "content", "call", "--uri", "content://media/",
            "--method", "scan_file", "--arg", remote)

    def remove():
        adb("shell", "rm", "-f", "--", remote)
        scan()

    query = ('content query --uri content://media/external/video/media '
             '--projection _display_name:datetaken --where "_display_name=\'' + filename + '\'"')
    try:
        with tempfile.TemporaryDirectory(prefix="beatdrop-backlog-availability-") as directory:
            local = Path(directory) / filename
            local.write_bytes(clip)
            adb("push", str(local), remote)
        scan()
        until("synthetic Backlog clip indexed with its known creation date",
              lambda: filename in (row := adb("shell", query))
              and "datetaken=" + str(epoch * 1000) in row)
        tap("Backlog")
        tap("Paste chat text", button=True)
        tap("Paste text from your chat export")
        zone = adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC"
        timestamp = datetime.fromtimestamp(epoch, ZoneInfo(zone)).strftime("%d/%m/%Y, %H:%M").replace(" ", "%s")
        adb("shell", "input", "text", timestamp + "%s-%sTest:%sSynthetic%s0500000001")
        tap("Use text", button=True, resource_id="android:id/button1")
        tap("Find matching videos", button=True)
        geometry = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
        width, height = map(int, geometry[-1])
        adb("shell", "input", "swipe", str(width // 2), str(height * 79 // 100),
            str(width // 2), str(height * 32 // 100), "400")
        candidate = datetime.fromtimestamp(epoch, ZoneInfo(zone)).strftime("%Y-%m-%d %H:%M:%S")
        candidate += " · " + filename

        def open_confirmation():
            tap(candidate, starts=True)
            tap("Share video")
            until("affirmative Backlog share option", lambda: nodes(snapshot(), "Open share menu"))

        open_confirmation()
        tap("Open share menu", button=True)
        until("readable Backlog clip opens Android Sharesheet",
              lambda: input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
        tap_test_receiver()
        until("separate receiver verified the exact Backlog fixture",
              lambda: nodes(snapshot(), "DECODED AND RECEIVED " + hashlib.sha256(clip).hexdigest()))
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        until("return from separate receiver to Backlog",
              lambda: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
              and nodes(snapshot(), "Paste chat text"))
        open_confirmation()
        remove()
        until("removed fixture no longer exists in MediaStore",
              lambda: "No result found" in adb("shell", query))
        tap("Open share menu", button=True)
        until("deleted Backlog clip reports unavailable before any chooser",
              lambda: nodes(snapshot(), "This video is no longer available. Check video access and find matches again.")
              and not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
        tap(candidate, starts=True)
        tap("Add to batch review")
        adb("shell", "input", "swipe", str(width // 2), str(height * 33 // 100),
            str(width // 2), str(height * 80 // 100), "400")
        tap("Review selected videos (1)", button=True)
        tap("Mark these videos", button=True, resource_id="android:id/button1")
        until("deleted video prevents a batch mark and preserves the review",
              lambda: nodes(snapshot(), "A selected video is unavailable. Nothing was marked.")
              and nodes(snapshot(), "Review selected videos (1)")
              and not nodes(snapshot(), "Videos marked in your library. Nothing was sent."))
        print("PASS: Backlog shares the intact synthetic clip and refuses to share or mark it after deletion.",
              flush=True)
    finally:
        remove()
    tap("Videos")
    until("return to local library after Backlog proof", lambda: nodes(snapshot(), "Local videos"))


def report_initial_queue_failure():
    # Collect only synthetic runner evidence; never print raw screen content.
    try:
        focus = {
            "queue_activity": input_focus_matches(r"com[.]alroy[.]beatdrop[^ ]*/[^ ]*QueueActivity"),
            "main_activity": input_focus_matches(r"com[.]alroy[.]beatdrop[^ ]*/[^ ]*MainActivity"),
            "launcher": input_focus_matches(r"com[.]google[.]android[.]apps[.]nexuslauncher[^ ]*/"),
        }
        root = snapshot()
        focus["empty_queue_label"] = bool(nodes(root, "No queued drafts yet."))
        focus["queue_import_action"] = bool(nodes(root, "Import delivery status"))
        focus["launcher_anr"] = bool(nodes(root, "Pixel Launcher isn't responding"))
        print("BeatDrop initial queue evidence: " + json.dumps(focus, sort_keys=True), flush=True)
    except (subprocess.SubprocessError, ET.ParseError) as error:
        print("BeatDrop initial queue evidence unavailable: " + type(error).__name__, flush=True)


def exercise_status_import():
    # Exercise the real DocumentsUI with non-contact synthetic IDs only.
    fixtures = {
        "BeatDrop-smoke-conflict.json": [
            {"id": "beatdrop-synthetic-status", "outcome": "sent"},
            {"id": "beatdrop-synthetic-status", "outcome": "failed"},
        ],
        "BeatDrop-smoke-valid.json": [
            {"id": "beatdrop-synthetic-status", "outcome": "sent"},
        ],
    }
    adb("shell", "mkdir", "-p", "/sdcard/Download")
    with tempfile.TemporaryDirectory(prefix="beatdrop-status-smoke-") as directory:
        for filename, results in fixtures.items():
            source = Path(directory) / filename
            source.write_text(json.dumps({"version": 1, "kind": "beatdrop-delivery-status",
                                          "results": results}), encoding="utf-8")
            adb("push", str(source), "/sdcard/Download/" + filename)
    def open_picker():
        tap("Import delivery status", button=True)
        until("system document picker", lambda: input_focus_matches(r"documentsui[^ ]*/"))

    def select_download(filename):
        def roots_control(node):
            return node.get("content-desc") in {"Show roots", "Open navigation drawer"} or (
                node.get("resource-id", "").endswith(":id/toolbar_navigation_button"))
        def rendered_picker():
            # Input focus can switch before DocumentsUI has an accessibility root.
            ready_to_browse = False
            for node in snapshot().iter("node"):
                if "documentsui" not in node.get("package", ""):
                    continue
                if node.get("text") == filename:
                    return "file"
                if roots_control(node) and node.get("enabled") == "true":
                    ready_to_browse = True
            return "browse" if ready_to_browse else None

        if until(f"rendered DocumentsUI for {filename}", rendered_picker) == "browse":
            _, x, y = find_settings_control(roots_control, "DocumentsUI locations")
            adb("shell", "input", "tap", str(x), str(y))
            tap("Downloads")
        tap(filename)

    try:
        tap_bottom_tab("Queue")
        try:
            until("initial empty synthetic delivery queue", lambda: nodes(snapshot(), "No queued drafts yet."))
        except AssertionError:
            report_initial_queue_failure()
            raise
        open_picker()
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        until("picker cancellation returns unchanged queue", lambda: nodes(snapshot(), "No queued drafts yet."))
        open_picker()
        select_download("BeatDrop-smoke-conflict.json")
        until("conflicting outcomes rejected by real queue import",
              lambda: nodes(snapshot(), "Status file could not be read. Nothing was changed."))
        open_picker()
        select_download("BeatDrop-smoke-valid.json")
        until("positive control reached the status importer",
              lambda: nodes(snapshot(), "Status imported: 0 applied, 1 unknown, 0 ignored."))
        tap_bottom_tab("Videos")
        until("returned to local library", lambda: nodes(snapshot(), "Local videos"))
        tap_bottom_tab("Queue")
        until("no delivery was created", lambda: nodes(snapshot(), "No queued drafts yet."))
        tap_bottom_tab("Videos")
        until("returned to local library", lambda: nodes(snapshot(), "Local videos"))
        print("PASS: DocumentsUI cancellation, conflicting status rejection and valid unknown status; "
              "no queue entries created.", flush=True)
    finally:
        for filename in fixtures:
            adb("shell", "rm", "-f", "--", "/sdcard/Download/" + filename)


def main():
    package = os.environ["PACKAGE"]
    if package not in {"com.alroy.beatdrop", "com.alroy.beatdrop.preview"}:
        raise AssertionError("Unexpected BeatDrop test package")
    if not re.fullmatch(r"emulator-\d+", adb("get-serialno").strip()):
        raise AssertionError("Never seed media on a physical phone")
    def initial_library_controls():
        tree = snapshot()
        return all(nodes(tree, label) for label in ("Local videos", LIBRARY_SHARE, "Videos", "Event", "Queue", "Backlog", "Settings"))

    # UiAutomation sometimes has no root immediately after Android reports a
    # successful start. Retain all launch assertions, but wait for a real tree.
    until("initial Local videos, Share marked videos, and Backlog controls", initial_library_controls)
    adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity",
        "-a", "com.alroy.beatdrop.OPEN_EVENT")
    until("Event entry chooses the Event tab without a confirmation or permission dialog",
          lambda: nodes(snapshot(), "To detect new clips, allow access to all videos.")
          and not nodes(snapshot(), "Cancel"))
    until("Event tab exposes the full-video access requirement without starting a session",
          lambda: nodes(snapshot(), "To detect new clips, allow access to all videos.")
          and nodes(snapshot(), "Choose video access", attribute=("enabled", "true")))
    tap_bottom_tab("Settings")
    assert_recording_readiness("Full video access needed", "BeatDrop notifications turned off")
    tap_bottom_tab("Videos")
    until("return to the library after checking Event access", initial_library_controls)
    exercise_status_import()
    expected_digests = seed_media()
    adb("shell", "pm", "grant", package, "android.permission.READ_MEDIA_VIDEO")
    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("unmarked library and disabled sharing", lambda: check_library(0, package))
    tap_bottom_tab("Settings")
    assert_recording_readiness("Full video access granted", "BeatDrop notifications turned off")
    tap_bottom_tab("Videos")
    until("unmarked library survives the recording readiness check", lambda: check_library(0, package))
    tap_bottom_tab("Event")
    tap("Start an event", button=True)
    def blocked_start_explains_setup():
        tree = snapshot()
        return (nodes(tree, "Enable BeatDrop notifications before starting an event, so you can stop it from the notification.")
                and nodes(tree, "Start an event", attribute=("enabled", "true"))
                and nodes(tree, "Allow notifications", attribute=("enabled", "true"))
                and not nodes(tree, "Cancel"))

    until("start with denied notifications keeps the event inactive and does not prompt",
          blocked_start_explains_setup)
    tap_bottom_tab("Videos")
    until("blocked event start preserves the local library", lambda: check_library(0, package))
    def both_clips_visible():
        root = snapshot()
        return all(nodes(root, name, starts=True) for name in VIDEOS)

    until("both synthetic clips in the visible library", both_clips_visible)
    def indexed_duration(name):
        query = ('content query --uri content://media/external/video/media '
                 '--projection duration --where "_display_name=\'' + name + '\'"')
        match = re.search(r"duration=(\d+)", adb("shell", query))
        return int(match.group(1)) if match and int(match.group(1)) > 0 else None

    durations = {name: until(f"indexed duration for {name}", lambda: indexed_duration(name)) for name in VIDEOS}

    def library_durations_match_index():
        root = snapshot()
        for name, duration in durations.items():
            seconds = (duration + 999) // 1000
            minutes, seconds = divmod(seconds, 60)
            suffix = f" · {minutes:02d}:{seconds:02d}"
            if not any(node.get("text", "").endswith(suffix) for node in nodes(root, name, starts=True)):
                return False
        return True

    until("both real library rows show their indexed clip lengths", library_durations_match_index)

    tap(VIDEOS[0], starts=True)
    until("one available marked clip", lambda: check_library(1, package))
    tap("Search video names")
    adb("shell", "input", "text", "UNSELECTED%sBeatDrop")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")

    hidden_notice = "1 marked video is hidden by search and stays selected."

    def search_preserves_hidden_mark():
        tree = snapshot()
        return (nodes(tree, VIDEOS[1], starts=True) and not nodes(tree, VIDEOS[0], starts=True)
                and nodes(tree, "Videos: 1 · Marked: 1") and nodes(tree, hidden_notice)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "true")))

    until("case-insensitive search matches terms out of filename order; hidden mark stays shareable",
          search_preserves_hidden_mark)
    tap("Marked only")
    reveal = "Show matching videos"

    def empty_marked_view_offers_recovery():
        tree = snapshot()
        return (nodes(tree, reveal, attribute=("enabled", "true"))
                and not any(nodes(tree, name, starts=True) for name in VIDEOS)
                and nodes(tree, hidden_notice)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "true")))

    until("empty marked view can reveal matches without clearing marks", empty_marked_view_offers_recovery)
    tap(reveal, button=True)
    until("recovery preserves the search and previously marked video",
          lambda: search_preserves_hidden_mark() and not nodes(snapshot(), reveal))
    print("PASS: the empty marked-only view revealed matches and kept the search and mark.", flush=True)
    tab_names = ("Videos", "Event", "Queue", "Backlog", "Settings")
    def navigation_geometry():
        bar = next((node for node in snapshot().iter("node")
                    if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)
        if bar is None:
            return None
        labels = [nodes(bar, name) for name in tab_names]
        if not all(labels):
            return None
        return (bar.get("bounds"), tuple(node[0].get("bounds") for node in labels))

    original_nav = until("the Videos bottom bar is measured", navigation_geometry)
    active = lambda activity: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?" + activity + r"\b")

    def main_window():
        matches = [line for line in input_focus_lines()
                   if re.search(re.escape(package) + r"/[^ ]*MainActivity\b", line)]
        return matches[0] if len(matches) == 1 else None

    initial_window = until("the original MainActivity input window", main_window)

    def stable_tab(name, target):
        tap_bottom_tab(name)
        until(f"{name} renders in the original window with unchanged bottom-bar geometry",
              lambda: target() and main_window() == initial_window
              and navigation_geometry() == original_nav)

    stable_tab("Settings", lambda: nodes(snapshot(), "App language"))
    stable_tab("Queue", lambda: nodes(snapshot(), "Import delivery status"))
    stable_tab("Backlog", lambda: nodes(snapshot(), "Paste chat text"))
    pasted = "Chat imported. Choose Find matching videos."
    paste_hint = "Paste text from your chat export"
    until("Backlog starts without imported text", lambda: nodes(snapshot(), "No chat imported"))
    tap("Paste chat text", button=True)
    until("the paste dialog shows its text field", lambda: nodes(snapshot(), paste_hint))
    tap("Cancel", button=True, resource_id="android:id/button2")
    until("cancel leaves Backlog without imported text",
          lambda: nodes(snapshot(), "No chat imported") and not nodes(snapshot(), paste_hint))
    tap("Paste chat text", button=True)
    tap(paste_hint)
    adb("shell", "input", "text", "12/11/2026,%s12:00%s-%sTest:%sSynthetic%s0500000001")
    until("the synthetic line is in the dialog", lambda: any("Test: Synthetic" in node.get("text", "") for node in snapshot().iter("node")
                 if node.get("class", "").endswith("EditText")))
    tap("Use text", button=True, resource_id="android:id/button1")
    until("explicit paste acceptance updates Backlog",
          lambda: nodes(snapshot(), pasted) and not nodes(snapshot(), paste_hint))
    tap("Find matching videos", button=True)
    until("day-first results are shown", lambda: nodes(snapshot(), "2026-11-12T12:00 | ", starts=True))
    tap("Dates are day/month/year")
    def old_matches_cleared():
        tree = snapshot()
        return (nodes(tree, "Matching options changed. Search again to review current matches.")
                and not nodes(tree, "2026-11-12T12:00 | ", starts=True))
    until("editing date order invalidates old matches", old_matches_cleared)
    tap("Find matching videos", button=True)
    until("search again uses month-first date", lambda: nodes(snapshot(), "2026-12-11T12:00 | ", starts=True))
    print("PASS: Backlog keeps the imported text and only presents matches for the current date order.", flush=True)
    stable_tab("Event", lambda: active("MainActivity") and nodes(snapshot(), "Start an event", starts=True))
    stable_tab("Videos", search_preserves_hidden_mark)
    tap("Settings")
    until("Settings reopens from the filtered library", lambda: nodes(snapshot(), "App language"))
    tap_bottom_tab("Videos")
    until("returning from Settings restores search and the hidden mark", search_preserves_hidden_mark)
    tap("UNSELECTED BeatDrop")
    adb("shell", "input", "text", "ZZZZ")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def empty_search_keeps_mark():
        tree = snapshot()
        return (nodes(tree, "No matching videos · Marked: 1")
                and nodes(tree, hidden_notice)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "true")))

    until("empty search clearly shows the preserved marked clip", empty_search_keeps_mark)
    tap("Clear search", button=True)
    until("clearing filename search restores both rows and preserves the mark",
          lambda: both_clips_visible() and check_library(1, package)
          and not nodes(snapshot(), hidden_notice))
    tap(LIBRARY_SHARE, button=True)

    def confirmed_filenames(confirmation, selected):
        seconds = (sum(durations[name] for name in selected) + 999) // 1000
        minutes, seconds = divmod(seconds, 60)
        expected_total = f"Total playback: {minutes:02d}:{seconds:02d}"
        for node in nodes(snapshot(), confirmation, starts=True):
            lines = node.get("text", "").splitlines()
            numbered = [line for line in lines if re.match(r"^\d+\. ", line)]
            if expected_total in lines and numbered == [f"{i}. {name}" for i, name in enumerate(selected, start=1)]:
                return True
        return False

    until("one-clip confirmation names only the marked video",
          lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    tap("Preview video", button=True)
    until("the single reviewed clip prepares without autoplay",
          lambda: nodes(snapshot(), "Preview ready") and nodes(snapshot(), "Play preview"))
    tap("Back to review", button=True)
    until("single-clip preview preserves its mark and review",
          lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    tap("Cancel", button=True)
    until("Cancel returns to BeatDrop with the mark intact", lambda: check_library(1, package))
    print("PASS: both synthetic videos were shown; exactly one was marked; Cancel retained it.", flush=True)

    tap(LIBRARY_SHARE, button=True)
    until("confirmation still says exactly one clip", lambda: nodes(snapshot(), CONFIRMATION, starts=True))
    tap("Share video", button=True)
    chooser_component = r"/[^ ]*ChooserActivity[A-Za-z]*\b"
    def chooser_input_ready():
        return is_foreground(chooser_component) and input_focus_matches(chooser_component)

    # Activity resume can precede its actual input-focused window. Sending
    # Back before that window is ready can go to the underlying activity.
    try:
        until("input-focused Android system Sharesheet", chooser_input_ready)
    except AssertionError:
        print(f"Focus diagnostic on synthetic emulator: {input_focus_lines()}", flush=True)
        raise
    print("PASS: the real Android Sharesheet gained input focus; no destination was selected.", flush=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    try:
        until("Sharesheet no longer owns Back input", lambda: not input_focus_matches(chooser_component), seconds=6)
    except AssertionError:
        if not chooser_input_ready():
            raise
        # Some platform sheets collapse on the first Back. Act only when
        # this is still the focused Chooser, never when another UI took over.
        adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def back_at_library():
        return (is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
                and bool(nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "true"))))

    try:
        until("Back returns to BeatDrop with an enabled share action", back_at_library)
    except AssertionError:
        print(f"After Back: chooser still focused = {is_foreground(chooser_component)}", flush=True)
        raise
    # The live app may show a delivery notice in place of its mark count.
    # Confirm the actual carried selection by reopening its one-video dialog.
    tap(LIBRARY_SHARE, button=True)
    until("Back preserved the one-video confirmation", lambda: nodes(snapshot(), CONFIRMATION, starts=True))
    tap("Cancel", button=True)
    print("PASS: Android Back returned to BeatDrop and the one-video selection was retained.", flush=True)

    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("mark persists after restarting BeatDrop", lambda: check_library(1, package))
    tap("Marked only")
    def marked_only_keeps_only_the_selected_video():
        tree = snapshot()
        return (nodes(tree, VIDEOS[0], starts=True) and not nodes(tree, VIDEOS[1], starts=True)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "true")))
    until("marked-only view shows just the selected clip", marked_only_keeps_only_the_selected_video)
    tap("Marked only")
    until("leaving marked-only restores both clips without changing the selection",
          lambda: nodes(snapshot(), VIDEOS[1], starts=True) and check_library(1, package))
    assert not nodes(snapshot(), "Mark all 2 matches"), "Bulk mark should not appear without a search"
    tap("Search video names")
    adb("shell", "input", "text", "BeatDrop%sSynthetic")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Mark all 2 matches", button=True)
    until("both clips, including the accented filename, match and can be unmarked together",
          lambda: check_library(2, package) and nodes(snapshot(), "Unmark all 2 matches"))
    tap("Unmark all 2 matches", button=True)
    until("the matching clips are unmarked, without removing them",
          lambda: check_library(0, package) and nodes(snapshot(), "Mark all 2 matches"))
    # Set the first selection explicitly: a new bulk selection follows the
    # current library sort, not the erased selection order after unmarking.
    tap(VIDEOS[0], starts=True)
    until("the first video can be marked again", lambda: check_library(1, package))
    tap("Mark all 2 matches", button=True)
    until("the same clips can be marked again", lambda: check_library(2, package))
    tap("Clear search", button=True)
    until("clearing the search preserves both marks", lambda: check_library(2, package))
    tap(LIBRARY_SHARE, button=True)
    until("two-clip confirmation names both marked videos", lambda: confirmed_filenames(
        "Share 2 marked videos?", VIDEOS))
    tap("Cancel", button=True)
    until("share cancellation keeps both marks", lambda: check_library(2, package))

    tap(LIBRARY_SHARE, button=True)
    tap("Edit selection", button=True)
    until("numbered unmark choices are displayed", lambda: nodes(snapshot(), "2. " + VIDEOS[1]))
    tap("Back to review", button=True)
    until("back keeps both marked videos", lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS))
    tap("Edit selection", button=True)
    tap("Preview video", button=True)
    tap(VIDEOS[1])
    until("the selected synthetic clip prepares for local playback",
          lambda: nodes(snapshot(), "Preview ready") and nodes(snapshot(), VIDEOS[1]))
    tap("Play preview", button=True)
    until("playback ends and can be replayed",
          lambda: nodes(snapshot(), "Preview finished") and nodes(snapshot(), "Replay preview"))
    tap("Replay preview", button=True)
    until("the same selected clip can play again", lambda: nodes(snapshot(), "Preview finished"))
    tap("Back to review", button=True)
    until("preview returns to the original review without changing marks",
          lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS))
    tap("Edit selection", button=True)
    tap("Reverse order", button=True)
    until("reversing keeps both videos but swaps their order",
          lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS[::-1]))
    tap("Edit selection", button=True)
    tap("Reverse order", button=True)
    until("reversing again restores original review order",
          lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS))
    tap("Edit selection", button=True)
    tap("2. " + VIDEOS[1])
    until("unmark returns to a one-video confirmation", lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    tap("Unmark this video", button=True)
    until("unmarking the last video returns to the library with sharing disabled",
          lambda: check_library(0, package))
    until("both unmarked media files remain listed", both_clips_visible)
    tap(VIDEOS[0], starts=True)
    tap(VIDEOS[1], starts=True)
    until("the unmarked file can be selected again", lambda: check_library(2, package))
    print("PASS: review can unmark one clip without deleting it; Back leaves both marks intact.", flush=True)

    clear_message = "Remove all marks? No videos will be deleted."
    tap("Clear marks", button=True)
    until("clear marks confirmation", lambda: nodes(snapshot(), clear_message))
    tap("Cancel", button=True)
    until("clear cancellation keeps both marks", lambda: check_library(2, package))
    tap("Clear marks", button=True)
    until("clear marks reconfirmation", lambda: nodes(snapshot(), clear_message))
    # Dialog and library both expose a Clear marks button. Tap the dialog's
    # platform-positive button, not the action behind the confirmation.
    tap("Clear marks", button=True, resource_id="android:id/button1")
    until("clearing marks disables sharing", lambda: check_library(0, package))
    until("clearing marks leaves both media files listed", both_clips_visible)
    print("PASS: batch confirmation counts both clips, clear Cancel keeps marks, "
          "and clear confirmation leaves both videos listed.", flush=True)

    with tempfile.TemporaryDirectory(prefix="beatdrop-receiver-") as directory:
        apk = Path(directory) / "receiver.apk"
        subprocess.run(["bash", str(ROOT / "scripts/build-device-receiver.sh"), str(apk)],
                       cwd=ROOT, check=True, timeout=90)
        adb("install", str(apk))
        try:
            for action in ("SEND", "SEND_MULTIPLE"):
                result = adb("shell", "cmd", "package", "query-activities", "--brief",
                             "-a", f"android.intent.action.{action}", "-t", "'video/*'")
                assert "com.alroy.beatdrop.testreceiver" in result, result
            tap(VIDEOS[0], starts=True)
            until("one mark before receiver test", lambda: check_library(1, package))
            exercise_receiver(expected_digests[:1])
            tap(VIDEOS[1], starts=True)
            until("two marks before receiver test", lambda: check_library(2, package))
            # Re-mark the first video last, reversing the confirmation order.
            tap(VIDEOS[0], starts=True)
            until("one mark after unmarking the first clip", lambda: check_library(1, package))
            tap(VIDEOS[0], starts=True)
            until("two marks in reversed order", lambda: check_library(2, package))
            tap(LIBRARY_SHARE, button=True)
            until("review follows the newly selected attachment order",
                  lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS[::-1]))
            tap("Cancel", button=True)
            adb("shell", "am", "force-stop", package)
            start_library(package)
            until("two marks reload after process restart", lambda: check_library(2, package))
            tap(LIBRARY_SHARE, button=True)
            until("reopened review retains the explicit video order",
                  lambda: confirmed_filenames("Share 2 marked videos?", VIDEOS[::-1]))
            tap("Cancel", button=True)
            exercise_receiver(expected_digests[::-1])

            # This is a synthetic label, not a contact or an external destination.
            tap(VIDEOS[0], starts=True, hold=True)
            tap("Assign recipients")
            tap("Name or phone number, one per line")
            adb("shell", "input", "text", "Synthetic%sgroup")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            tap("OK", button=True, resource_id="android:id/button1")
            until("one local group assigned but both marks kept", lambda: check_library(2, package))
            tap("Share by recipient", button=True)
            tap("Synthetic group · 1 videos")
            until("only the grouped clip is proposed for the local label",
                  lambda: nodes(snapshot(), "Share 1 marked videos for Synthetic group?", starts=True))
            tap("Share video", button=True)
            until("recipient subset opens Android Sharesheet without a target being selected",
                  chooser_input_ready)
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            try:
                until("recipient Sharesheet no longer owns Back input",
                      lambda: not input_focus_matches(chooser_component), seconds=6)
            except AssertionError:
                if not chooser_input_ready():
                    raise
                adb("shell", "input", "keyevent", "KEYCODE_BACK")
            until("cancelling recipient sharing preserves the complete marked list",
                  lambda: check_library(2, package))
            exercise_backlog_deleted_clip(package)
        finally:
            adb("uninstall", "com.alroy.beatdrop.testreceiver")

    # The previous scenarios navigated away and reloaded a persisted set of marks.
    # Rebuild both marks in this screen so this review has a known attachment order.
    until("both fixture rows and the existing marks are ready",
          lambda: both_clips_visible() and check_library(2, package))
    tap("Clear marks", button=True)
    until("clear only the synthetic fixture marks", lambda: nodes(snapshot(), clear_message))
    tap("Clear marks", button=True, resource_id="android:id/button1")
    until("the fixture's marks have been reset", lambda: check_library(0, package))
    for index, filename in enumerate(reversed(VIDEOS), start=1):
        tap(filename, starts=True)
        until(f"{index} marks for the deletion review", lambda: check_library(index, package))

    # Delete only the known synthetic fixture while its current review is open.
    tap(LIBRARY_SHARE, button=True)
    until("review is open before removing a marked fixture", lambda: confirmed_filenames(
        "Share 2 marked videos?", VIDEOS[::-1]))
    fixture = "/storage/emulated/0/Movies/" + VIDEOS[1]
    adb("shell", "rm", "--", fixture)
    adb("shell", "content", "call", "--uri", "content://media/",
        "--method", "scan_file", "--arg", fixture)
    query = ('content query --uri content://media/external/video/media '
             '--projection _id:_display_name --where "_display_name=\'' + VIDEOS[1] + '\'"')
    until("removed synthetic video is no longer indexed", lambda: "No result found" in adb("shell", query))
    tap("Share video", button=True)
    action = "Clear unavailable marks"
    until("failed readability refreshes the library and keeps the unavailable mark",
          lambda: nodes(snapshot(), action)
          and nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "false"))
          and not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
    until("unavailable selection explains why sharing is blocked",
          lambda: nodes(snapshot(), "Videos: 1 · Marked: 2 · Unavailable: 1. Restore access or clear unavailable marks to share."))
    # Filtering to the now-missing marked fixture must not hide the reason Share is disabled.
    tap("Search video names")
    adb("shell", "input", "text", "UNSELECTED%sBeatDrop")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Marked only")
    def empty_marked_view_explains_unavailable_clip():
        tree = snapshot()
        return (nodes(tree, "Videos: 0 · Marked: 2 · Unavailable: 1. Restore access or clear unavailable marks to share.")
                and not nodes(tree, "No marked videos in this view")
                and nodes(tree, action)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "false")))

    until("unavailable mark recovery remains visible in an empty marked-only view",
          empty_marked_view_explains_unavailable_clip)
    tap("Marked only")
    tap("Clear search", button=True)
    until("clearing the filter reveals the remaining marked clip",
          lambda: nodes(snapshot(), VIDEOS[0], starts=True) and nodes(snapshot(), action))
    # Revoking access must never convert unknown files into removable marks.
    permission = "android.permission.READ_MEDIA_VIDEO"
    adb("shell", "pm", "revoke", package, permission)
    try:
        adb("shell", "am", "force-stop", package)
        start_library(package)

        def permission_recovery_is_available():
            root = snapshot()
            return (nodes(root, "Choose video access", attribute=("enabled", "true"))
                    and nodes(root, LIBRARY_SHARE, attribute=("enabled", "false"))
                    and not nodes(root, action))

        until("access recovery is shown without a selective clear action",
              permission_recovery_is_available)
    finally:
        adb("shell", "pm", "grant", package, permission)
    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("full access recovers the unavailable mark", lambda: nodes(snapshot(), action))
    tap(action, button=True)
    tap("Cancel", button=True)
    until("cancel preserves unavailable mark", lambda: nodes(snapshot(), action))
    tap(action, button=True)
    tap(action, button=True, resource_id="android:id/button1")
    until("one available mark remains and sharing is enabled", lambda: check_library(1, package))
    tap(LIBRARY_SHARE, button=True)
    until("only the still-available fixture is ready to share",
          lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    tap("Cancel", button=True)
    print("PASS: clearing unavailable marks preserves available selections.", flush=True)
    exercise_language_and_appearance(package)

    print("PASS: real MediaStore clips, one mark, confirmation, cancel, Android Sharesheet, "
          "Back, and mark persistence before receiver verification.")


if __name__ == "__main__":
    main()
