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


def screen_size():
    sizes = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    return map(int, sizes[-1])


def node_bounds(node):
    bounds = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", node.get("bounds", ""))
    return tuple(map(int, bounds.groups())) if bounds else None


def find_visible(predicate, description):
    """Find a matching node whose centre is actually on screen, scrolling to it.

    The redesigned Home/Queue/Settings pages are taller than the viewport:
    a matching node in the hierarchy may sit below the fold (or under the
    bottom navigation bar), where a raw tap at its centre would hit the
    navigation bar or nothing at all. Only a centre inside the viewport and
    above the bottom bar counts as tappable; otherwise swipe towards it.
    """
    width, height = screen_size()
    absent_polls = 0
    for attempt in range(24):
        tree = until(f"hierarchy while finding {description!r}", snapshot)
        bars = [node for node in tree.iter("node")
                if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")]
        nav_top = height
        if bars:
            bounds = node_bounds(bars[0])
            if bounds and 0 < bounds[1] < height:
                nav_top = bounds[1]
        matches = [node for node in tree.iter("node") if predicate(node)]
        for node in matches:
            bounds = node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            x, y = (left + right) // 2, (top + bottom) // 2
            if right > left and bottom > top and 0 <= x < width and 0 < y < nav_top:
                return node, x, y
        if matches:
            # Scroll towards the first match: below the bar means swipe the
            # content up, above the top means swipe it back down.
            bounds = node_bounds(matches[0])
            if bounds and bounds[3] <= 0:
                start, end = height // 3, height * 3 // 4
            else:
                start, end = height * 3 // 4, height // 3
            adb("shell", "input", "swipe", str(width // 2), str(start),
                str(width // 2), str(end), "350")
            absent_polls = 0
        elif absent_polls < 12:
            # The target may simply not have rendered yet (dialog opening,
            # async refresh); wait before assuming it needs scrolling to.
            absent_polls += 1
            time.sleep(0.6)
        elif attempt < 18:
            adb("shell", "input", "swipe", str(width // 2), str(height * 3 // 4),
                str(width // 2), str(height // 3), "350")
        else:
            adb("shell", "input", "swipe", str(width // 2), str(height // 3),
                str(width // 2), str(height * 3 // 4), "350")
    raise AssertionError(f"Visible control missing: {description!r}")


def tap(label, *, starts=False, button=False, resource_id=None, hold=False):
    def matches(node):
        name = node.get("text", "")
        if not (name.startswith(label) if starts else name.casefold() == label.casefold()):
            return False
        if node.get("enabled") != "true":
            return False
        if button and not node.get("class", "").endswith("Button"):
            return False
        return not resource_id or node.get("resource-id") == resource_id

    _, x, y = find_visible(matches, f"clickable {label!r}")
    if hold:
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "800")
    else:
        adb("shell", "input", "tap", str(x), str(y))


def tap_mark(name):
    # Tapping a Home card opens recipient capture; marking is the card's
    # checkbox, labelled "Mark for sharing: <name>" for accessibility. The
    # same clip can appear under both Needs recipients and Recent videos;
    # find_visible taps the first on-screen copy.
    label = "Mark for sharing: " + name
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == label and node.get("enabled") == "true",
        f"mark checkbox for {name!r}")
    adb("shell", "input", "tap", str(x), str(y))


def tap_card(name, *, hold=False):
    # The card title is the exact filename; tapping it opens recipient
    # capture, long-pressing opens the review menu.
    tap(name, hold=hold)


def assert_visible(label, *, enabled=False):
    """Assert a label is actually on screen, scrolling the page to it.

    Off-fold ScrollView children are absent from the uiautomator hierarchy,
    so a plain snapshot search can never see the bottom of a tall page
    (the Event tab's Permissions card, for one). Checking labels in
    top-to-bottom page order keeps the scrolling monotonic.
    """
    find_visible(
        lambda node: node.get("text", "").casefold() == label.casefold()
        and (not enabled or node.get("enabled") == "true"),
        f"visible {label!r}" + (" (enabled)" if enabled else ""))


def scroll_to_page_top():
    # Explicit swipes back to the top of a tall page, so the next
    # top-of-page assertion does not pay find_visible's absent-target
    # search (which assumes the target is below and only reverses late).
    width, height = screen_size()
    for _ in range(4):
        adb("shell", "input", "swipe", str(width // 2), str(height // 3),
            str(width // 2), str(height * 3 // 4), "350")


def assert_share_enabled(expected):
    node, _, _ = find_visible(
        lambda node: node.get("text") == LIBRARY_SHARE
        and node.get("class", "").endswith("Button"),
        "Share marked videos button on Home")
    actual = node.get("enabled") == "true"
    if actual != expected:
        raise AssertionError(
            f"Share marked videos enabled={actual}, expected {expected}")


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
    # Scroll only when the requested control is not already on screen.
    return find_visible(
        lambda node: predicate(node) and node.get("enabled") == "true", description)


def assert_connected_apps():
    # Settings names each integration for what it is, under the capability
    # tier that decides the link source. The emulator has no loaded module,
    # so the link source is Drive whether or not passive root signs exist.
    until("Settings before checking connected apps",
          lambda: nodes(snapshot(), "App language"))
    find_settings_control(lambda node: node.get("text") == "Capability tier",
                          "Capability tier")
    find_settings_control(
        lambda node: node.get("text", "").startswith("Current tier: ")
        and node.get("text") in ("Current tier: Normal (no root)", "Current tier: Root"),
        "current capability tier without the module")
    for label in ("Normal — no root needed",
                  "BeatDrop module: not detected — the camera button and Photos link need it",
                  "Link source: Google Drive — pending until the Drive link is captured.",
                  "WhatsApp — draft with the link, you press send"):
        find_settings_control(lambda node, label=label: node.get("text") == label, label)
    find_settings_control(
        lambda node: node.get("text", "").startswith(
            "Instagram: Muse handoff from @eitansshots"),
        "Instagram Muse handoff line")
    print("PASS: Settings shows the capability tier and connected apps "
          "(Camera module, Drive link, WhatsApp draft, Instagram handoff).", flush=True)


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
        tap_bottom_tab("הגדרות")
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
    tap_bottom_tab("Settings")
    tap("App language", button=True)
    tap("עברית")
    until("Settings uses Hebrew and shows its selected choice",
          lambda: nodes(snapshot(), "שפת האפליקציה") and nodes(snapshot(), "עברית"))
    def rtl_navigation():
        bar = next((node for node in snapshot().iter("node")
                    if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)
        if bar is None:
            return False
        home = nodes(bar, "בית")
        settings = nodes(bar, "הגדרות")
        if not (home and settings):
            return False
        def x(node):
            return int(node.get("bounds").split(",")[0][1:])
        return any(x(node) < x(home[-1]) for node in settings)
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
    tap_bottom_tab("Ajustes")
    tap("Idioma de la aplicación", button=True)
    tap("English")
    until("Settings returns to English", lambda: nodes(snapshot(), "App language"))
    tap("App language", button=True)
    tap("Follow system")
    until("Settings follows the emulator language", lambda: nodes(snapshot(), "App language"))
    until("Settings shows System language as the selected option",
          lambda: nodes(snapshot(), "System language") and not nodes(snapshot(), "Done", attribute=("clickable", "true")))
    tap_bottom_tab("Home")
    until("Home after leaving hosted Settings",
          lambda: nodes(snapshot(), "Ready when they are")
          and nodes(snapshot(), "Recent videos"))
    print("PASS: language from Settings, RTL navigation, locale persistence and palette control.", flush=True)


def start_spanish_library(package):
    if not is_foreground(r"com\.alroy\.beatdrop.*MainActivity"):
        adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity")
    return nodes(snapshot(), "Listo cuando ellos lo estén") and nodes(snapshot(), "Inicio")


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
    if not is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"):
        return False
    # The status line and the Marked videos section are not always in the
    # hierarchy at the current scroll position. When the status line is
    # present it must agree exactly; the checked mark checkboxes (one per
    # card copy, so count distinct filenames) must agree either way, and a
    # present Share button must have the matching enabled state. The Share
    # enabled state is also asserted directly, after scrolling to it, at
    # the unmarked and first-marked points via assert_share_enabled.
    statuses = [node.get("text", "") for node in root.iter("node")
                if re.fullmatch(r"Videos: \d+ · Marked: \d+", node.get("text", ""))]
    if statuses and not any(
            re.fullmatch(rf"Videos: \d+ · Marked: {count}", text) for text in statuses):
        return False
    checked = {node.get("content-desc", "").removeprefix("Mark for sharing: ")
               for node in root.iter("node")
               if node.get("content-desc", "").startswith("Mark for sharing: ")
               and node.get("checked") == "true"}
    if len(checked) != count:
        return False
    share = [node for node in root.iter("node")
             if node.get("text") == LIBRARY_SHARE
             and node.get("class", "").endswith("Button")]
    return all(node.get("enabled") == str(bool(count)).lower() for node in share)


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
    until("Back returns to BeatDrop Home",
          lambda: nodes(snapshot(), "Ready when they are")
          and nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "true")))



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
        tap_bottom_tab("Queue")
        tap("Backlog", button=True)
        until("Backlog mode inside Queue", lambda: nodes(snapshot(), "Paste chat text")
              and nodes(snapshot(), "Delivery"))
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
    tap_bottom_tab("Home")
    until("return to Home after Backlog proof",
          lambda: nodes(snapshot(), "Ready when they are") and check_library(2, package))


def report_initial_queue_failure():
    # Collect only synthetic runner evidence; never print raw screen content.
    try:
        focus = {
            "queue_activity": input_focus_matches(r"com[.]alroy[.]beatdrop[^ ]*/[^ ]*QueueActivity"),
            "main_activity": input_focus_matches(r"com[.]alroy[.]beatdrop[^ ]*/[^ ]*MainActivity"),
            "launcher": input_focus_matches(r"com[.]google[.]android[.]apps[.]nexuslauncher[^ ]*/"),
        }
        root = snapshot()
        focus["empty_queue_label"] = bool(nodes(root, "No deliveries waiting."))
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
        def empty_delivery_queue():
            tree = snapshot()
            return all(nodes(tree, label) for label in (
                "Sharing queue", "Delivery", "Backlog", "No deliveries waiting.",
                "Nothing waiting", "Export queue for Muse", "Import delivery status"))

        try:
            until("initial empty synthetic delivery queue", empty_delivery_queue)
        except AssertionError:
            report_initial_queue_failure()
            raise
        tap("Backlog", button=True)
        until("Backlog toggle reaches the backlog controls inside Queue",
              lambda: nodes(snapshot(), "Paste chat text")
              and nodes(snapshot(), "No chat imported")
              and not nodes(snapshot(), "Import delivery status"))
        tap("Delivery", button=True)
        until("Delivery toggle returns to the empty delivery queue", empty_delivery_queue)
        open_picker()
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        until("picker cancellation returns unchanged queue", empty_delivery_queue)
        open_picker()
        select_download("BeatDrop-smoke-conflict.json")
        until("conflicting outcomes rejected by real queue import",
              lambda: nodes(snapshot(), "Status file could not be read. Nothing was changed."))
        open_picker()
        select_download("BeatDrop-smoke-valid.json")
        until("positive control reached the status importer",
              lambda: nodes(snapshot(), "Status imported: 0 applied, 1 unknown, 0 ignored."))
        tap_bottom_tab("Home")
        until("returned to Home", lambda: nodes(snapshot(), "Ready when they are"))
        tap_bottom_tab("Queue")
        until("no delivery was created", empty_delivery_queue)
        tap_bottom_tab("Home")
        until("returned to Home", lambda: nodes(snapshot(), "Ready when they are"))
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
    def initial_home_controls():
        tree = snapshot()
        bar = next((node for node in tree.iter("node")
                    if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)
        if bar is None:
            return False
        # Exactly four bottom tabs, in order; Backlog is not a tab any more
        # and there is no video-name search on Home.
        tabs = sorted(
            (int(node_bounds(node)[0]), node.get("text"))
            for node in bar.iter("node")
            if node.get("text") in ("Home", "Event", "Queue", "Settings", "Backlog", "Videos")
            and node_bounds(node))
        return ([label for _, label in tabs] == ["Home", "Event", "Queue", "Settings"]
                and all(nodes(tree, label) for label in (
                    "Ready when they are", "Needs recipients", "Recent videos",
                    "Marked videos", LIBRARY_SHARE))
                and not nodes(tree, "Search video names"))

    # UiAutomation sometimes has no root immediately after Android reports a
    # successful start. Retain all launch assertions, but wait for a real tree.
    until("initial Home hero, recent videos, marked section and four tabs",
          initial_home_controls)
    adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity",
        "-a", "com.alroy.beatdrop.OPEN_EVENT")
    until("Event entry chooses the Event tab without a confirmation or permission dialog",
          lambda: nodes(snapshot(), "To detect new clips, allow access to all videos.")
          and not nodes(snapshot(), "Cancel"))
    # The Event page is taller than the viewport (How, Session, Tier,
    # Permissions), and off-fold children are absent from the hierarchy,
    # so assert each label on screen in top-to-bottom page order instead
    # of requiring the whole page in one snapshot. "Choose video access"
    # is the last control on the page; without scrolling it never appears.
    for label in ("How the camera button works",
                  "Tap — one video. The next finished video asks for recipients, then the mode turns off.",
                  "Long press — event. Every finished video asks for recipients until you stop.",
                  "Tap again — stop. No dialog opens and the camera stays in front while you film.",
                  "Event session",
                  "To detect new clips, allow access to all videos."):
        assert_visible(label)
    assert_visible("Start one video", enabled=True)
    assert_visible("Start event", enabled=True)
    # Stop sits directly under the start row in the same Session card, so
    # its absence from this snapshot means no session was started.
    assert not nodes(snapshot(), "Stop event"), \
        "Event entry must not start a session"
    for label in ("Your tier", "Permissions",
                  "Allow notifications so each finished video can ask for its recipients."):
        assert_visible(label)
    assert_visible("Allow notifications", enabled=True)
    assert_visible("Choose video access", enabled=True)
    tap_bottom_tab("Settings")
    assert_connected_apps()
    assert_recording_readiness("Full video access needed", "BeatDrop notifications turned off")
    tap_bottom_tab("Home")
    until("return to Home after checking Event access", initial_home_controls)
    exercise_status_import()
    expected_digests = seed_media()
    adb("shell", "pm", "grant", package, "android.permission.READ_MEDIA_VIDEO")
    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("unmarked Home library", lambda: check_library(0, package))
    assert_share_enabled(False)
    until("Home hero offers one video, event and camera",
          lambda: nodes(snapshot(), "One video", attribute=("enabled", "true"))
          and nodes(snapshot(), "Camera", attribute=("enabled", "true")))
    tap_bottom_tab("Settings")
    assert_recording_readiness("Full video access granted", "BeatDrop notifications turned off")
    tap_bottom_tab("Home")
    until("unmarked library survives the recording readiness check", lambda: check_library(0, package))
    # Notifications are surfaced, not a gate: starting works without them,
    # Allow notifications stays visible, and stopping restores the library.
    # Session controls and the Permissions card cannot share one snapshot
    # on this tall page, so assert them on screen in page order and
    # scroll back to the Session card before tapping its controls. The
    # negative checks run on a snapshot taken at the Session card, where
    # the absent control would sit if it were shown.
    tap_bottom_tab("Event")
    scroll_to_page_top()
    assert_visible("Nothing is running. Start one video or an event here, or use the BeatDrop button in the camera.")
    assert_visible("Start one video", enabled=True)
    assert_visible("Start event", enabled=True)
    assert not nodes(snapshot(), "Stop event"), "inactive Event tab shows no Stop"
    assert not nodes(snapshot(), "Cancel"), "inactive Event tab shows no dialog"
    assert_visible("Allow notifications", enabled=True)
    scroll_to_page_top()
    tap("Start event", button=True)
    # Starting reads the baseline on a worker; wait in place for the
    # Session summary to flip before asserting the rest on screen.
    until("persistent event runs without notification permission",
          lambda: nodes(snapshot(), "Event running. Each finished video asks for its recipients; tap the camera button to stop."))
    assert_visible("Event running. Each finished video asks for its recipients; tap the camera button to stop.")
    assert_visible("Stop event", enabled=True)
    assert not nodes(snapshot(), "Start one video"), \
        "persistent event hides the one-video start"
    assert not nodes(snapshot(), "Cancel"), "starting an event shows no dialog"
    assert_visible("Allow notifications", enabled=True)
    scroll_to_page_top()
    tap("Stop event", button=True)
    assert_visible("Nothing is running. Start one video or an event here, or use the BeatDrop button in the camera.")
    assert_visible("Start event", enabled=True)
    assert not nodes(snapshot(), "Stop event"), \
        "stopping the event restores the start controls"
    tap("Start one video", button=True)
    until("one-video mode arms from the Event tab",
          lambda: nodes(snapshot(), "The next video you finish will ask for its recipients, then this mode turns itself off. Tap the camera button again to cancel."))
    assert_visible("The next video you finish will ask for its recipients, then this mode turns itself off. Tap the camera button again to cancel.")
    assert_visible("Stop event", enabled=True)
    assert not nodes(snapshot(), "Start one video"), \
        "one-video mode hides its own start"
    tap("Stop event", button=True)
    assert_visible("Start one video", enabled=True)
    assert not nodes(snapshot(), "Stop event"), \
        "stopping one-video mode restores the start controls"
    print("PASS: Event tab starts and stops persistent and one-video modes; "
          "missing notifications are surfaced, not a gate.", flush=True)
    tap_bottom_tab("Home")
    until("event start/stop preserves the Home library", lambda: check_library(0, package))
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
        # Each card shows the filename as its title and "date · mm:ss" as a
        # separate meta line, under both Needs recipients and Recent videos.
        root = snapshot()
        if not both_clips_visible():
            return False
        suffixes = []
        for duration in durations.values():
            seconds = (duration + 999) // 1000
            minutes, seconds = divmod(seconds, 60)
            suffixes.append(f" · {minutes:02d}:{seconds:02d}")
        metas = [node.get("text", "") for node in root.iter("node")
                 if any(node.get("text", "").endswith(suffix) for suffix in suffixes)]
        return len(metas) >= len(VIDEOS) and all(
            any(meta.endswith(suffix) for meta in metas) for suffix in suffixes)

    until("both real Home cards show their indexed clip lengths", library_durations_match_index)

    tap_mark(VIDEOS[0])
    until("one available marked clip", lambda: check_library(1, package))
    assert_share_enabled(True)
    # Tapping the card itself opens recipient capture, not marking.
    tap_card(VIDEOS[0])
    until("recipient capture offers QR, WhatsApp, Instagram and email",
          lambda: nodes(snapshot(), "Who gets this video?")
          and all(nodes(snapshot(), label) for label in (
              "QR code — they scan and register", "WhatsApp — phone number",
              "Instagram", "Email"))
          and nodes(snapshot(), "Ask how they want it:", starts=True))
    tap("Email", resource_id="android:id/text1")
    until("email capture asks for an email address and sends nothing",
          lambda: any(node.get("content-desc") == "email address"
                      for node in snapshot().iter("node"))
          and nodes(snapshot(), "Cancel", attribute=("enabled", "true")))
    tap("Cancel", button=True)
    until("cancelling recipient capture keeps the mark and queues nothing",
          lambda: check_library(1, package)
          and not nodes(snapshot(), "Who gets this video?"))
    print("PASS: card tap opens recipient capture with all four channels; "
          "Cancel keeps the mark.", flush=True)
    tap("Marked only")
    until("marked-only recent videos show the one marked clip",
          lambda: nodes(snapshot(), "Videos: 1 · Marked: 1")
          and nodes(snapshot(), VIDEOS[0])
          and nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "true"))
          and not nodes(snapshot(), "Show all local videos"))
    tap("Marked only")
    until("leaving marked-only restores both recent videos and keeps the mark",
          lambda: nodes(snapshot(), "Videos: 2 · Marked: 1")
          and both_clips_visible() and check_library(1, package))
    print("PASS: marked-only filter narrows Recent videos and restores both "
          "without clearing the mark.", flush=True)
    tab_names = ("Home", "Event", "Queue", "Settings")
    def navigation_geometry():
        bar = next((node for node in snapshot().iter("node")
                    if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)
        if bar is None:
            return None
        labels = [nodes(bar, name) for name in tab_names]
        if not all(labels):
            return None
        return (bar.get("bounds"), tuple(node[0].get("bounds") for node in labels))

    original_nav = until("the Home bottom bar is measured", navigation_geometry)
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
    stable_tab("Queue", lambda: nodes(snapshot(), "Import delivery status")
               and nodes(snapshot(), "Delivery") and nodes(snapshot(), "Backlog"))
    tap("Backlog", button=True)
    until("Backlog toggle renders in the original window with unchanged bottom-bar geometry",
          lambda: nodes(snapshot(), "Paste chat text")
          and main_window() == initial_window
          and navigation_geometry() == original_nav)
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
    tap("Delivery", button=True)
    until("Delivery toggle returns to the delivery queue in the original window",
          lambda: nodes(snapshot(), "Import delivery status")
          and nodes(snapshot(), "No deliveries waiting.")
          and main_window() == initial_window
          and navigation_geometry() == original_nav)
    # The Event page keeps its scroll position from the start/stop flow
    # and its Session controls sit below the How card, so bring the top
    # of the page back before the geometry check and assert the start
    # control on screen separately rather than in the same snapshot.
    tap_bottom_tab("Event")
    scroll_to_page_top()
    stable_tab("Event", lambda: active("MainActivity")
               and nodes(snapshot(), "How the camera button works"))
    assert_visible("Start event", enabled=True)
    stable_tab("Home", lambda: check_library(1, package)
               and nodes(snapshot(), "Ready when they are"))
    tap_bottom_tab("Settings")
    until("Settings reopens from Home", lambda: nodes(snapshot(), "App language"))
    tap_bottom_tab("Home")
    until("returning from Settings preserves the mark",
          lambda: check_library(1, package) and both_clips_visible())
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
    until("marked-only recent videos show just the selected clip",
          lambda: nodes(snapshot(), "Videos: 1 · Marked: 1")
          and nodes(snapshot(), VIDEOS[0])
          and nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "true")))
    tap("Marked only")
    until("leaving marked-only restores both clips without changing the selection",
          lambda: both_clips_visible() and check_library(1, package))
    assert not nodes(snapshot(), "Search video names"), \
        "Video-name search was removed in the redesign"
    # Mark and unmark each clip, including the accented filename, through
    # its card checkbox; there is no bulk-mark or search any more.
    tap_mark(VIDEOS[1])
    until("both clips can be marked", lambda: check_library(2, package))
    tap_mark(VIDEOS[0])
    until("the first clip can be unmarked without removing it",
          lambda: check_library(1, package) and both_clips_visible())
    tap_mark(VIDEOS[1])
    until("both clips unmarked and sharing disabled",
          lambda: check_library(0, package) and both_clips_visible())
    assert_share_enabled(False)
    tap("Marked only")
    until("empty marked-only view offers recovery without clearing anything",
          lambda: nodes(snapshot(), "No marked videos in this view")
          and nodes(snapshot(), "Show all local videos", attribute=("enabled", "true"))
          and nodes(snapshot(), LIBRARY_SHARE, attribute=("enabled", "false")))
    tap("Show all local videos", button=True)
    until("showing all videos restores both clips, still unmarked",
          lambda: both_clips_visible() and check_library(0, package)
          and not nodes(snapshot(), "No marked videos in this view"))
    print("PASS: the empty marked-only view recovered to all videos.", flush=True)
    tap_mark(VIDEOS[0])
    until("the first video can be marked again", lambda: check_library(1, package))
    tap_mark(VIDEOS[1])
    until("the same clips can be marked again in order",
          lambda: check_library(2, package))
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
    tap(VIDEOS[1], resource_id="android:id/text1")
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
    tap_mark(VIDEOS[0])
    tap_mark(VIDEOS[1])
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
            tap_mark(VIDEOS[0])
            until("one mark before receiver test", lambda: check_library(1, package))
            exercise_receiver(expected_digests[:1])
            tap_mark(VIDEOS[1])
            until("two marks before receiver test", lambda: check_library(2, package))
            # Re-mark the first video last, reversing the confirmation order.
            tap_mark(VIDEOS[0])
            until("one mark after unmarking the first clip", lambda: check_library(1, package))
            tap_mark(VIDEOS[0])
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
            tap_card(VIDEOS[0], hold=True)
            until("long-press review menu offers play, recipients, link and QR",
                  lambda: all(nodes(snapshot(), label) for label in (
                      "Play", "Assign recipients", "Who gets this video?",
                      "Google Photos link", "Video QR")))
            tap("Assign recipients", resource_id="android:id/text1")
            tap("Name or phone number, one per line")
            adb("shell", "input", "text", "Synthetic%sgroup")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            tap("OK", button=True, resource_id="android:id/button1")
            until("one local group assigned but both marks kept", lambda: check_library(2, package))
            tap("Share by recipient", button=True)
            tap("Synthetic group · 1 videos", resource_id="android:id/text1")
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
        tap_mark(filename)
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
    # The marked-only filter must not hide why Share is disabled or the
    # recovery action for the now-missing marked fixture.
    tap("Marked only")
    def marked_view_explains_unavailable_clip():
        tree = snapshot()
        return (nodes(tree, "Videos: 1 · Marked: 2 · Unavailable: 1. Restore access or clear unavailable marks to share.")
                and nodes(tree, VIDEOS[0])
                and not nodes(tree, "No marked videos in this view")
                and nodes(tree, action)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "false")))

    until("unavailable mark recovery remains visible in the marked-only view",
          marked_view_explains_unavailable_clip)
    tap("Marked only")
    until("leaving marked-only reveals the remaining marked clip",
          lambda: nodes(snapshot(), VIDEOS[0]) and nodes(snapshot(), action))
    # Revoking access must never convert unknown files into removable marks.
    permission = "android.permission.READ_MEDIA_VIDEO"
    adb("shell", "pm", "revoke", package, permission)
    try:
        adb("shell", "am", "force-stop", package)
        start_library(package)

        def permission_recovery_is_available():
            root = snapshot()
            return (nodes(root, "Choose video access", attribute=("enabled", "true"))
                    and nodes(root, "Ready when they are")
                    and nodes(root, "Recent videos")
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
