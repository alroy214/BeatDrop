"""Exercise BeatDrop's real marked-video Sharesheet with synthetic emulator media only."""
import base64
import hashlib
import json
from datetime import datetime, timezone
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


def picker_bounds(node):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    return tuple(map(int, match.groups())) if match else None


def picker_viewport(tree, dialog):
    if dialog:
        return None  # The modal has separate window coordinates and its own scroll.
    scrolls = [picker_bounds(n) for n in tree.iter("node")
               if n.get("class") == "android.widget.ScrollView" and picker_bounds(n)]
    bars = [picker_bounds(n) for n in tree.iter("node")
            if n.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation") and picker_bounds(n)]
    if not scrolls or not bars:
        return None
    left, top, right, bottom = max(scrolls, key=lambda b: (b[2]-b[0])*(b[3]-b[1]))
    return left, top, right, min(bottom, bars[0][1])


def find_scrolling_control(predicate, description, *, dialog=False, deepest=False):
    # Compose accessibility can expose children below the native scroll viewport.
    # Require the actual target to be fully inside Settings, above the mounted bar.
    for attempt in range(13):
        tree = until(f"screen hierarchy while finding {description!r}", snapshot)
        viewport = picker_viewport(tree, dialog)
        candidates = list(tree.iter("node"))
        if deepest:
            candidates.reverse()
            candidates.sort(key=lambda n: n.get("clickable") != "true")
        for node in candidates:
            if not predicate(node):
                continue
            bound = picker_bounds(node)
            if not bound:
                continue
            left, top, right, bottom = bound
            if dialog:
                # Any actual scroll ancestor must also contain the target.
                parents = {child: parent for parent in tree.iter() for child in parent}
                ancestor = parents.get(node)
                inside = True
                while ancestor is not None:
                    if ancestor.get("scrollable") == "true" and (area := picker_bounds(ancestor)):
                        x1, y1, x2, y2 = area
                        inside = inside and x1 <= left < right <= x2 and y1 <= top < bottom <= y2
                    ancestor = parents.get(ancestor)
                if not inside:
                    continue
            else:
                if not viewport:
                    continue
                x1, y1, x2, y2 = viewport
                if not (x1 <= left < right <= x2 and y1 <= top < bottom <= y2):
                    continue
            if right > left and bottom > top and node.get("enabled") == "true":
                return node, (left + right) // 2, (top + bottom) // 2
        if attempt < 12:
            if dialog:
                areas = []
                for node in tree.iter("node"):
                    if node.get("scrollable") != "true":
                        continue
                    bound = picker_bounds(node)
                    if bound:
                        left, upper, right, lower = bound
                        if right > left and lower > upper:
                            areas.append(((right-left)*(lower-upper), left, upper, right, lower))
                if not areas:
                    continue
                _, left, upper, right, lower = max(areas)
                x = (left + right) // 2
            else:
                if not viewport:
                    continue
                left, upper, right, lower = viewport
                # Scroll from the native Settings margin, not from the nested
                # horizontal palette strip or a Compose control.
                x = left + (right - left) // 20
            top = upper + (lower - upper) // 4
            bottom = lower - (lower - upper) // 4
            start, end = (bottom, top) if attempt < 6 else (top, bottom)
            adb("shell", "input", "swipe", str(x), str(start), str(x), str(end), "350")
    raise AssertionError(f"Settings control missing: {description!r}; visible controls: "
                         + repr(visible_picker_controls(tree)))


def visible_picker_controls(tree):
    # Include unlabeled semantic ancestors as well as labels. The earlier
    # diagnostic hid the real actionable parent of Compose text children.
    return [(n.get("class"), n.get("text"), n.get("content-desc"),
             n.get("clickable"), n.get("scrollable"), n.get("bounds"),
             n.get("resource-id"), n.get("enabled"))
            for n in tree.iter("node")][:180]


def tap_picker_control(label, *, dialog=False):
    _, x, y = find_scrolling_control(
        lambda node: label in (node.get("text"), node.get("content-desc")), label, dialog=dialog
    )
    adb("shell", "input", "tap", str(x), str(y))


def exercise_shared_appearance(package):
    palette = {"Accent": "3B82F6", "Background": "0F172A", "Text": "CBD5E1"}

    def open_color_editor(role):
        # OutlinedButton owns this exact role label. Prefer its real clickable
        # semantic ancestor, with no assumed Android class; if Compose exposes
        # only its text child, tap that fully visible child inside the button.
        def role_target(node):
            exact = lambda child: role in (child.get("text"), child.get("content-desc"))
            return exact(node) or (node.get("clickable") == "true"
                                   and any(exact(child) for child in node.iter("node")))

        _, x, y = find_scrolling_control(role_target, f"{role} color button", deepest=True)
        adb("shell", "input", "tap", str(x), str(y))

        def dialog_visible():
            tree = snapshot()
            return nodes(tree, role + " color") and nodes(tree, "Apply color")

        try:
            until(f"{role} color dialog opens", dialog_visible)
        except AssertionError as error:
            raise AssertionError(str(error) + "; visible controls: "
                                 + repr(visible_picker_controls(snapshot()))) from error

    def current_colors():
        actual = {}
        for role in palette:
            open_color_editor(role)
            node, _, _ = find_scrolling_control(
                lambda node: node.get("class") == "android.widget.EditText"
                and re.fullmatch(r"\s*#?\s*[0-9a-fA-F]{6}\s*", node.get("text") or ""),
                f"six-digit hex field in the open {role} color editor", dialog=True,
            )
            actual[role] = node.get("text").strip().lstrip("#").strip().upper()
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            until("color editor dismissed", lambda: not nodes(snapshot(), "Apply color"))
        return actual

    def assert_colors(description, expected):
        actual = current_colors()
        if actual != expected:
            raise AssertionError(f"{description}: expected {expected!r}, got {actual!r}")

    def reopen():
        adb("shell", "am", "force-stop", package)
        start_library(package)
        tap("Settings")
        until("Settings appearance is visible after a cold start", lambda: nodes(snapshot(), "Appearance"))

    # The candidate is a release APK: verify the values shown when reopening
    # each editor rather than attempting to read its private preferences.
    defaults = current_colors()
    if any(defaults[role] == color for role, color in palette.items()):
        raise AssertionError(f"The fixture must change all three default colors: {defaults!r}")
    tap_picker_control("Wallpaper colors")
    find_scrolling_control(
        lambda node: node.get("text") == "Apply a color to switch from wallpaper colors to your saved custom palette.",
        "wallpaper precedence before applying a manual color",
    )
    for role, hex_color in palette.items():
        open_color_editor(role)
        tap_picker_control("Color #" + hex_color, dialog=True)
        tap_picker_control("Apply color", dialog=True)
    assert_colors("all three manual colors applied independently", palette)
    assert not nodes(snapshot(), "Apply a color to switch from wallpaper colors to your saved custom palette.")
    reopen()
    assert_colors("manual colors survive a cold start", palette)
    tap_picker_control("Restore defaults: Theme")
    tap_picker_control("Restore defaults", dialog=True)
    assert_colors("reset restores all three initial values", defaults)
    reopen()
    assert_colors("color reset survives a cold start", defaults)
    reopen()
    print("PASS: BeatDrop’s shared Pointify picker applies, persists and resets all three manual colors.", flush=True)


def exercise_app_language(package):
    def choose(control, option):
        tap(control, button=True)
        tap(option)

    def parse_bounds(node):
        return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))

    def rtl_tab_order():
        tree = snapshot()
        def leftmost_in_bottom_tab(label):
            candidates = [parse_bounds(node) for node in nodes(tree, label)]
            return max(candidates, key=lambda bounds: bounds[1])[0] if candidates else None
        videos = leftmost_in_bottom_tab("סרטונים")
        settings = leftmost_in_bottom_tab("הגדרות")
        return videos is not None and settings is not None and settings < videos

    def hebrew_clip_date():
        for row in nodes(snapshot(), VIDEOS[0], starts=True):
            suffix = row.get("text", "")[len(VIDEOS[0]):]
            date = suffix.split(" · ", 1)[0]
            if re.search(r"[\u05d0-\u05ea]", date) and re.search(r"\b\d{4}\b", date):
                return True
        return False

    choose("App language", "עברית")
    until("Hebrew Settings displays the actual selected language",
          lambda: nodes(snapshot(), "שפת האפליקציה") and nodes(snapshot(), "עברית"))
    until("Hebrew reverses the bottom tab order", rtl_tab_order)
    tap("סרטונים")
    until("a real synthetic clip row shows a Hebrew date and a year", hebrew_clip_date)

    adb("shell", "am", "force-stop", package)
    start_library(package)
    tap("הגדרות")
    until("Hebrew and the chosen App language survive a cold start",
          lambda: nodes(snapshot(), "שפת האפליקציה") and nodes(snapshot(), "עברית"))

    choose("שפת האפליקציה", "Español")
    until("Settings displays the selected Spanish locale",
          lambda: nodes(snapshot(), "Idioma de la aplicación") and nodes(snapshot(), "Español"))
    choose("Idioma de la aplicación", "Seguir al sistema")
    until("Settings returns to the fixture’s system English",
          lambda: nodes(snapshot(), "App language") and nodes(snapshot(), "System language"))
    print("PASS: Hebrew RTL, localized video date, cold-start language, Spanish, and system reset.", flush=True)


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


def exercise_status_import(package):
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
            def roots_position():
                for node in snapshot().iter("node"):
                    if "documentsui" not in node.get("package", "") or not roots_control(node):
                        continue
                    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                    if bounds and node.get("enabled") == "true":
                        left, top, right, bottom = map(int, bounds.groups())
                        if right > left and bottom > top:
                            return (left + right) // 2, (top + bottom) // 2
                return None
            x, y = until("visible DocumentsUI locations control", roots_position)
            adb("shell", "input", "tap", str(x), str(y))
            tap("Downloads")
        tap(filename)

    main_window = re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"

    def queue_start_ready():
        tree = snapshot()
        return (bool(nodes(tree, "Local videos"))
                and bool(nodes(tree, "Queue", attribute=("enabled", "true")))
                and input_focus_matches(main_window))

    def empty_queue_ready():
        tree = snapshot()
        return (bool(nodes(tree, "No queued drafts yet."))
                and bool(nodes(tree, "Import delivery status"))
                and input_focus_matches(main_window))

    try:
        # The accessibility tree can exist before the opened window owns taps.
        until("input-focused BeatDrop library with the Queue control", queue_start_ready)
        tap("Queue")
        until("initial empty synthetic delivery queue", empty_queue_ready)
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
        tap("Videos")
        until("returned to local library", lambda: nodes(snapshot(), "Local videos"))
        tap("Queue")
        until("no delivery was created", lambda: nodes(snapshot(), "No queued drafts yet."))
        tap("Videos")
        until("returned to local library", lambda: nodes(snapshot(), "Local videos"))
        print("PASS: DocumentsUI cancellation, conflicting status rejection and valid unknown status; "
              "no queue entries created.", flush=True)
    finally:
        for filename in fixtures:
            adb("shell", "rm", "-f", "--", "/sdcard/Download/" + filename)


def exercise_backlog_deleted_mark():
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
        def tap_fixture_candidate():
            def is_fixture(node):
                text = node.get("text", "")
                return (filename in re.split(r"\s+·\s+", text) and node.get("class", "").endswith("Button")
                        and node.get("clickable") == "true"
                        and node.get("enabled") == "true")

            # Bound the search to the Backlog; match the exact synthetic filename rather
            # than the rendered timestamp, which can differ with device locale/time zone.
            node, x, y = find_scrolling_control(is_fixture, "exact Backlog fixture candidate")
            assert filename in node.get("text", "")
            adb("shell", "input", "tap", str(x), str(y))

        tap_fixture_candidate()
        tap("Add to batch review")
        tap_fixture_candidate()
        tap("Share video")
        until("single Backlog share explicitly reviewed", lambda: nodes(snapshot(), "Open share menu"))
        remove()
        until("removed fixture no longer exists in MediaStore",
              lambda: "No result found" in adb("shell", query))
        tap("Open share menu", button=True)
        until("deleted Backlog clip is not shared",
              lambda: nodes(snapshot(), "This video is no longer available. Check video access and find matches again.")
              and not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
        adb("shell", "input", "swipe", str(width // 2), str(height * 33 // 100),
            str(width // 2), str(height * 80 // 100), "400")
        tap("Review selected videos (1)", button=True)
        tap("Mark these videos", button=True, resource_id="android:id/button1")
        until("deleted video prevents a batch mark and preserves the review",
              lambda: nodes(snapshot(), "A selected video is unavailable. Nothing was marked.")
              and nodes(snapshot(), "Review selected videos (1)")
              and not nodes(snapshot(), "Videos marked in your library. Nothing was sent."))
    finally:
        remove()
    tap("Videos")
    until("return to local library after Backlog proof", lambda: nodes(snapshot(), "Local videos"))
    print("PASS: disappeared synthetic Backlog clip was not marked; review remains available.", flush=True)


def main():
    package = os.environ["PACKAGE"]
    if package not in {"com.alroy.beatdrop", "com.alroy.beatdrop.preview"}:
        raise AssertionError("Unexpected BeatDrop test package")
    if not re.fullmatch(r"emulator-\d+", adb("get-serialno").strip()):
        raise AssertionError("Never seed media on a physical phone")
    def initial_library_controls():
        tree = snapshot()
        return all(nodes(tree, label) for label in ("Local videos", LIBRARY_SHARE, "Backlog"))

    # UiAutomation sometimes has no root immediately after Android reports a
    # successful start. Retain all launch assertions, but wait for a real tree.
    until("initial Local videos, Share marked videos, and Backlog controls", initial_library_controls)
    exercise_status_import(package)
    expected_digests = seed_media()
    adb("shell", "pm", "grant", package, "android.permission.READ_MEDIA_VIDEO")
    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("unmarked library and disabled sharing", lambda: check_library(0, package))
    def both_clips_visible():
        root = snapshot()
        return all(nodes(root, name, starts=True) for name in VIDEOS)

    until("both synthetic clips in the visible library", both_clips_visible)
    def indexed_duration(name):
        query = ('content query --uri content://media/external/video/media '
                 '--projection duration --where "_display_name=\'' + name + '\'"')
        hit = re.search(r"duration=(\d+)", adb("shell", query))
        return int(hit.group(1)) if hit and int(hit.group(1)) > 0 else None
    durations = {name: until(f"indexed duration for {name}", lambda: indexed_duration(name)) for name in VIDEOS}
    def formatted_durations_visible():
        root = snapshot()
        for name, duration in durations.items():
            minutes, seconds = divmod((duration + 999) // 1000, 60)
            if not any(x.get("text", "").endswith(f" · {minutes:02d}:{seconds:02d}")
                       for x in nodes(root, name, starts=True)):
                return False
        return True
    until("both clips show MediaStore playback length", formatted_durations_visible)
    # Exercise the real picker first, reset the palette, then return to the
    # unmarked library before the independent mounted-window scenarios.
    tap("Settings")
    until("initial Settings appearance", lambda: nodes(snapshot(), "Appearance"))
    exercise_shared_appearance(package)
    tap("Videos")
    until("unmarked library after appearance reset", lambda: check_library(0, package))
    exercise_backlog_deleted_mark()
    # The prior scenario intentionally leaves a retained Backlog review. Start a
    # fresh app session before the independent empty-import/mounted-tab scenario.
    adb("shell", "am", "force-stop", package)
    start_library(package)
    until("Backlog leaves the local library unmarked", lambda: check_library(0, package))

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
    main_component = re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"

    def mounted_window_token():
        return next((m.group(1) for line in input_focus_lines() if re.search(main_component, line)
                     if (m := re.search(r"Window\{([^ ]+)", line))), None)

    def mounted_nav_bounds(tree):
        return next((node.get("bounds") for node in tree.iter("node")
                     if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)

    window_token = mounted_window_token()
    nav_bounds = mounted_nav_bounds(snapshot())
    assert window_token and nav_bounds, "Expected a focused MainActivity and its mounted bar"

    def mounted_screen(marker):
        tree = snapshot()
        return (bool(nodes(tree, marker)) and mounted_window_token() == window_token
                and mounted_nav_bounds(tree) == nav_bounds)

    tap("Marked only")
    until("empty marked view offers matching videos",
          lambda: nodes(snapshot(), "Show matching videos", attribute=("enabled", "true")))
    tap("Show matching videos", button=True)
    until("matching videos action retains the filter and hidden mark", search_preserves_hidden_mark)
    tap("Settings")
    until("Settings opens inside the original library window",
          lambda: mounted_screen("Recording readiness"))
    def settings_cards_visible():
        tree = snapshot()
        return all(nodes(tree, label) for label in (
            "Appearance", "Recording readiness", "Video access", "Notifications"))

    until("the first-party Appearance and Recording readiness cards are visible", settings_cards_visible)
    tap("Queue")
    until("Queue opens directly in the same window", lambda: mounted_screen("Sharing queue"))
    tap("Backlog")
    until("Backlog opens with the same window and bar", lambda: mounted_screen("No chat imported"))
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
    until("day-first result uses 12 November", lambda: nodes(snapshot(), "2026-11-12T12:00 | ", starts=True))
    tap("Dates are day/month/year")
    def stale_backlog_cleared():
        tree = snapshot()
        return nodes(tree, "Matching options changed. Search again to review current matches.") and not nodes(
            tree, "2026-11-12T12:00 | ", starts=True)
    until("date-order edit invalidates stale Backlog matches", stale_backlog_cleared)
    tap("Find matching videos", button=True)
    until("new explicit search uses 11 December", lambda: nodes(snapshot(), "2026-12-11T12:00 | ", starts=True))
    print("PASS: Backlog paste is explicit, and edited date order requires new matches.", flush=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    until("Backlog returns to the same library without changing the hidden mark",
          lambda: search_preserves_hidden_mark() and mounted_screen("Local videos"))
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
    tap(VIDEOS[0], starts=True, hold=True)
    tap("Preview video")
    until("per-row preview stays inside BeatDrop and does not autoplay",
          lambda: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
          and nodes(snapshot(), "Preview ready") and nodes(snapshot(), "Play preview"))
    tap("Play preview", button=True)
    until("per-row preview can play the exact local clip",
          lambda: nodes(snapshot(), "Preview finished") and nodes(snapshot(), "Replay preview"))
    tap("Cancel", button=True)
    until("per-row preview leaves current marks untouched", lambda: check_library(1, package))
    tap(LIBRARY_SHARE, button=True)
    def indexed_duration(name):
        query = ('content query --uri content://media/external/video/media '
                 '--projection duration --where "_display_name=\'' + name + '\'"')
        match = re.search(r"duration=(\d+)", adb("shell", query))
        return int(match.group(1)) if match and int(match.group(1)) > 0 else None

    durations = {name: until(f"indexed duration for {name}", lambda: indexed_duration(name)) for name in VIDEOS}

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
    def preview_view_is_centered():
        root = snapshot()
        surface = next((node for node in root.iter("node")
                        if node.get("resource-id", "").endswith(":id/video_preview_surface")), None)
        controls = nodes(root, "Play preview")
        if surface is None or not controls:
            return False
        a, b = [tuple(map(int, re.findall(r"\d+", item.get("bounds", "")))) for item in (surface, controls[0])]
        return len(a) == len(b) == 4 and a[2] > a[0] and abs((a[0] + a[2]) - (b[0] + b[2])) <= 4
    until("preview surface and playback control share a center", preview_view_is_centered)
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
            until("both marks survive restart", lambda: check_library(2, package))
            tap(LIBRARY_SHARE, button=True)
            until("ordered marks reappear in exact order after restart",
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
    tap("Search video names")
    adb("shell", "input", "text", "UNSELECTED%sBeatDrop")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Marked only")
    def filtered_unavailable_recovery():
        tree = snapshot()
        return (nodes(tree, "Videos: 0 · Marked: 2 · Unavailable: 1. Restore access or clear unavailable marks to share.")
                and nodes(tree, action)
                and nodes(tree, LIBRARY_SHARE, attribute=("enabled", "false")))
    until("unavailable context survives the empty marked filter", filtered_unavailable_recovery)
    tap("Marked only")
    tap("Clear search", button=True)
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

    # Owned UI only: a local event starts foreground monitoring without launching Camera.
    adb("shell", "pm", "grant", package, "android.permission.POST_NOTIFICATIONS")
    component = package + "/com.alroy.beatdrop.EventMonitorService"

    # Earlier cases intentionally relaunched the app. Capture the new baseline
    # once, before testing continuous Event and tab transitions.
    def final_mount_baseline():
        tree = snapshot()
        token = mounted_window_token()
        bounds = mounted_nav_bounds(tree)
        return (token, bounds) if token and bounds and nodes(tree, "Local videos") else None

    window_token, nav_bounds = until("final relaunched MainActivity and mounted bar", final_mount_baseline)

    def monitor_foreground():
        return bool(re.search(r"\bisForeground=true\b", adb("shell", "dumpsys", "activity", "services", component)))

    def show_start_confirmation():
        tap("Event")
        until("explicit start confirmation is shown", lambda: nodes(
            snapshot(), "Start event", attribute=("resource-id", "android:id/button1")))
        assert not monitor_foreground(), "Event monitor started before confirmation"

    def confirm_event_start():
        show_start_confirmation()
        tap("Start event", button=True, resource_id="android:id/button1")

    show_start_confirmation()
    tap("Cancel", button=True, resource_id="android:id/button2")
    until("cancel keeps Videos mounted, inactive, and the foreground monitor stopped",
          lambda: mounted_screen("Start event") and not monitor_foreground()
          and not nodes(snapshot(), "Start event", attribute=("resource-id", "android:id/button1")))
    confirm_event_start()
    until("the owned monitor is foreground while the BeatDrop Activity remains visible",
          lambda: monitor_foreground()
          and is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
          and mounted_screen("Event active"))
    tap("Event active", button=True)
    tap("End event")
    until("ending the local event stops the foreground monitor", lambda: not monitor_foreground()
          and mounted_screen("Start event"))
    print("PASS: the Event bar action remained in BeatDrop, started monitoring, and ended it.", flush=True)

    for title, marker in (("Queue", "Sharing queue"), ("Backlog", "No chat imported"),
                          ("Settings", "Recording readiness")):
        tap(title)
        until(f"{title} is mounted in the original window", lambda: mounted_screen(marker))
        confirm_event_start()
        until(f"{title} remains visible while Event service starts",
              lambda: mounted_screen(marker) and monitor_foreground())
        tap("Event")
        tap("End event")
        until(f"{title} remains visible after stopping Event",
              lambda: mounted_screen(marker) and not monitor_foreground())
    print("PASS: Event started and stopped on Queue, Backlog, and Settings without navigation.",
          flush=True)

    # Tap the actual private notification on the synthetic emulator. The one
    # surviving fixture existed before Event; its row must not appear in review.
    confirm_event_start()
    until("Settings starts a monitored synthetic event", monitor_foreground)
    adb("shell", "cmd", "statusbar", "expand-notifications")
    tap("Event active")
    until("monitor notification opens the existing event-filtered library",
          lambda: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b")
          and bool(nodes(snapshot(), "Local videos"))
          and bool(nodes(snapshot(), "Event active"))
          and not nodes(snapshot(), VIDEOS[0], starts=True))
    tap("Event active", button=True)
    tap("End event")
    until("monitor notification did not make a second event",
          lambda: not monitor_foreground() and bool(nodes(snapshot(), "Start event")))

    tap("Settings")
    until("Settings appearance opens after notification review", lambda: nodes(snapshot(), "Appearance"))
    exercise_app_language(package)

    print("PASS: real MediaStore clips, one mark, confirmation, cancel, Android Sharesheet, "
          "Back, and mark persistence before receiver verification.")


if __name__ == "__main__":
    main()
