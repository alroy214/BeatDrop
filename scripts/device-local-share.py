"""Exercise BeatDrop's real marked-video Sharesheet with synthetic emulator media only."""
import base64
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from zoneinfo import ZoneInfo


ROOT = Path(__file__).resolve().parent.parent
REMOTE_XML = "/data/local/tmp/beatdrop-local-share-smoke.xml"
LIBRARY_SHARE = "Share"
CONFIRMATION = "Share 1 video?"
VIDEOS = ("BeatDrop-synthetic-selected.mp4", "BeatDrop-synthétic-unselected.mp4")

# Scroll/search bookkeeping that lets the smoke avoid re-traversing a
# tall page from the top for every lookup (the exhaustive both-direction
# sweep per call is what pushed device-smoke past its 40m job timeout).
# Hints only ever *order* a search or a scan: every search still sweeps
# both directions to a verified end before failing, and every library
# scan still collects a full verified end-to-end sweep, so a stale hint
# costs time, never coverage. The one place a hint is trusted outright
# (skipping a scroll-to-top swipe, or a scan's end-verification swipe)
# additionally requires that no mutating adb command has run since the
# end was verified, tracked by the mutation counter below.
STATE = {
    "screen_size": None,
    "last_tree": None,       # most recent hierarchy dump
    "tree_valid": False,     # no mutating adb command since that dump
    "tree_at": 0.0,
    "mutations": 0,          # mutating adb commands issued so far
    "hints": {},             # page key -> {region, direction, mutations}
    "last_hint": None,       # most recent hint, for keyless pages
    "dump_via_tty": None,    # None unknown, True/False once probed
}


def _read_only_adb(args):
    if args[:2] in (("shell", "uiautomator"), ("exec-out", "uiautomator"),
                    ("exec-out", "cat"),
                    ("shell", "wm"), ("shell", "dumpsys"),
                    ("shell", "getprop"), ("shell", "pidof")):
        return True
    return (args[:1] == ("get-serialno",)
            or args[:3] == ("shell", "content", "query")
            or args[:4] == ("shell", "cmd", "package", "query-activities"))


def adb(*args):
    if not _read_only_adb(args):
        STATE["tree_valid"] = False
        STATE["mutations"] += 1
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
        # The attempt itself (a hierarchy dump or a dumpsys) already
        # takes a good fraction of a second on the emulator; a long
        # extra sleep only adds latency to every wait in the smoke.
        time.sleep(0.3)
    raise AssertionError(f"Timed out waiting for {description} (last transport result: {last})")


def snapshot():
    """A fresh hierarchy dump; also remembered for reuse as a search's
    starting tree (see _reusable_tree). Always dumps: callers polling
    for an asynchronous change must never be handed a cached tree."""
    tree = _dump_tree()
    STATE["last_tree"] = tree
    STATE["tree_valid"] = True
    STATE["tree_at"] = time.monotonic()
    return tree


def _dump_tree():
    if STATE["dump_via_tty"] is not False:
        # One adb exec instead of dump-to-file plus cat: the XML is
        # followed by a "UI hierchary dumped to: /dev/tty" trailer.
        output = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        start = output.find("<?xml")
        end = output.rfind("</hierarchy>")
        if 0 <= start < end:
            try:
                tree = ET.fromstring(output[start:end + len("</hierarchy>")])
            except ET.ParseError:
                tree = None
            if tree is not None:
                STATE["dump_via_tty"] = True
                return tree
        if STATE["dump_via_tty"] is True:
            # The tty route worked before, so this is the usual
            # transient "no idle state" dump failure; let until()
            # retry it rather than paying for the file route too.
            raise ET.ParseError("UI hierarchy not available yet")
        STATE["dump_via_tty"] = False
    output = adb("shell", "uiautomator", "dump", REMOTE_XML)
    if REMOTE_XML not in output or re.search(r"\berror\b", output, flags=re.IGNORECASE):
        raise ET.ParseError("UI hierarchy not available yet")
    return ET.fromstring(adb("exec-out", "cat", REMOTE_XML))


def _reusable_tree():
    """The last dumped tree, if nothing mutating has run since it.

    Only used as a search's starting point: a positive found in it is
    always confirmed on a fresh dump before it is trusted, and a
    negative just falls through to the usual wait/sweep on fresh
    dumps, so reuse can save a dump but never change an outcome.
    """
    if (STATE["tree_valid"] and STATE["last_tree"] is not None
            and time.monotonic() - STATE["tree_at"] < 10):
        return STATE["last_tree"]
    return None


def nodes(root, label, *, starts=False, attribute=None):
    found = []
    for node in root.iter("node"):
        name = node.get("text", "")
        if (name.startswith(label) if starts else name.casefold() == label.casefold()):
            if attribute is None or node.get(attribute[0]) == attribute[1]:
                found.append(node)
    return found


def labels_present(*labels):
    """Every label in one fresh hierarchy (one dump, not one per label,
    and the labels must genuinely coexist in that snapshot)."""
    tree = snapshot()
    return all(nodes(tree, label) for label in labels)


def screen_size():
    # The emulator display never changes size during the smoke (locale
    # and RTL switches included), so ask wm once, not per search.
    if STATE["screen_size"] is None:
        sizes = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
        STATE["screen_size"] = tuple(map(int, sizes[-1]))
    return STATE["screen_size"]


def node_bounds(node):
    bounds = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", node.get("bounds", ""))
    return tuple(map(int, bounds.groups())) if bounds else None


def bottom_nav_top(tree, height):
    bars = [node for node in tree.iter("node")
            if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")]
    if bars:
        bounds = node_bounds(bars[0])
        if bounds and 0 < bounds[1] < height:
            return bounds[1]
    return height


def swipe_page(width, nav_top, delta, x=None):
    """Scroll the page by `delta` px (positive reveals content below).

    The swipe stays inside the area above the bottom navigation bar and
    is clamped to three quarters of that area: the old fixed
    three-quarter-to-third swipe could start under the bar and
    overshoot a target just below the fold clean off the top of the
    screen. Sweep callers step by half the area, so consecutive
    viewports overlap by half a screen and no card or control can be
    skipped between snapshots; the larger clamp is only for
    scroll-to-an-end and direct-to-hint swipes, where overshooting
    into the end (or past a hinted copy, which the sweep then covers)
    is harmless. Duration scales with distance so it stays a drag,
    not a fling, and it settles briefly before returning: a fast swipe
    keeps scrolling after the hierarchy dump, so the next snapshot
    (and any tap point taken from it) describes a page that has
    already moved. Tap targets are additionally re-verified at
    identical bounds on a fresh dump (see search_page), so a page
    still moving after the settle cannot produce a stale tap point.
    """
    distance = max(48, min(abs(delta), max(48, nav_top * 3 // 4)))
    centre = nav_top // 2
    start = centre + distance // 2 if delta > 0 else centre - distance // 2
    end = centre - distance // 2 if delta > 0 else centre + distance // 2
    duration = int(max(240, min(520, distance * 0.36)))
    adb("shell", "input", "swipe", str(width // 2 if x is None else x), str(start),
        str(width // 2 if x is None else x), str(end), str(duration))
    time.sleep(0.18)


def dialog_open(tree):
    # Material/AppCompat dialog layouts carry their ids in the app
    # namespace, not android:id, so match every dialog id by suffix
    # (android:id/list and android:id/button1 end with the same
    # suffixes). No BeatDrop page layout defines any of these ids, so
    # a suffix match can only be the dialog itself. This is only a
    # "some dialog is up" guard for scrolling/tap decisions; whether
    # the *expected* dialog is up is recognised by its text (see
    # card_dialog_open), never by these ids alone.
    return any(node.get("resource-id", "").endswith(
        (":id/alertTitle", ":id/parentPanel",
         ":id/select_dialog_listview", ":id/list",
         ":id/button1", ":id/button2", ":id/button3"))
        for node in tree.iter("node"))


def tree_signature(tree):
    return frozenset(
        (node.get("text", ""), node.get("content-desc", ""), node.get("bounds", ""))
        for node in tree.iter("node"))


def dump_visible(description, tree):
    """Visible labels to stderr, so a missing-target failure is diagnosable
    from the CI log alone (which page/dialog was actually on screen)."""
    texts = []
    for node in tree.iter("node"):
        for value in (node.get("text", ""), node.get("content-desc", "")):
            if value and value not in texts:
                texts.append(value[:120])
    print(f"device smoke: {description} not found; "
          f"visible texts: {texts[:80]!r}", file=sys.stderr, flush=True)
    clickables = []
    for node in tree.iter("node"):
        if node.get("clickable") == "true":
            label = node.get("text") or node.get("content-desc", "")
            if label:
                clickables.append((label[:80], node_bounds(node)))
    print(f"device smoke: clickable bounds: {clickables[:40]!r}",
          file=sys.stderr, flush=True)


def page_key(tree):
    """Which bottom-tab page a hierarchy belongs to, or None.

    The selected navigation item's label identifies the page within a
    locale; a locale switch simply misses the hint table and falls
    back to an unordered exhaustive search, which is always safe.
    """
    for bar in tree.iter("node"):
        if not bar.get("resource-id", "").endswith(
                ":id/beatdrop_bottom_navigation"):
            continue
        for item in bar.iter("node"):
            if item is bar or item.get("selected") != "true":
                continue
            label = item.get("content-desc") or item.get("text")
            if not label:
                label = next((node.get("text") for node in item.iter("node")
                              if node.get("text")), None)
            if label:
                return label
    return None


def page_hint(tree):
    """Last known scroll region/direction for this tree's page.

    region is "top", "bottom" or "middle"; direction is +1 (targets
    were last found by scrolling down / the page was left heading
    down) or -1. Pages without an identifiable tab reuse the most
    recent hint overall: ordering only, never coverage.
    """
    key = page_key(tree)
    if key is not None:
        # An identified page with no hint yet gets the default
        # direction, not another page's scroll history.
        return STATE["hints"].get(key)
    return STATE["last_hint"]


def record_hint(tree, region, direction):
    if dialog_open(tree):
        # The page behind a dialog did not scroll; its region is
        # whatever it was before the dialog opened.
        return
    hint = {"region": region, "direction": direction,
            "mutations": STATE["mutations"]}
    key = page_key(tree)
    if key is not None:
        STATE["hints"][key] = hint
    STATE["last_hint"] = hint


def verified_at(tree, region):
    """True only if `region` was verified for this exact page and no
    mutating adb command has run since, so nothing the smoke did can
    have scrolled the page or changed its height in between."""
    key = page_key(tree)
    hint = STATE["hints"].get(key) if key is not None else None
    return bool(hint and hint["region"] == region
                and hint["mutations"] == STATE["mutations"]
                and not dialog_open(tree))


def _found_region(tree, at_region):
    """Region to record for a search hit: a verified end stays that
    end (the search did not scroll away from it), so the next scan
    still knows it is starting from an end."""
    if at_region:
        return at_region
    for region in ("top", "bottom"):
        if verified_at(tree, region):
            return region
    return "middle"


def search_page(description, extract, failure, done=None, verify=True):
    """Find a target on a page taller than the viewport, exhaustively.

    `extract(tree, width, nav_top)` returns (result, hints): result is
    (value, identity_bounds) for a usable on-screen copy, hints are the
    bounds of matching copies that exist but are not usable yet (below
    the fold, half-clipped under the bottom bar, covered).

    Earlier rounds searched in one direction from wherever the previous
    step left the page scrolled, flipping only when a swipe happened to
    leave the hierarchy byte-identical -- so a target above the current
    scroll position (the usual case: library scans and Share lookups
    leave Home at its bottom, card titles sit above) was found only if
    the flip heuristic fired, and a still-flinging page defeated it.
    The next round fixed that by always scrolling to the very top and
    then sweeping to the very bottom, twice, for every lookup -- which
    is what made the smoke too slow for its job timeout: page-order
    assertions restarted from the top for each label, and a target one
    step below the fold cost a full top-then-down traversal.

    This search keeps the exhaustiveness and drops the restart. It
    checks the current position first (reusing the previous dump when
    nothing mutating has run since), then sweeps in the direction this
    page's targets were last found in (or away from the end the page
    was last left at), and only if that reaches a verified end without
    finding the target does it sweep the other way, likewise to a
    verified end. A wrong hint therefore costs at most the leg to the
    nearer end; coverage is identical either way. The whole search
    repeats once (a target that renders asynchronously mid-sweep,
    behind the sweep position, is caught by the second pass, which
    starts at the end the first pass finished at and so covers the
    page in one leg). Top and bottom are where a settled swipe no
    longer moves the page. Steps are half the viewport, so consecutive
    snapshots overlap by half a screen and a target cannot jump from
    below the fold to above the top edge between two snapshots. A
    hinted copy is scrolled straight to instead, unless that stops
    moving the page, in which case the sweep takes over. Inside a
    dialog it only waits: swiping would scroll/dismiss the page
    behind it.

    With `verify` (every tap target), a found target is only trusted
    once a fresh hierarchy after a settle pause shows it at identical
    bounds, so tap points never come from a moving page. Without it
    (existence/enabled assertions, where bounds do not matter) a
    target on a fresh hierarchy is trusted at once, saving a dump per
    assertion; a target found only in the reused starting tree is
    still confirmed on a fresh hierarchy either way.

    `done(tree)`, when given, means the caller's goal is already
    achieved on that hierarchy (tap_card's retry: the dialog the first
    tap opened arrived late); search_page then returns None at once
    instead of searching for a target behind that dialog and failing.
    """
    width, height = screen_size()
    deadline = time.monotonic() + 150
    tree = _reusable_tree()
    tree_is_reused = tree is not None
    last_tree = None
    for pass_no in range(2):
        wait_polls = 0
        dialog_polls = 0
        swipes = {1: 0, -1: 0}
        ends = set()          # directions verified exhausted this pass
        direction = None      # chosen from the page hint on first tree
        last_direction = None
        at_region = None      # verified end the current tree sits at
        direct_disabled = False
        direct_stalls = 0
        pre_swipe_signature = None
        swipe_kind = None
        swipe_direction = None
        while time.monotonic() < deadline:
            if tree is None:
                tree = until(f"hierarchy while finding {description!r}", snapshot)
                tree_is_reused = False
            last_tree = tree
            if collapse_shade_if_open(tree):
                # A downward sweep at the page top can pull the
                # notification shade over the app; without this the
                # search sweeps the shade for its whole deadline and
                # fails on a page that is fine underneath (run
                # 52027418740, both attempts).
                tree = None
                tree_is_reused = False
                if swipe_direction == -1:
                    # The shade only pulls on a downward finger swipe
                    # when the page cannot scroll further up, so the
                    # top is a verified end; sweeping that way again
                    # would just reopen the shade until the swipe cap.
                    # A shade found after any other swipe was already
                    # open over the page and verifies no end at all.
                    ends.add(swipe_direction)
                    at_region = "top"
                    direction = -swipe_direction
                pre_swipe_signature = swipe_kind = swipe_direction = None
                if len(ends) == 2:
                    break
                continue
            if done is not None and done(tree):
                if not tree_is_reused:
                    return None
                # Confirm on a fresh dump: the reused tree predates
                # this call, however slightly.
                tree = until(f"hierarchy while finding {description!r}", snapshot)
                tree_is_reused = False
                last_tree = tree
                if done(tree):
                    return None
            nav_top = bottom_nav_top(tree, height)
            result, hints = extract(tree, width, nav_top)
            if result is not None:
                value, identity = result
                if verify or tree_is_reused:
                    if verify:
                        time.sleep(0.15)
                    fresh = until(
                        f"fresh hierarchy while finding {description!r}",
                        snapshot)
                    last_tree = fresh
                    settled, _ = extract(fresh, width,
                                         bottom_nav_top(fresh, height))
                    if settled is not None and (
                            not verify or settled[1] == identity):
                        hint = page_hint(fresh)
                        record_hint(
                            fresh, _found_region(fresh, at_region),
                            last_direction or (hint["direction"] if hint else 1))
                        return settled[0]
                    tree = fresh
                    tree_is_reused = False
                    pre_swipe_signature = swipe_kind = None
                    continue
                hint = page_hint(tree)
                record_hint(tree, _found_region(tree, at_region),
                            last_direction or (hint["direction"] if hint else 1))
                return value
            signature = tree_signature(tree)
            moved = pre_swipe_signature is None or signature != pre_swipe_signature
            kind, kind_direction = swipe_kind, swipe_direction
            pre_swipe_signature = swipe_kind = swipe_direction = None
            tree = None
            tree_is_reused = False
            if dialog_open(last_tree):
                dialog_polls += 1
                if dialog_polls > 40:
                    dump_visible(description, last_tree)
                    raise AssertionError(failure)
                time.sleep(0.3)
                continue
            if direction is None:
                hint = page_hint(last_tree)
                if hint:
                    direction = hint["direction"]
                else:
                    direction = 1
            if kind == "sweep" and not moved:
                # A settled swipe that does not move the page is a
                # verified end; sweep the other way, or finish the
                # pass if both ends are verified.
                ends.add(kind_direction)
                at_region = "bottom" if kind_direction > 0 else "top"
                record_hint(last_tree, at_region, -kind_direction)
                if len(ends) == 2:
                    break
                direction = -kind_direction
            elif moved:
                at_region = None
            # Alternate the swipe column so a nested scroller or dead
            # strip at screen centre cannot stall the whole search.
            x = width // 2 if sum(swipes.values()) % 2 == 0 else width // 3
            if hints and not direct_disabled:
                bounds = min(hints, key=lambda box: max(
                    0, box[1] - nav_top, -box[3]))
                delta = (bounds[1] + bounds[3]) // 2 - nav_top // 2
                if kind == "direct" and not moved:
                    direct_stalls += 1
                elif moved:
                    direct_stalls = 0
                if abs(delta) < 24 or direct_stalls >= 2:
                    # Centred but still unusable (covered), or the page
                    # will not scroll it into reach: let the sweep cover
                    # the whole page instead of swiping in place.
                    direct_disabled = True
                else:
                    swipe_page(width, nav_top, delta, x=x)
                    last_direction = direction = 1 if delta > 0 else -1
                    pre_swipe_signature, swipe_kind = signature, "direct"
                    continue
            if last_direction is None and not ends:
                # One brief wait before first scrolling: the target may
                # simply not have rendered yet (tab switch, async
                # refresh), and this poll doubles as the fresh check
                # after a reused starting tree. Longer waits are
                # wasteful when the target is merely off-fold -- the
                # sweep finds it, and the second pass (which waits
                # longer) catches anything that renders behind the
                # sweep. A hinted copy skips the wait entirely above.
                if wait_polls < (1 if pass_no == 0 else 2):
                    wait_polls += 1
                    time.sleep(0.3)
                    continue
            if swipes[direction] >= 24:
                # Far taller than any BeatDrop page at half-viewport
                # steps; treat as that end and sweep the other way.
                ends.add(direction)
                if len(ends) == 2:
                    break
                direction = -direction
                continue
            # Third-viewport steps, not half: the marked bar shrinks
            # the effective viewport below nav_top, and a half step
            # plus fling overshoot can jump a card title from behind
            # that bar to above the top edge between two snapshots
            # (runs 52027418740, 52031758013, 52034187257).
            swipe_page(width, nav_top, direction * (nav_top // 3), x=x)
            swipes[direction] += 1
            last_direction = direction
            pre_swipe_signature, swipe_kind = signature, "sweep"
            swipe_direction = direction
    if last_tree is not None:
        dump_visible(description, last_tree)
    raise AssertionError(failure)


def find_visible(predicate, description, *, verify=True):
    """Find a matching node fully on screen, scrolling to it.

    A centre barely above the bottom navigation bar is not enough: a
    half-clipped control can take the tap on a neighbouring element
    once the page settles, so the whole node must sit inside the
    viewport above the bar (a node taller than the viewport itself
    only needs its centre there). A dialog window can extend over the
    bar's area, and swiping to reveal its buttons would swipe the page
    behind it and dismiss it; inside a dialog a centre on screen is
    enough and waiting replaces scrolling. The scrolling itself is
    search_page's hint-ordered but exhaustive both-direction sweep, so
    callers never depend on where a previous step left the page
    scrolled. `verify` is for tap targets, whose bounds must be
    re-confirmed on a fresh hierarchy; pure assertions pass False.
    """
    _, height = screen_size()

    def extract(tree, width, nav_top):
        in_dialog = dialog_open(tree)
        hints = []
        for node in tree.iter("node"):
            if not predicate(node):
                continue
            bounds = node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            x, y = (left + right) // 2, (top + bottom) // 2
            if right <= left or bottom <= top or not 0 <= x < width:
                continue
            if (0 <= top and bottom <= nav_top) or (
                    bottom - top > nav_top and 0 < y < nav_top) or (
                    in_dialog and 0 < y < height):
                return ((node, x, y), bounds), hints
            hints.append(bounds)
        return None, hints

    return search_page(description, extract,
                       f"Visible control missing: {description!r}",
                       verify=verify)


def tap(label, *, starts=False, button=False, resource_id=None, hold=False):
    def matches(node):
        name = node.get("text", "")
        if not (name.startswith(label) if starts else name.casefold() == label.casefold()):
            return False
        if node.get("enabled") != "true":
            return False
        if button and not node.get("class", "").endswith("Button"):
            return False
        # Dialog button ids are matched by suffix, not exact
        # namespace: Material/AppCompat layouts carry some dialog
        # ids in the app namespace (the round 8/10 trap), and no
        # page control carries a button1/button2 id, so the suffix
        # still selects only the dialog's button over a same-labelled
        # page button behind it.
        return not resource_id or node.get("resource-id", "").endswith(
            ":id/" + resource_id.rsplit("/", 1)[-1])

    _, x, y = find_visible(matches, f"clickable {label!r}")
    if hold:
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "800")
    else:
        adb("shell", "input", "tap", str(x), str(y))


def tap_content_description(label):
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == label
        and node.get("enabled") == "true",
        f"field {label!r}")
    print(f"device smoke: tapping {label!r} at {x},{y}",
          file=sys.stderr, flush=True)
    adb("shell", "input", "tap", str(x), str(y))


def capture_screen(filename, label):
    """Rendered screenshot for before/after UI review (#215).

    Synthetic emulator media only, like the rest of this proof. The
    caller has already scrolled the subject fully on screen. Saved
    under home-screenshots/ for the CI artifact upload; a capture
    failure fails the proof rather than silently losing the review
    evidence.
    """
    png = subprocess.run(
        ["adb", "exec-out", "screencap", "-p"],
        check=True, capture_output=True, timeout=25).stdout
    assert png.startswith(b"\x89PNG\r\n\x1a\n") and len(png) > 10000, \
        f"{label} screenshot is not a real PNG ({len(png)} bytes)"
    out = ROOT / "home-screenshots"
    out.mkdir(exist_ok=True)
    (out / filename).write_bytes(png)
    print(f"PASS: captured rendered {label} "
          f"({len(png)} bytes, synthetic media only).", flush=True)


def capture_home_cards():
    capture_screen("home-video-cards.png", "Home video cards")


def capture_setup():
    """Setup audit: fully visible, every line a detected fact once.

    No mode chip or Normal bullet repeating the selector, no dead
    scope/restart flags, no link-source line checked before a link
    exists, no notification status duplicating the switch. Every
    line explains itself in a copyable dialog.
    """
    assert_visible("Setup")
    assert_visible("Regular")
    assert_visible("Xposed")
    assert_visible("Full video access", starts=True)
    assert_visible("Not ready yet")
    assert_visible("Allow notifications")
    tree = snapshot()
    assert not [node for node in tree.iter("node")
                if node.get("resource-id", "").endswith(
                    ":id/setup_expand_toggle")], \
        "Setup must not collapse behind a toggle (#218)"
    for gone in ("Normal \u2014 no root needed", "Scope Camera + Photos",
                 "Restart camera", "BeatDrop notifications turned off"):
        assert not nodes(tree, gone), f"duplicated/dead Setup line: {gone}"
    assert not [node for node in tree.iter("node")
                if node.get("text", "").startswith("Link source:")], \
        "link source must not read ready before a link exists"
    switches = [node for node in tree.iter("node")
                if node.get("content-desc") == "Allow notifications"
                and node.get("class", "").endswith("Switch")]
    assert len(switches) == 1 and switches[0].get("checked") == "false", \
        "notifications switch reads off while permission is missing"
    capture_screen("setup.png", "Setup card audited")
    # Wait in place: a searching sweep would swipe behind the dialog
    # and dismiss it / change tabs before asserting. A tap can be
    # lost while the page settles, so retry it while still on Setup.
    for attempt in range(3):
        if page_key(snapshot()) != "Settings":
            tap_bottom_tab("Settings")
            until("Setup card after returning to Settings",
                  lambda: nodes(snapshot(), "Setup"))
        tap_content_description("Explain: Full video access needed")
        time.sleep(1)
        try:
            capture_screen(f"setup-explain-after-tap-{attempt + 1}.png",
                           "Setup explanation after tap")
        except AssertionError as error:
            print(f"device smoke: after-tap capture failed: {error}",
                  file=sys.stderr, flush=True)
        try:
            until("Setup explanation dialog",
                  lambda: nodes(snapshot(),
                                "BeatDrop needs full video access",
                                starts=True),
                  seconds=12)
            break
        except AssertionError:
            tree = snapshot()
            print(f"device smoke: explanation tap {attempt + 1} did not "
                  f"open dialog; page_key={page_key(tree)!r}",
                  file=sys.stderr, flush=True)
            dump_visible("Setup explanation dialog", tree)
            texts = {node.get("text", "") for node in tree.iter("node")}
            if any("keeps stopping" in text for text in texts):
                try:
                    log = adb("logcat", "-d", "-t", "6000")
                    lines = [line for line in log.splitlines()
                             if ("FATAL" in line
                                 or "E AndroidRuntime" in line)
                             and "uiautomator" not in line]
                    print("device smoke: crash logcat:\n"
                          + "\n".join(lines[-120:]),
                          file=sys.stderr, flush=True)
                except Exception as error:
                    print(f"device smoke: logcat failed: {error}",
                          file=sys.stderr, flush=True)
            if attempt == 2:
                raise
    capture_screen("setup-explain.png", "Setup line explanation")
    tap("Copy explanation", button=True, resource_id="android:id/button1")
    assert not nodes(snapshot(), "BeatDrop needs full video access",
                     starts=True), "explanation dialog closes after copy"
    # The compact status row itself opens the same explanation, not permissions.
    tap("Full video access needed")
    until("compact status row explanation",
          lambda: nodes(snapshot(), "BeatDrop needs full video access", starts=True))
    tap("Close", button=True)
    assert not nodes(snapshot(), "BeatDrop needs full video access", starts=True), \
        "status row explanation closes without changing permissions"
    assert_visible("Allow notifications")
    toggles = [node for node in snapshot().iter("node")
               if node.get("content-desc") == "Allow notifications"
               and node.get("class", "").endswith("Switch")]
    assert len(toggles) == 1 and toggles[0].get("checked") == "false", \
        "explanation leaves the notification switch off"
    tap_content_description("Explain: Allow notifications")
    until("notification explanation opens without toggling",
          lambda: nodes(snapshot(), "Notifications let each finished video ask for its recipients.",
                        starts=True))
    tap("Close", button=True)
    assert_visible("Allow notifications")
    toggles = [node for node in snapshot().iter("node")
               if node.get("content-desc") == "Allow notifications"
               and node.get("class", "").endswith("Switch")]
    assert len(toggles) == 1 and toggles[0].get("checked") == "false", \
        "notification's own explanation leaves the switch off"


def tap_mark(name):
    # Tapping a Home card opens recipient capture; marking is the card's
    # checkbox, labelled "Mark for sharing: <name>" for accessibility. The
    # same clip can appear under both Needs recipients and Recent videos;
    # find_visible taps the first on-screen copy. Either copy is a valid
    # toggle only because the app syncs both copies (round 12: it did
    # not, so the untouched copy went stale) and assert_library now
    # requires every copy to agree after each toggle.
    label = "Mark for sharing: " + name
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == label and node.get("enabled") == "true",
        f"mark checkbox for {name!r}")
    adb("shell", "input", "tap", str(x), str(y))


def tap_quick_share(name):
    # Per-video quick share icon (#215): a circular icon button on the
    # card, labelled "Quick share: <name>", opening recipient choice
    # for exactly that video without toggling its mark checkbox.
    label = "Quick share: " + name
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == label
        and node.get("resource-id", "").endswith(":id/quick_share_button")
        and node.get("enabled") == "true",
        f"quick share icon for {name!r}")
    adb("shell", "input", "tap", str(x), str(y))


def card_title_point(tree, name, width, nav_top):
    """A safe tap point on a clip card's title, or None if none is usable.

    MainActivity wires the click/long-click to the whole MaterialCardView
    (content description "<name>. <state>"); the title TextView is not
    clickable itself and the mark checkbox is a separate clickable child
    at the end of the row. A title centre is therefore only a card tap
    when the title is fully above the bottom bar, the point lies inside
    its card, and no other clickable node (above all that checkbox)
    covers the point. The same clip can appear under both Needs
    recipients and Recent videos; either copy opens the same dialog, so
    take the topmost usable one.
    """
    checkboxes = [node_bounds(node) for node in tree.iter("node")
                  if node.get("content-desc") == "Mark for sharing: " + name]
    cards = [node_bounds(node) for node in tree.iter("node")
             if node.get("clickable") == "true"
             and node.get("content-desc", "").startswith(name + ". ")]
    clickables = [(node, node_bounds(node)) for node in tree.iter("node")
                  if node.get("clickable") == "true"
                  and node.get("enabled") == "true"]
    points = []
    for node in tree.iter("node"):
        if (node.get("text") != name or node.get("enabled") != "true"
                or not node.get("class", "").endswith("TextView")
                or node.get("resource-id") == "android:id/text1"
                or node.get("resource-id", "").endswith(":id/alertTitle")):
            continue
        bounds = node_bounds(node)
        if not bounds:
            continue
        left, top, right, bottom = bounds
        if right <= left or bottom <= top or top < 8 or top > nav_top - 16:
            continue
        # Try several points on the title, not only its centre: the
        # sticky marked bar sits between the scroll viewport and the
        # bottom navigation, so a title whose centre is behind that
        # bar can still have a clean, tappable upper part, and a
        # quick-share circle can cover one side of the row.
        found = None
        for y in ((top + bottom) // 2, top + (bottom - top) // 4,
                  top + 3 * (bottom - top) // 4):
            if not 8 <= y < nav_top - 8:
                continue
            for x in ((left + right) // 2, left + (right - left) // 4,
                      left + 3 * (right - left) // 4,
                      left + (right - left) // 8):
                if not 0 <= x < width:
                    continue
                if any(box and box[0] - 8 <= x < box[2] + 8
                       and box[1] - 8 <= y < box[3] + 8
                       for box in checkboxes):
                    continue
                if cards and not any(card and card[0] <= x < card[2]
                                     and card[1] <= y < card[3]
                                     for card in cards):
                    continue
                if any(box and box[0] <= x < box[2]
                       and box[1] <= y < box[3]
                       and not other.get("content-desc", "").startswith(
                           name + ". ")
                       for other, box in clickables):
                    continue
                found = (top, x, y, bounds)
                break
            if found:
                break
        if found:
            points.append(found)
    return min(points) if points else None


def find_card_title(name, done=None):
    """Scroll a clip card's title fully into view and return its tap point.

    Uses search_page's hint-ordered exhaustive sweep: the checks
    before a card tap (library scan, Share-button lookup) leave the
    tall Home page at an end, so the title is usually absent from the
    hierarchy -- searching only downwards from there, as earlier
    rounds did, only finds it if a direction-flip heuristic happens
    to fire. The hint starts the sweep the right way; both directions
    are still covered before failing.
    """
    def extract(tree, width, nav_top):
        if dialog_open(tree):
            # A dialog title can carry the filename; it is not the card.
            return None, []
        point = card_title_point(tree, name, width, nav_top)
        if point:
            return ((point[1], point[2]), point[3]), []
        hints = [node_bounds(node) for node in tree.iter("node")
                 if node.get("text") == name
                 and node.get("resource-id") != "android:id/text1"
                 and not node.get("resource-id", "").endswith(
                     ":id/alertTitle")]
        return None, [bounds for bounds in hints if bounds]

    return search_page(f"card title {name!r}", extract,
                       f"Visible card title missing: {name!r}", done=done)


def card_dialog_open(tree, name, *, hold):
    """The exact dialog a card tap/long-press must open.

    Tapping opens recipient capture; long-pressing opens the review
    menu (title is the clip filename, and "Send to" is
    merely one of its rows). Round 8's dump of the recipient dialog
    held only its title, message and Cancel -- no list rows yet, and
    the Material title node is not android:id/alertTitle -- so
    matching that resource-id rejected the very dialog on screen and
    the retry check called it a different dialog. Recognise each
    dialog by the text only it carries instead: recipient capture is
    the title plus its capture message (the review row has no such
    message, the channel-entry dialog carrying the same message has
    a channel title, and the confirm dialog sharing the title has a
    different message). The review menu has no message, so it is the
    filename as the dialog title (alertTitle in any namespace); if
    no title node is identifiable in the dump, fall back to filename
    plus an enabled Cancel without the capture message -- the Home
    page behind the menu carries the filename but no Cancel, and no
    dialog-open id may be required here either: round 10's recipient
    dialog was plainly on screen (title, message, Cancel) while its
    list id/rows were absent from the dump, so any predicate that
    demands a list (or another layout id) times out on a dialog
    that is already open. The list rows need not be in the
    hierarchy yet either way: the caller's exact-items assertion
    still gates on the exact channel set (or review rows), so this
    recognition weakens nothing.
    """
    if not hold:
        return bool(nodes(tree, "Send to")
                    and nodes(tree, "Choose how"))
    titles = [node.get("text", "") for node in tree.iter("node")
              if node.get("resource-id", "").endswith(":id/alertTitle")]
    if titles:
        return name in titles
    return bool(nodes(tree, name)
                and nodes(tree, "Close", attribute=("enabled", "true"))
                and not nodes(tree, "Choose how"))


def tap_card(name, *, hold=False):
    # The card title is the exact filename; tapping it opens recipient
    # capture, long-pressing opens the review menu. Verify that exact
    # dialog and retry once from a fresh hierarchy if the first tap
    # produced none (a tap swallowed by a still-settling page must not
    # read as a broken dialog). The retry cannot mask a wrong-element
    # tap: if the first tap had toggled the mark checkbox, the caller's
    # following library assertion still sees the changed mark, and a
    # wrong dialog still fails its exact-items assertion.
    #
    # The dialog can also arrive after the wait below gives up (slow
    # hierarchy dumps on a loaded emulator): round 7's retry then
    # searched for the card title behind the already-open recipient
    # dialog and failed with the dialog plainly on screen. So before
    # re-tapping -- and throughout the retry search -- an already-open
    # expected dialog is success, not a missing card. Only after a tap
    # in this call counts: a dialog left open by an earlier step must
    # not be mistaken for this tap's outcome. Any other dialog open at
    # the retry check is the wrong outcome and fails at once.
    def expected_open():
        try:
            return card_dialog_open(snapshot(), name, hold=hold)
        except (subprocess.SubprocessError, ET.ParseError):
            return False

    for attempt in range(2):
        if attempt:
            try:
                tree = snapshot()
            except (subprocess.SubprocessError, ET.ParseError):
                tree = None
            if tree is not None:
                if card_dialog_open(tree, name, hold=hold):
                    return
                if dialog_open(tree):
                    dump_visible(f"expected dialog for card {name!r}", tree)
                    raise AssertionError(
                        f"{'Long-pressing' if hold else 'Tapping'} card {name!r} "
                        "opened a different dialog")
        point = find_card_title(
            name,
            done=(lambda tree: card_dialog_open(tree, name, hold=hold))
            if attempt else None)
        if point is None:
            # The expected dialog opened during the retry search.
            return
        x, y = point
        if hold:
            adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "800")
        else:
            adb("shell", "input", "tap", str(x), str(y))
        try:
            until(f"dialog opens after {'long-pressing' if hold else 'tapping'} "
                  f"card {name!r}", expected_open, seconds=10)
            return
        except AssertionError:
            if expected_open():
                return
            if attempt:
                raise AssertionError(
                    f"{'Long-pressing' if hold else 'Tapping'} card {name!r} "
                    "opened no dialog after one retry with a fresh hierarchy")


def dialog_list(tree):
    # The Material/AppCompat select-dialog ListView is
    # @+id/select_dialog_listview in the app namespace, not
    # android:id/list (the same trap as alertTitle in round 8).
    # Framework dialogs carry android:id/list, so accept either,
    # still exactly one. Round 10 proved this container can be
    # absent from the dump altogether while its dialog is open
    # (recipient capture: title, message and Cancel visible, no
    # list id, no rows), so nothing may *require* it: callers use
    # it when present and fall back to the rows/dialog interior
    # when it is not.
    lists = [node for node in tree.iter("node")
             if node.get("resource-id") == "android:id/list"
             or node.get("resource-id", "").endswith(
                 ":id/select_dialog_listview")]
    return lists[0] if len(lists) == 1 else None


def dialog_items(tree):
    """The materialised rows of the open dialog's list, in display order.

    Rows are the android:id/text1 nodes of the dialog list: the page
    behind the dialog is also in the hierarchy and can carry the
    same label (the selected language in Settings, a filename on
    Home), and tapping that copy would land outside the dialog and
    dismiss it, so when the list container is identifiable only its
    rows count. When it is absent from the dump (round 10), the
    text1 rows themselves are the only row evidence there is -- no
    page behind these dialogs (Home/Queue/Settings) uses
    android:id/text1 -- so collect those instead of reporting an
    open dialog as rowless forever. Recipient capture is the one
    dialog without a list: setMessage + setItems collapsed its
    channel list to zero height, so its message and channel rows
    share a scrollable custom view and each row button carries the
    app-namespace delivery_channel_row id instead of text1.
    """
    listing = dialog_list(tree)
    scope = listing if listing is not None else tree
    return [node for node in scope.iter("node")
            if node.get("resource-id") == "android:id/text1"
            or node.get("resource-id", "").endswith(
                ":id/delivery_channel_row")]


def swipe_dialog_list(tree, *, down):
    """Scroll the dialog list itself, never the page behind it.

    A dialog whose content is taller than the dialog itself (recipient
    capture: capture text, link source and the Instagram handoff line
    above four channel rows in one scrollable custom view) leaves later
    rows outside the fold, so they are not materialised in the
    hierarchy until the dialog content scrolls. A generic page swipe
    starts at screen centre and can begin outside the dialog,
    dismissing it; swiping inside the
    dialog cannot. Prefer the list bounds; when the list container is
    absent from the dump (round 10), swipe the row area if rows are
    materialised, else the dialog interior just above/left of its
    enabled Cancel button, which is inside the dialog by construction
    and over its scrollable content. Returns False when no dialog
    interior can be located, so callers wait instead of swiping the
    page behind it.
    """
    listing = dialog_list(tree)
    bounds = node_bounds(listing) if listing is not None else None
    if bounds and (bounds[2] <= bounds[0] or bounds[3] - bounds[1] < 24):
        bounds = None
    if bounds is None:
        rows = [box for box in (node_bounds(node)
                                for node in dialog_items(tree)) if box]
        if rows:
            bounds = (min(box[0] for box in rows), min(box[1] for box in rows),
                      max(box[2] for box in rows), max(box[3] for box in rows))
    if bounds is not None:
        left, top, right, bottom = bounds
        if right <= left or bottom - top < 24:
            return False
        x = (left + right) // 2
        near, far = top + (bottom - top) // 5, top + (bottom - top) * 4 // 5
        begin, end = (far, near) if down else (near, far)
        adb("shell", "input", "swipe", str(x), str(begin), str(x), str(end),
            "350")
        return True
    cancels = [box for box in (node_bounds(node) for node in tree.iter("node")
                               if node.get("text") == "Close"
                               and node.get("enabled") == "true"
                               and node.get("class", "").endswith("Button"))
               if box]
    if not cancels:
        return False
    left, top, _, _ = cancels[-1]
    x = max(1, left - 24)
    far = top - 48
    near = max(48, top // 2)
    if far - near < 24:
        return False
    begin, end = (far, near) if down else (near, far)
    adb("shell", "input", "swipe", str(x), str(begin), str(x), str(end),
        "350")
    return True


def assert_dialog_items(labels, description):
    """Assert the dialog list offers exactly `labels`, scrolling it.

    Rows outside the list's fold do not exist in the hierarchy, so
    collect them across scroll positions (the same reason scan_page
    exists for tall pages) instead of demanding every label in one
    snapshot. Scroll to the list top first, then sweep down, so the
    result does not depend on where the list was left; each swipe
    settles before the next snapshot. The collected set must match
    exactly: a missing channel and an extra unexpected row both fail.
    """
    expected = list(labels)
    seen = []
    opening_polls = 0
    last_tree = None
    for down in (False, True):
        last_signature = None
        for _ in range(24):
            tree = until(f"hierarchy while checking {description}", snapshot)
            last_tree = tree
            rows = dialog_items(tree)
            for node in rows:
                text = node.get("text", "")
                if text not in seen:
                    seen.append(text)
            if set(seen) == set(expected):
                return
            # Whole-tree signature, not just rows: with no rows
            # materialised yet (round 10) the message scrolling is
            # the only sign the dialog content is still moving, and
            # a rows-only signature would call that "settled" after
            # a single swipe and give up before the rows appear.
            signature = tree_signature(tree)
            if signature == last_signature:
                break
            last_signature = signature
            if not swipe_dialog_list(tree, down=down):
                # No dialog interior located yet (dialog still
                # opening); wait for it, never swipe the page behind.
                opening_polls += 1
                if opening_polls > 10:
                    break
                last_signature = None
                time.sleep(0.3)
                continue
            time.sleep(0.25)
    if last_tree is not None:
        dump_visible(description, last_tree)
    raise AssertionError(
        f"{description}: dialog items {seen!r}, expected exactly {expected!r}")


def tap_dialog_item(label):
    """Tap one row of the open dialog list, scrolling the list to it."""
    width, height = screen_size()
    search_down = True
    last_signature = None
    swiped = False
    for _ in range(32):
        tree = until(f"hierarchy while finding dialog item {label!r}", snapshot)
        rows = dialog_items(tree)
        # Whole-tree signature for the same reason as
        # assert_dialog_items: scrolling message-only content (no
        # rows materialised yet) must not read as "not moving" and
        # flip the search direction back and forth.
        signature = tree_signature(tree)
        if swiped and signature == last_signature:
            search_down = not search_down
        swiped = False
        last_signature = signature
        listing = dialog_list(tree)
        list_bounds = node_bounds(listing) if listing is not None else None
        # Without a list container in the dump (round 10) the row's
        # own on-screen centre is the tap target; with one, the
        # centre must also lie inside the list, so a partially
        # scrolled row whose centre sits under the message or the
        # buttons scrolls further first instead of tapping through.
        container = list_bounds or (0, 0, width, height)
        for node in rows:
            if node.get("text", "") != label or node.get("enabled") != "true":
                continue
            bounds = node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            x, y = (left + right) // 2, (top + bottom) // 2
            if (0 <= x < width and 0 < y < height
                    and container[0] <= x < container[2]
                    and container[1] < y < container[3]):
                adb("shell", "input", "tap", str(x), str(y))
                return
            search_down = y >= container[3]
            break
        if not swipe_dialog_list(tree, down=search_down):
            time.sleep(0.3)
            continue
        time.sleep(0.25)
        swiped = True
    dump_visible(f"dialog item {label!r}", tree)
    raise AssertionError(f"Dialog item missing: {label!r}")


def assert_visible(label, *, enabled=False, starts=False):
    """Assert a label is actually on screen, scrolling the page to it.

    Off-fold ScrollView children are absent from the uiautomator hierarchy,
    so a plain snapshot search can never see the bottom of a tall page
    (the Event tab's Permissions card, for one). Checking labels in
    top-to-bottom page order keeps the scrolling monotonic.
    """
    find_visible(
        lambda node: (node.get("text", "").startswith(label) if starts
                      else node.get("text", "").casefold() == label.casefold())
        and (not enabled or node.get("enabled") == "true"),
        f"visible {label!r}" + (" (enabled)" if enabled else ""),
        verify=False)


def collapse_shade_if_open(tree):
    # PR #199 run 51415920718: the notification shade was open over
    # Home (systemui texts, no BeatDrop labels), so the first Home
    # assertion timed out on a page that was actually fine underneath.
    # A downward scroll-to-top swipe at the very top can pull the
    # shade; collapse it and let the caller re-snapshot.
    def shade_open(candidate):
        texts = {node.get("text", "") for node in candidate.iter("node")}
        # Notification shade and the expanded Quick Settings panel
        # (run 52049668297: Display brightness / Wi-Fi / Bluetooth /
        # Airplane mode, no BeatDrop labels) are the same obstacle.
        return ("Notification history" in texts
                or "Notification settings" in texts
                or {"Display brightness", "Airplane mode"} <= texts
                or {"Quick Share", "Auto-rotate screen"} <= texts)

    if not shade_open(tree):
        return False
    # Collapse repeatedly, never Back: on a loaded emulator the
    # shade can close between the verifying snapshot and a Back
    # keyevent, and that Back then exits BeatDrop to the launcher
    # (runs 52044361159 / 52046150912). Collapse is harmless when
    # the shade is already closed.
    for _ in range(3):
        adb("shell", "cmd", "statusbar", "collapse")
        time.sleep(0.4)
        try:
            if not shade_open(snapshot()):
                break
        except (subprocess.SubprocessError, ET.ParseError):
            break
    return True


def scroll_to_page_top():
    # Scroll until a settled swipe no longer moves the page: that, not
    # a fixed swipe count, is the top of a tall page. (Four unverified
    # swipes silently stopped short whenever the page was longer, a
    # swipe was swallowed, or fling carried it back down.) Never swipe
    # behind an open dialog. The one shortcut: if this page's top was
    # already verified and no mutating adb command has run since,
    # nothing can have scrolled it away, so the verification swipe
    # (and its dump) is skipped -- the common scroll_to_page_top
    # immediately after a top-of-page assertion. Any intervening tap,
    # tab switch or restart invalidates that and the swipe runs.
    width, height = screen_size()
    tree = _reusable_tree() or until(
        "hierarchy while scrolling to page top", snapshot)
    for _ in range(16):
        if collapse_shade_if_open(tree):
            tree = until("hierarchy after shade collapse", snapshot)
            continue
        if dialog_open(tree):
            return
        if verified_at(tree, "top"):
            return
        signature = tree_signature(tree)
        nav_top = bottom_nav_top(tree, height)
        # Three-quarter-viewport steps: nothing is collected on the
        # way up, so overshooting into the top is exactly the goal.
        swipe_page(width, nav_top, -(nav_top * 3 // 4))
        tree = until("hierarchy while scrolling to page top", snapshot)
        if tree_signature(tree) == signature:
            record_hint(tree, "top", 1)
            return


def assert_share_enabled(expected):
    # Sticky marked bar (with Share) only exists when something is marked;
    # absent is the disabled state.
    if not expected and not nodes(snapshot(), LIBRARY_SHARE):
        return
    node, _, _ = find_visible(
        lambda node: node.get("text") == LIBRARY_SHARE
        and node.get("class", "").endswith("Button"),
        "Share marked videos button on Home", verify=False)
    actual = node.get("enabled") == "true"
    if actual != expected:
        raise AssertionError(
            f"Share marked videos enabled={actual}, expected {expected}")


def tap_bottom_tab(label):
    # Tap the Material item itself, not the decorative label's rectangle.
    def target():
        tree = snapshot()
        if collapse_shade_if_open(tree):
            return None
        bars = [node for node in tree.iter("node")
                if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")]
        if not bars:
            texts = {value for node in tree.iter("node")
                     for value in (node.get("text", ""),
                                   node.get("content-desc", ""))}
            # The app can be backgrounded to the launcher by a stray
            # gesture/back on a loaded emulator (run 52044361159:
            # At a glance / BeatDrop Preview icon, no BeatDrop page).
            # Relaunch it and let the caller retry, throttled so a
            # genuinely broken launch still times out with a dump.
            if "At a glance" in texts and "Google search" in texts:
                now = time.monotonic()
                if now - getattr(target, "relaunched_at", 0) > 10:
                    target.relaunched_at = now
                    package = os.environ.get("PACKAGE", "")
                    print(f"device smoke: relaunching {package} from launcher",
                          file=sys.stderr, flush=True)
                    if package:
                        output = adb("shell", "am", "start", "-W", "-n",
                                     f"{package}/com.alroy.beatdrop.MainActivity")
                        print(f"device smoke: relaunch output: {output.strip()!r}",
                              file=sys.stderr, flush=True)
                    time.sleep(1)
                return None
        # Prefer the navigation bar; fall back to any clickable node
        # carrying the label so a hierarchy shape change cannot stall
        # the whole smoke on one exact structure.
        scopes = bars if len(bars) == 1 else [tree]
        hits = []
        for scope in scopes:
            for node in scope.iter("node"):
                if node is scope or node.get("clickable") != "true" or node.get("enabled") != "true":
                    continue
                exact = node.get("content-desc", "").casefold() == label.casefold()
                if not exact and not nodes(node, label):
                    continue
                bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                if bounds:
                    left, top, right, bottom = map(int, bounds.groups())
                    if right > left and bottom > top:
                        hits.append((exact, (right - left) * (bottom - top),
                                     (left + right) // 2, (top + bottom) // 2))
        if not hits:
            return None
        # The tab item itself carries the label as its content
        # description; a container merely containing the label text
        # (the whole bar) must never win, or its centre taps the
        # middle tab. Among exact matches, largest is the item.
        exact_hits = [hit for hit in hits if hit[0]]
        _, _, x, y = max(exact_hits or hits)
        return x, y

    # A tap can land while the page is still settling and be lost;
    # verify the tab actually became selected, retrying the tap.
    for _ in range(3):
        if page_key(snapshot()) == label:
            return
        try:
            x, y = until(f"clickable bottom tab {label!r}", target)
        except AssertionError:
            dump_visible(f"bottom tab {label!r}", snapshot())
            raise
        print(f"device smoke: tapping bottom tab {label!r} at {x},{y}",
              file=sys.stderr, flush=True)
        adb("shell", "input", "tap", str(x), str(y))
        try:
            until(f"bottom tab {label!r} selected",
                  lambda: page_key(snapshot()) == label, seconds=8)
            return
        except AssertionError:
            tree = snapshot()
            print(f"device smoke: bottom tab {label!r} not selected; "
                  f"page_key={page_key(tree)!r}", file=sys.stderr, flush=True)
            dump_visible(f"bottom tab {label!r} after tap", tree)
            texts = {node.get("text", "") for node in tree.iter("node")}
            if any("keeps stopping" in text for text in texts):
                try:
                    log = adb("logcat", "-d", "-t", "6000")
                    lines = [line for line in log.splitlines()
                             if ("FATAL" in line
                                 or "E AndroidRuntime" in line)
                             and "uiautomator" not in line]
                    print("device smoke: crash logcat:\n"
                          + "\n".join(lines[-120:]),
                          file=sys.stderr, flush=True)
                except Exception as error:
                    print(f"device smoke: logcat failed: {error}",
                          file=sys.stderr, flush=True)
            continue
    raise AssertionError(f"bottom tab {label!r} never became selected")


def find_settings_control(predicate, description, *, verify=False):
    # Scroll only when the requested control is not already on screen.
    # Most callers only assert presence; the ones that tap the result
    # pass verify=True so the tap point is re-confirmed fresh.
    return find_visible(
        lambda node: predicate(node) and node.get("enabled") == "true",
        description, verify=verify)


def assert_connected_apps():
    # Settings names each integration for what it is, under the capability
    # tier that decides the link source. The emulator has no loaded module,
    # so the link source is Drive whether or not passive root signs exist.
    scroll_to_page_top()
    find_settings_control(lambda node: node.get("text") == "App language",
                          "App language")
    find_settings_control(lambda node: node.get("text") == "Setup",
                          "Setup")
    # The selector is the one place the mode is named.
    find_settings_control(lambda node: node.get("text") == "Regular", "Regular")
    # Check root belongs to Xposed mode only; Guide always shows.
    for label in ("Guide",):
        find_settings_control(lambda node, label=label: node.get("text") == label, label)
    assert not nodes(snapshot(), "Show details"), "Settings must not carry a details document"
    print("PASS: Settings Setup lines are detected facts, printed once.",
          flush=True)


def assert_recording_readiness(expected_label):
    # Settings keeps its scroll position across tab switches and the
    # connected-apps check leaves it at the capability-tier card, far
    # below the language card; start from the top so the entry assertion
    # is about the page, not about where the last check stopped scrolling.
    scroll_to_page_top()
    until("BeatDrop Settings before checking recording readiness",
          lambda: nodes(snapshot(), "App language"))
    # Before recording is the last card on the page, below Appearance and
    # the whole capability-tier card; find each label scrolling to it.
    # One summary line only, no status bullet wall.
    for label in ("Setup", expected_label):
        find_settings_control(lambda node: node.get("text") == label, label)
    assert not nodes(until("Settings hierarchy after recording readiness", snapshot), "Close")
    # Leave Settings at its normal entry position for later navigation checks.
    scroll_to_page_top()
    find_settings_control(lambda node: node.get("text") == "App language", "App language")


def tap_picker_control(label):
    _, x, y = find_settings_control(
        lambda node: label in (node.get("text"), node.get("content-desc")),
        label, verify=True)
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
    tap("App language")
    tap_dialog_item("עברית")
    until("Settings uses Hebrew and shows its selected choice",
          lambda: labels_present("שפת האפליקציה", "עברית"))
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
    tap("שפת האפליקציה")
    tap_dialog_item("Español")
    until("Settings uses Spanish and shows its selected choice",
          lambda: labels_present("Idioma de la aplicación", "Español"))
    assert_visible("Tema")
    scroll_to_page_top()
    adb("shell", "am", "force-stop", package)
    until("Spanish survives a cold start", lambda: start_spanish_library(package))
    tap_bottom_tab("Ajustes")
    tap("Idioma de la aplicación")
    tap_dialog_item("English")
    until("Settings returns to English", lambda: nodes(snapshot(), "App language"))
    tap("App language")
    tap_dialog_item("Follow system")
    until("Settings follows the emulator language", lambda: nodes(snapshot(), "App language"))
    until("Settings shows System language as the selected option",
          lambda: (tree := snapshot()) is not None and nodes(tree, "System language")
          and not nodes(tree, "Done", attribute=("clickable", "true")))
    tap_bottom_tab("Home")
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert_visible("Recent videos")
    print("PASS: language from Settings, RTL navigation, locale persistence and palette control.", flush=True)


def start_spanish_library(package):
    if not is_foreground(r"com\.alroy\.beatdrop.*MainActivity"):
        adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity")
    return labels_present("Listo cuando ellos lo estén", "Inicio")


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


def scan_page():
    """Collect every label on a tall page in one collected sweep.

    Home is several viewports tall once clips exist (hero, Needs
    recipients, Recent videos, Marked videos) and off-fold children are
    absent from the hierarchy, so no single snapshot can see the status
    line, every card's mark checkbox and the Share button together.
    Scanning the whole page sees each of them where it actually sits.
    Returns (texts, checked mark filenames, Share enabled states,
    library status lines, mark checkbox states by filename). The last
    keeps every card copy's state, not just checked ones: the same
    clip appears under both Needs recipients and Recent videos, and
    counting distinct checked filenames alone masked a stale copy --
    marking in one section left the other unchecked (invisible), then
    unmarking left it checked, so the library showed both clips
    checked while the status said Marked: 1 (round 12).

    The old scan first scrolled to the top collecting nothing, then
    swept down collecting: two traversals per assert_library, dozens
    of times per smoke. This scan collects on every leg. It heads for
    the nearer end first (per the page hint: the end the last scan or
    search left it at, or the direction it was last heading),
    collecting as it goes, verifies that end with a swipe that no
    longer moves the page, then makes one full collecting sweep to
    the other verified end. Coverage is therefore still a complete
    end-to-end sweep on every call -- a desynced checkbox copy
    anywhere on the page is seen -- but the common case (previous
    scan left the page at an end, a tap or dialog in between did not
    scroll it) is a single sweep plus one end-verification swipe.
    The verification swipe is skipped only when that end was verified
    for this page and no mutating adb command has run since (see
    verified_at), so a mark toggle that grew the page below the old
    bottom is still swept over. Steps are half the viewport, so
    consecutive snapshots overlap by half a screen and no card can be
    skipped between them. Consecutive scans alternate direction,
    each starting where the last finished.
    """
    width, height = screen_size()
    texts, checked, share_states, statuses = set(), set(), set(), set()
    mark_states = {}

    def collect(tree):
        for node in tree.iter("node"):
            text = node.get("text", "")
            if text:
                texts.add(text)
            description = node.get("content-desc", "")
            if description.startswith("Mark for sharing: "):
                name = description.removeprefix("Mark for sharing: ")
                is_checked = node.get("checked") == "true"
                mark_states.setdefault(name, set()).add(is_checked)
                if is_checked:
                    checked.add(name)
            if text == LIBRARY_SHARE and node.get("class", "").endswith("Button"):
                share_states.add(node.get("enabled") == "true")
            if re.fullmatch(r"\d+ videos? · \d+ marked( · \d+ not on this phone)?", text):
                statuses.add(text)

    # Always start from a fresh dump: collected state must be current,
    # never a reused tree from before an asynchronous refresh.
    tree = until("hierarchy while scanning page", snapshot)
    if collapse_shade_if_open(tree):
        tree = until("hierarchy while scanning page", snapshot)
    collect(tree)
    if dialog_open(tree):
        # A dialog over Home means the step before this scan did not
        # finish what it opened. Collecting what is visible and
        # letting assert_library fail/retry on it is stricter (and
        # faster) than swiping the page behind the dialog, which
        # could dismiss it and mask the stuck dialog.
        # Empty share/status sets force assert_library to retry and
        # then fail, rather than passing on the partial page visible
        # behind the dialog (which could hide a desynced copy above).
        return texts, checked, set(), set(), mark_states
    hint = page_hint(tree)
    if hint and hint["region"] == "top":
        first = -1
    elif hint and hint["region"] == "bottom":
        first = 1
    elif hint:
        first = hint["direction"]
    else:
        first = 1
    start_region = "bottom" if first > 0 else "top"
    legs = [first, -first]
    if verified_at(tree, start_region):
        # Already at a verified end with nothing mutating since: the
        # full sweep to the other end is the whole scan.
        legs = [-first]
    final_direction = legs[-1]
    for direction in legs:
        for step in range(24):
            signature = tree_signature(tree)
            nav_top = bottom_nav_top(tree, height)
            # Alternate the swipe column, as in search_page, so a
            # nested scroller or dead strip cannot stall the scan.
            x = width // 2 if step % 2 == 0 else width // 3
            swipe_page(width, nav_top, direction * (nav_top // 2), x=x)
            tree = until("hierarchy while scanning page", snapshot)
            if collapse_shade_if_open(tree):
                # A downward verification swipe at the page top pulls
                # the shade instead of proving the end by an unmoved
                # hierarchy; the pull itself verifies the top, and
                # the scan must not sweep the shade or record a hint
                # from it (runs 52027418740, 52034187257).
                tree = until("hierarchy while scanning page", snapshot)
                collect(tree)
                if direction == -1:
                    break
                continue
            collect(tree)
            if tree_signature(tree) == signature:
                break
        # The next leg starts from this verified end (or, at the
        # step cap, from wherever it reached -- still far taller
        # than any BeatDrop page at half-viewport steps).
    record_hint(tree, "bottom" if final_direction > 0 else "top",
                -final_direction)
    return texts, checked, share_states, statuses, mark_states


def assert_library(count, package, filenames=()):
    """Assert the whole Home library agrees on exactly `count` marks.

    The checked mark checkboxes (one per card copy, so distinct
    filenames), the status line and the Share button's enabled state
    must all agree, wherever they sit on the tall page -- and every
    copy of a clip's checkbox must show the same state, so a stale
    Needs/Recent duplicate fails here at the toggle that desynced it,
    not at some later unmark. A scan that catches an async refresh
    still settling (loading status, rows not yet rendered) is
    retried; a settled disagreement fails.
    """
    problem = "not scanned"
    for attempt in range(3):
        texts, checked, share_states, statuses, mark_states = scan_page()
        problems = []
        if not is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"):
            problems.append("MainActivity is not foreground")
        if len(checked) != count:
            problems.append(f"checked marks {sorted(checked)!r}, expected {count}")
        disagreeing = sorted(name for name, states in mark_states.items()
                             if len(states) > 1)
        if disagreeing:
            problems.append(
                f"mark checkbox copies disagree for {disagreeing!r}")
        if not statuses or not all(
                re.fullmatch(rf"\d+ videos? · {count} marked", text)
                for text in statuses):
            problems.append(f"status lines {sorted(statuses)!r}, expected Marked: {count}")
        if share_states != ({bool(count)} if count else set()):
            problems.append(f"Share enabled states {sorted(share_states)!r}, "
                            f"expected {bool(count)}")
        for name in filenames:
            if name not in texts:
                problems.append(f"clip {name!r} not listed on Home")
        if not problems:
            return texts
        problem = "; ".join(problems)
        if attempt < 2:
            time.sleep(0.5)
    raise AssertionError(f"Home library with {count} marked video(s): {problem}")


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
        width, height = screen_size()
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
    # Home keeps the scroll position where Share was tapped (the Marked
    # card at the bottom); the hero is not in that snapshot.
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert_share_enabled(True)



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
        assert_visible("Paste")
        assert nodes(snapshot(), "Delivery"), "Queue mode toggle stays above Backlog"
        tap("Paste", button=True)
        tap_content_description("Paste text from your chat export")
        zone = adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC"
        timestamp = datetime.fromtimestamp(epoch, ZoneInfo(zone)).strftime("%d/%m/%Y, %H:%M").replace(" ", "%s")
        adb("shell", "input", "text", timestamp + "%s-%sTest:%sSynthetic%s0500000001")
        tap("Use text", button=True, resource_id="android:id/button1")
        tap("Find matching videos", button=True)
        width, height = screen_size()
        adb("shell", "input", "swipe", str(width // 2), str(height * 79 // 100),
            str(width // 2), str(height * 32 // 100), "400")
        candidate = datetime.fromtimestamp(epoch, ZoneInfo(zone)).strftime("%Y-%m-%d %H:%M:%S")
        candidate += " · " + filename

        def open_confirmation():
            tap(candidate, starts=True)
            tap_dialog_item("Share video")
            until("affirmative Backlog share option", lambda: nodes(snapshot(), "Open share menu"))

        open_confirmation()
        tap("Open share menu", button=True)
        until("readable Backlog clip opens Android Sharesheet",
              lambda: input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"))
        tap_test_receiver()
        until("separate receiver verified the exact Backlog fixture",
              lambda: nodes(snapshot(), "DECODED AND RECEIVED " + hashlib.sha256(clip).hexdigest()))
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        until("return from separate receiver to BeatDrop",
              lambda: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"))
        # Backlog kept its scroll position at the results; Paste is at the top.
        scroll_to_page_top()
        assert_visible("Paste")
        open_confirmation()
        remove()
        until("removed fixture no longer exists in MediaStore",
              lambda: "No result found" in adb("shell", query))
        tap("Open share menu", button=True)
        # The status line sits above the results the page is scrolled to.
        assert_visible("This video is no longer available. Check video access and find matches again.")
        assert not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"), \
            "deleted Backlog clip must not open a chooser"
        tap(candidate, starts=True)
        tap_dialog_item("Add to batch review")
        adb("shell", "input", "swipe", str(width // 2), str(height * 33 // 100),
            str(width // 2), str(height * 80 // 100), "400")
        tap("Review selected videos (1)", button=True)
        tap("Mark these videos", button=True, resource_id="android:id/button1")
        assert_visible("A selected video is unavailable. Nothing was marked.")
        assert_visible("Review selected videos (1)")
        assert not nodes(snapshot(), "Videos marked in your library. Nothing was sent.")
        print("PASS: Backlog shares the intact synthetic clip and refuses to share or mark it after deletion.",
              flush=True)
    finally:
        remove()
    tap_bottom_tab("Home")
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert_library(2, package, VIDEOS)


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
            _, x, y = find_settings_control(roots_control, "DocumentsUI locations",
                                        verify=True)
            adb("shell", "input", "tap", str(x), str(y))
            tap("Downloads")
        tap(filename)

    def assert_empty_queue():
        # Title and mode toggle are fixed; the status line, empty state
        # and agent card stack down the delivery page, whose scroll
        # position is retained wherever Import was last tapped.
        scroll_to_page_top()
        for label in ("Sharing queue", "Delivery", "Backlog",
                      "No deliveries waiting.", "Nothing waiting", "Muse"):
            assert_visible(label)
        # No Show details expand on the Muse card: Export/Import visible.
        assert not nodes(snapshot(), "Show details"), \
            "Muse card must not hide Export/Import behind Show details"
        for label in ("Export queue for Muse", "Import delivery status"):
            assert_visible(label)

    try:
        tap_bottom_tab("Queue")
        try:
            assert_empty_queue()
        except AssertionError:
            report_initial_queue_failure()
            raise
        tap("Backlog", button=True)
        assert_visible("Paste")
        assert_visible("No chat imported")
        assert not nodes(snapshot(), "Import delivery status"), \
            "Backlog mode hides the delivery page"
        tap("Delivery", button=True)
        assert_empty_queue()
        open_picker()
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        assert_empty_queue()
        open_picker()
        select_download("BeatDrop-smoke-conflict.json")
        # Import feedback replaces the status line at the top of the
        # delivery page; the page is scrolled to the agent card.
        scroll_to_page_top()
        assert_visible("Status file could not be read. Nothing was changed.")
        open_picker()
        select_download("BeatDrop-smoke-valid.json")
        scroll_to_page_top()
        assert_visible("Status imported: 0 applied, 1 unknown, 0 ignored.")
        tap_bottom_tab("Home")
        scroll_to_page_top()
        assert_visible("Ready when they are")
        tap_bottom_tab("Queue")
        assert_empty_queue()
        tap_bottom_tab("Home")
        scroll_to_page_top()
        assert_visible("Ready when they are")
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
    def assert_initial_home():
        # UiAutomation sometimes has no root immediately after Android
        # reports a successful start; wait for a real tree with the bar.
        def bottom_tabs():
            tree = snapshot()
            bar = next((node for node in tree.iter("node")
                        if node.get("resource-id", "").endswith(":id/beatdrop_bottom_navigation")), None)
            if bar is None:
                return None
            # Exactly four bottom tabs, in order; Backlog is not a tab.
            tabs = sorted(
                (int(node_bounds(node)[0]), node.get("text"))
                for node in bar.iter("node")
                if node.get("text") in ("Home", "Event", "Queue", "Settings", "Backlog", "Videos")
                and node_bounds(node))
            return [label for _, label in tabs]

        tabs = until("initial Home bottom bar", bottom_tabs)
        assert tabs == ["Home", "Queue", "Settings"], \
            f"bottom tabs are {tabs!r}"
        # Hero, Needs recipients, Recent videos and the Marked card stack
        # down a page taller than the viewport; assert in page order.
        scroll_to_page_top()
        for label in ("Ready when they are", "Needs recipients", "Recent videos"):
            assert_visible(label)
        assert not nodes(snapshot(), "Search video names"), \
            "there is no video-name search on Home"

    assert_initial_home()
    adb("shell", "am", "start", "-W", "-n", f"{package}/com.alroy.beatdrop.MainActivity",
        "-a", "com.alroy.beatdrop.OPEN_EVENT")
    # Actions first: entry shows the Session card, no dialog.
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert not nodes(snapshot(), "Close"), \
        "Event entry shows no confirmation or permission dialog"
    # The Event page is taller than the viewport (How, Session, Tier,
    # Permissions), and off-fold children are absent from the hierarchy,
    # so assert each label on screen in top-to-bottom page order instead
    # of requiring the whole page in one snapshot. "Allow video access"
    # is the last control on the page; without scrolling it never appears.
    # Actions first (PR #199): Session, Tier summary, How, Permissions.
    assert_visible("One video", enabled=True)
    assert_visible("Event", enabled=True)
    # Stop sits directly under the start row in the same Session card, so
    # its absence from this snapshot means no session was started.
    assert not nodes(snapshot(), "Stop event"), \
        "Event entry must not start a session"
    # Event is actions/state only: active line in the session card, then
    # one-time setup (fresh install). No tier/how/permissions cards.
    assert not nodes(snapshot(), "Your tier"), "tier card must be gone"
    assert not nodes(snapshot(), "Setup"), "setup lives in Settings, not Home"
    tap_bottom_tab("Settings")
    assert_visible("Setup")
    capture_setup()
    assert_visible("Allow notifications")
    tap("Xposed", button=True)
    assert_visible("BeatDrop module: not detected")
    assert_visible("Root: not checked")
    assert_visible("Check root")
    assert_visible("Allow notifications")
    assert not nodes(snapshot(), "Scope Camera + Photos")
    assert not nodes(snapshot(), "Restart camera")
    tap("Regular", button=True)
    assert not nodes(snapshot(), "BeatDrop module: not detected")
    assert not nodes(snapshot(), "Root: not checked")
    assert_connected_apps()
    # Updates card for before/after review (#215): automatic check
    # switch state as first shown, before any toggle. The card only
    # exists in the Preview package; the main candidate package has
    # no updater by design, so asserting it there fails every main
    # run while PR runs (Preview package) pass.
    if os.environ.get("PACKAGE", "").endswith(".preview"):
        assert_visible("Check updates")
        assert_visible("Updates")
        capture_screen("updates.png", "Updates card")
        switch_label = "Check for updates automatically"

        def assert_update_switch(expected):
            node, _, _ = find_visible(
                lambda n: n.get("content-desc") == switch_label
                and n.get("enabled") == "true", switch_label)
            assert len([n for n in snapshot().iter("node")
                        if n.get("content-desc") == switch_label]) == 1, \
                "exactly one automatic update switch"
            assert node.get("checked") == expected, \
                f"automatic update check switch expected {expected}"

        def assert_ungranted_update_idle():
            permission = adb("shell", "dumpsys", "package", package)
            assert re.search(r"android\.permission\.POST_NOTIFICATIONS: granted=false\b",
                             permission), "notification permission must remain ungranted"
            assert_visible("Installed:", starts=True)
            assert_visible("Check updates", enabled=True)
            assert not nodes(snapshot(), "Download & install"), \
                "no automatic update offer while notification permission is missing"

        assert_update_switch("false")
        assert_ungranted_update_idle()
        tap_content_description(switch_label)
        assert_update_switch("true")
        assert_ungranted_update_idle()
        adb("shell", "am", "force-stop", package)
        start_library(package)
        tap_bottom_tab("Settings")
        assert_update_switch("true")
        assert_ungranted_update_idle()
        tap_content_description(switch_label)
        assert_update_switch("false")
        adb("shell", "am", "force-stop", package)
        start_library(package)
        tap_bottom_tab("Settings")
        assert_update_switch("false")
        assert_ungranted_update_idle()
        print("PASS: automatic update check defaults OFF, explicit on/off persists, "
              "missing notification permission leaves updater idle.", flush=True)
    else:
        print("PASS: no updater card outside the Preview package.", flush=True)
    assert_recording_readiness("Ready to record")
    tap_bottom_tab("Home")
    assert_initial_home()
    exercise_status_import()
    expected_digests = seed_media()
    adb("shell", "pm", "grant", package, "android.permission.READ_MEDIA_VIDEO")
    adb("shell", "am", "force-stop", package)
    start_library(package)
    assert_library(0, package, VIDEOS)
    assert_share_enabled(False)
    scroll_to_page_top()
    assert_visible("One video", enabled=True)
    assert_visible("Camera", enabled=True)
    tap_bottom_tab("Settings")
    assert_recording_readiness("Ready to record")
    tap_bottom_tab("Home")
    assert_library(0, package, VIDEOS)
    # Notifications are surfaced, not a gate: starting works without them,
    # Allow notifications stays visible, and stopping restores the library.
    # Session controls and the Permissions card cannot share one snapshot
    # on this tall page, so assert them on screen in page order and
    # scroll back to the Session card before tapping its controls. The
    # negative checks run on a snapshot taken at the Session card, where
    # the absent control would sit if it were shown.
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert_visible("One video", enabled=True)
    assert_visible("Event", enabled=True)
    assert not nodes(snapshot(), "Stop event"), "inactive Home shows no Stop"
    assert not nodes(snapshot(), "Close"), "inactive Home shows no dialog"
    scroll_to_page_top()
    tap("Event", button=True)
    # Starting reads the baseline on a worker; wait in place for the
    # Session summary to flip before asserting the rest on screen.
    until("persistent event runs without notification permission",
          lambda: nodes(snapshot(), "Event running"))
    assert_visible("Event running")
    assert_visible("Stop event", enabled=True)
    assert not nodes(snapshot(), "One video"), \
        "persistent event hides the one-video start"
    assert not nodes(snapshot(), "Close"), "starting an event shows no dialog"
    scroll_to_page_top()
    tap("Stop event", button=True)
    assert_visible("Ready when they are")
    assert_visible("Event", enabled=True)
    assert not nodes(snapshot(), "Stop event"), \
        "stopping the event restores the start controls"
    tap("One video", button=True)
    until("one-video mode arms from Home",
          lambda: nodes(snapshot(), "The next finished video will ask for its recipients, then this mode turns off."))
    assert_visible("The next finished video will ask for its recipients, then this mode turns off.")
    assert_visible("Cancel one video", enabled=True)
    assert not nodes(snapshot(), "Stop event"), \
        "one-video armed must not say Stop event"
    assert not nodes(snapshot(), "One video"), \
        "one-video mode hides its own start"
    tap("Cancel one video", button=True)
    assert_visible("One video", enabled=True)
    assert not nodes(snapshot(), "Stop event"), \
        "stopping one-video mode restores the start controls"
    print("PASS: Home starts and stops persistent and one-video modes; "
          "missing notifications are surfaced, not a gate.", flush=True)
    assert_library(0, package, VIDEOS)
    def indexed_duration(name):
        query = ('content query --uri content://media/external/video/media '
                 '--projection duration --where "_display_name=\'' + name + '\'"')
        match = re.search(r"duration=(\d+)", adb("shell", query))
        return int(match.group(1)) if match and int(match.group(1)) > 0 else None

    durations = {name: until(f"indexed duration for {name}", lambda: indexed_duration(name)) for name in VIDEOS}

    # Each card shows the filename as its title and "date · mm:ss" as a
    # separate meta line, under both Needs recipients and Recent videos;
    # the copies are in different parts of the tall page, so scan it.
    texts, _, _, _, _ = scan_page()
    for name in VIDEOS:
        assert name in texts, f"{name!r} not listed on Home"
        seconds = (durations[name] + 999) // 1000
        minutes, seconds = divmod(seconds, 60)
        suffix = f" · {minutes:02d}:{seconds:02d}"
        assert any(text.endswith(suffix) for text in texts), \
            f"no Home card shows the indexed length {suffix!r} for {name!r}"

    # Before/after review evidence (#215): rendered Home with the
    # synthetic cards on screen, captured before any marking.
    assert_visible(VIDEOS[0])
    capture_home_cards()
    # One-time Home notice: notifications permission was never
    # granted in this proof, so it shows; Dismiss hides it for good.
    scroll_to_page_top()
    assert_visible("BeatDrop notifications turned off")
    tap("Dismiss", button=True)
    assert not nodes(snapshot(), "BeatDrop notifications turned off"), \
        "dismissed notification notice stays gone"
    print("PASS: one-time Home notification notice shown while "
          "permission missing; Dismiss hides it.", flush=True)
    tap_mark(VIDEOS[0])
    assert_library(1, package, VIDEOS)
    assert_share_enabled(True)
    # Tapping the card itself opens recipient capture, not marking.
    tap_card(VIDEOS[0])
    # The dialog stacks a hint (capture text, link source) above
    # the four one-word icon channel rows in one scrollable
    # custom view (setMessage + setItems collapsed the channel list to
    # zero height), so the last rows can be below the fold and absent
    # from any single hierarchy dump. So "open" is title + message +
    # enabled Cancel in one snapshot, nothing else; the exact channel
    # set is still asserted right after, scrolling the dialog content
    # to collect the rows.
    def recipient_capture_parts(tree):
        return (("title", bool(nodes(tree, "Send to"))),
                ("capture message",
                 bool(nodes(tree, "Choose how"))),
                ("enabled Close",
                 bool(nodes(tree, "Close", attribute=("enabled", "true")))))

    last_capture_tree = None

    def recipient_capture_open():
        nonlocal last_capture_tree
        last_capture_tree = snapshot()
        return all(present for _, present
                   in recipient_capture_parts(last_capture_tree))

    try:
        until("recipient capture dialog opens", recipient_capture_open)
    except AssertionError:
        # tap_card already recognised this dialog by title and message,
        # so a timeout here means a stricter part never materialised in
        # the same snapshot; name which, with what was on screen.
        if last_capture_tree is not None:
            dump_visible("recipient capture dialog opens", last_capture_tree)
            missing = [name for name, present
                       in recipient_capture_parts(last_capture_tree)
                       if not present]
            print(f"device smoke: recipient capture missing parts: "
                  f"{missing!r}", file=sys.stderr, flush=True)
        raise
    assert_dialog_items(
        ("QR", "Instagram", "WhatsApp", "Email"),
        "recipient capture offers QR, WhatsApp, Instagram and email")
    tap_dialog_item("Email")
    until("email capture asks for an email address and sends nothing",
          lambda: (tree := snapshot()) is not None
          and any(node.get("content-desc") == "email address"
                  for node in tree.iter("node"))
          and nodes(tree, "Close", attribute=("enabled", "true")))
    tap("Close", button=True)
    assert_library(1, package, VIDEOS)
    assert not nodes(snapshot(), "Send to"), \
        "cancelling recipient capture queues nothing"
    print("PASS: card tap opens recipient capture with all four channels; "
          "Close keeps the mark.", flush=True)
    # Quick share icon on the unmarked video: same recipient choice,
    # and the mark count must not move (still only VIDEOS[0] marked).
    tap_quick_share(VIDEOS[1])
    until("quick share opens recipient capture", recipient_capture_open)
    tap("Close", button=True)
    assert_library(1, package, VIDEOS)
    assert not nodes(snapshot(), "Send to"), \
        "cancelling quick share queues nothing"
    print("PASS: quick share icon opens recipient capture for its own "
          "video; Close leaves marks unchanged.", flush=True)
    # Assigned recipients are per video (#222): no global side button,
    # a count chip on the card, remove/edit in that video's list while
    # the link is still pending, Close not Cancel.
    assert not nodes(snapshot(), "Assigned recipients"), \
        "global Assigned recipients button must be gone (#222)"
    tap_card(VIDEOS[0])
    until("recipient capture reopens for assignment", recipient_capture_open)
    tap_dialog_item("Email")
    until("email capture field", lambda: any(
        node.get("content-desc") == "email address"
        for node in snapshot().iter("node")))
    tap("email address")
    adb("shell", "input", "text", "synthetic@example.com")
    tap("OK", button=True, resource_id="android:id/button1")
    assert_visible("Assigned recipients (1)")
    capture_screen("assigned-per-video.png", "Home per-video assigned chip")
    tap("Assigned recipients (1)")
    until("per-video assigned list", lambda: nodes(snapshot(), "synthetic@example.com", starts=True)
          and nodes(snapshot(), "Edit", attribute=("enabled", "true"))
          and nodes(snapshot(), "Remove", attribute=("enabled", "true"))
          and nodes(snapshot(), "Close", attribute=("enabled", "true")))
    # Close presence asserted above; pages behind the dialog
    # legitimately carry their own labels.
    capture_screen("assigned-dialog.png", "Per-video assigned recipients dialog")
    tap("Edit", button=True)
    until("edit channel choice", lambda: nodes(snapshot(), "WhatsApp"))
    tap("Email")
    old_email, new_email = "synthetic@example.com", "changed@example.com"

    def is_email_field(node):
        return (node.get("package") == package
                and node.get("class", "").endswith("EditText")
                and node.get("content-desc") == "email address"
                and node.get("enabled") == "true")

    def email_field(tree, *, focused=False):
        fields = [n for n in tree.iter("node") if is_email_field(n)]
        if len(fields) != 1 or (focused and fields[0].get("focused") != "true"):
            return None
        return fields[0]

    def exact_edit_text(expected):
        field = email_field(snapshot(), focused=True)
        return field is not None and field.get("text", "") in expected

    stage = "initial-field"
    try:
        until("exact prefilled synthetic recipient", lambda: (
            (field := email_field(snapshot())) is not None
            and field.get("text") == old_email))
        _, fx, fy = find_visible(is_email_field, "edit email field")
        adb("shell", "input", "tap", str(fx), str(fy))
        until("focused original address", lambda: exact_edit_text((old_email,)))
        stage = "clear-field"
        # Native key events replace only the verified synthetic value. Do not
        # rely on Ctrl+A being delivered while the IME and dialog settle.
        adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
        adb("shell", "input", "keyevent", *("KEYCODE_DEL",) * len(old_email))
        until("focused cleared address", lambda: exact_edit_text(("", "email address")))
        stage = "changed-field"
        adb("shell", "input", "text", new_email)
        until("focused changed address", lambda: exact_edit_text((new_email,)))
        stage = "saved-list"
        tap("Save", button=True, resource_id="android:id/button1")
        until("edited recipient shown", lambda: (
            (tree := snapshot()) is not None
            and not any(is_email_field(n) for n in tree.iter("node"))
            and nodes(tree, new_email, starts=True)
            and nodes(tree, "Remove", attribute=("enabled", "true"))
            and not nodes(tree, old_email, starts=True)))
    except (AssertionError, subprocess.SubprocessError, ET.ParseError):
        # This smoke uses only newly seeded synthetic recipients. Report fixed
        # predicates, not a hierarchy or arbitrary input values; preserve failure.
        try:
            tree = snapshot()
            field = email_field(tree, focused=True)
            evidence = {"stage": stage, "dialog": dialog_open(tree),
                        "focused_email": field is not None,
                        "original_field": field is not None and field.get("text") == old_email,
                        "changed_field": field is not None and field.get("text") == new_email,
                        "empty_field": field is not None and field.get("text", "") in ("", "email address"),
                        "original_visible": bool(nodes(tree, old_email, starts=True)),
                        "changed_visible": bool(nodes(tree, new_email, starts=True)),
                        "save": bool(nodes(tree, "Save", attribute=("enabled", "true"))),
                        "remove": bool(nodes(tree, "Remove", attribute=("enabled", "true"))),
                        "close": bool(nodes(tree, "Close", attribute=("enabled", "true")))}
            print("Recipient edit evidence: " + json.dumps(evidence, sort_keys=True), flush=True)
        except (subprocess.SubprocessError, ET.ParseError):
            print("Recipient edit evidence unavailable", flush=True)
        try:
            capture_screen("recipient-edit-failure.png", "synthetic recipient edit failure")
        except (AssertionError, subprocess.SubprocessError):
            print("Recipient edit screenshot unavailable", flush=True)
        raise
    tap("Remove", button=True)
    until("recipient removed while link pending",
          lambda: nodes(snapshot(), "No recipients assigned yet."))
    tap("Close", button=True)
    assert not nodes(snapshot(), "Assigned recipients (1)"), \
        "assigned chip leaves with its last recipient (#222)"
    print("PASS: assigned recipients per video with edit and remove "
          "while link pending; no global button.", flush=True)
    tap("Show only marked")
    assert_visible("1 video · 1 marked")
    assert_visible(VIDEOS[0])
    assert_share_enabled(True)
    assert not nodes(snapshot(), "Show all local videos")
    tap("Show only marked")
    assert_visible("2 videos · 1 marked")
    assert_library(1, package, VIDEOS)
    print("PASS: marked-only filter narrows Recent videos and restores both "
          "without clearing the mark.", flush=True)
    tab_names = ("Home", "Queue", "Settings")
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

    def stable_geometry(name):
        # Scrolling a tall tab page does not move the bottom bar, so the
        # page-content asserts run scroll-aware first and the window and
        # geometry are then checked in the original window.
        until(f"{name} renders in the original window with unchanged bottom-bar geometry",
              lambda: main_window() == initial_window
              and navigation_geometry() == original_nav)

    tap_bottom_tab("Settings")
    scroll_to_page_top()
    assert_visible("App language")
    stable_geometry("Settings")
    tap_bottom_tab("Queue")
    assert_visible("Muse")
    assert_visible("Export queue for Muse")
    assert labels_present("Delivery", "Backlog"), \
        "Queue mode toggle stays above the delivery page"
    stable_geometry("Queue")
    capture_screen("queue.png", "Queue delivery page")
    tap("Backlog", button=True)
    assert_visible("Paste")
    stable_geometry("Backlog toggle")
    pasted = "Chat imported. Choose Find matching videos."
    paste_hint = "Paste text from your chat export"
    assert_visible("No chat imported")
    tap("Paste", button=True)
    until("the paste dialog shows its text field",
          lambda: [node for node in snapshot().iter("node")
                   if node.get("content-desc") == paste_hint
                   and node.get("class", "").endswith("EditText")])
    capture_screen("paste-chat-dialog.png", "Paste chat text dialog")
    # One hint only: the TextInputLayout floating label is the single
    # text node carrying it. The EditText must not also carry the
    # hint, or the two overlap inside the outline.
    assert len(nodes(snapshot(), paste_hint)) == 1, \
        "paste field hint renders once, as the floating label only"
    tap("Close", button=True, resource_id="android:id/button2")
    assert_visible("No chat imported")
    assert not [node for node in snapshot().iter("node")
                if node.get("content-desc") == paste_hint]
    tap("Paste", button=True)
    tap_content_description(paste_hint)
    adb("shell", "input", "text", "12/11/2026,%s12:00%s-%sTest:%sSynthetic%s0500000001")
    until("the synthetic line is in the dialog", lambda: any("Test: Synthetic" in node.get("text", "") for node in snapshot().iter("node")
                 if node.get("class", "").endswith("EditText")))
    tap("Use text", button=True, resource_id="android:id/button1")
    assert_visible(pasted)
    assert not [node for node in snapshot().iter("node")
                if node.get("content-desc") == paste_hint]
    tap("Find matching videos", button=True)
    # Match entries render below the status line, off the first viewport.
    assert_visible("2026-11-12T12:00 | ", starts=True)
    tap_content_description("Date format (chat export): DD/MM/YYYY")
    tap_dialog_item("MM/DD/YYYY  (12/25/2026)")
    assert_visible("Matching options changed. Search again to review current matches.")
    assert not nodes(snapshot(), "2026-11-12T12:00 | ", starts=True), \
        "editing date order invalidates old matches"
    tap("Find matching videos", button=True)
    assert_visible("2026-12-11T12:00 | ", starts=True)
    print("PASS: Backlog keeps the imported text and only presents matches for the current date order.", flush=True)

    # The actual native selector now has separate values and checked radio rows.
    # Exercise a filtered non-first original index, reopen and cancel with the IME,
    # then restore the initial timezone before any later matching/share proofs.
    zone_prefix = "Time zone (chat timestamps): "
    def zone_row():
        seen = [node.get("content-desc", "") for node in snapshot().iter("node")
                if node.get("content-desc", "").startswith(zone_prefix)
                and node.get("enabled") == "true" and node.get("clickable") == "true"]
        return seen[0] if len(seen) == 1 else None
    def search_zone(query):
        def search_field():
            fields = [n for n in snapshot().iter("node")
                      if n.get("class", "").endswith("EditText")
                      and n.get("enabled") == "true"
                      and "Search time zones" in (n.get("text"), n.get("content-desc"), n.get("hint"))]
            boxes = [node_bounds(n) for n in fields]
            return boxes[0] if len(boxes) == 1 and boxes[0] and boxes[0][2] > boxes[0][0] and boxes[0][3] > boxes[0][1] else None
        left, top, right, bottom = until("visible timezone filter field", search_field)
        adb("shell", "input", "tap", str((left + right)//2), str((top + bottom)//2))
        adb("shell", "input", "text", query)
    def checked_zone(name):
        matches = [n for n in dialog_items(snapshot()) if n.get("text") == name]
        return len(matches) == 1 and matches[0].get("checked") == "true"
    scroll_to_page_top()
    original_zone = until("one current timezone row", zone_row)[len(zone_prefix):]
    assert re.fullmatch(r"[A-Za-z0-9_+./-]+", original_zone), "original timezone must be a ZoneId"
    selected_zone, search = ("Europe/Paris", "Paris") if original_zone == "Asia/Tokyo" else ("Asia/Tokyo", "Tokyo")
    capture_screen("backlog-selectors.png", "Backlog independent selector rows")
    tap_content_description(zone_prefix + original_zone)
    search_zone(search)
    until("filtered exact timezone row", lambda: len([n for n in dialog_items(snapshot())
          if n.get("text") == selected_zone and n.get("enabled") == "true" and node_bounds(n)]) == 1)
    capture_screen("backlog-zone-keyboard.png", "Backlog timezone search")
    tap_dialog_item(selected_zone)
    until("selected filtered timezone persisted to row", lambda: zone_row() == zone_prefix + selected_zone)
    tap_content_description(zone_prefix + selected_zone)
    until("reopened timezone is actually checked", lambda: checked_zone(selected_zone))
    search_zone("NoSuchBeatDropZone123")
    until("no-results state while searching", lambda: nodes(snapshot(), "No matching time zones"))
    tap("Close", button=True, resource_id="android:id/button2")
    until("cancel retained selected timezone", lambda: zone_row() == zone_prefix + selected_zone)
    tap_content_description(zone_prefix + selected_zone)
    search_zone(original_zone)
    until("original timezone is offered", lambda: len([n for n in dialog_items(snapshot())
          if n.get("text") == original_zone and n.get("enabled") == "true"]) == 1)
    tap_dialog_item(original_zone)
    until("initial timezone restored", lambda: zone_row() == zone_prefix + original_zone)
    tap("Find matching videos", button=True)
    assert_visible("2026-12-11T12:00 | ", starts=True)
    print("PASS: Backlog searched the original timezone index, reopened checked, cancelled without changes and restored matching semantics.", flush=True)
    tap("Delivery", button=True)
    # Status line at the top of the delivery page, Import in the agent
    # card at its bottom: not one snapshot at any scroll position.
    scroll_to_page_top()
    assert_visible("No deliveries waiting.")
    assert_visible("Muse")
    stable_geometry("Delivery toggle")
    # The Event page keeps its scroll position from the start/stop flow,
    # so bring the top
    # of the page back before the geometry check and assert the start
    # control on screen separately rather than in the same snapshot.
    tap_bottom_tab("Home")
    scroll_to_page_top()
    assert_visible("Ready when they are")
    assert active("MainActivity")
    stable_geometry("Home")
    assert_visible("Event", enabled=True)
    assert_library(1, package, VIDEOS)
    stable_geometry("Home")
    tap_bottom_tab("Settings")
    scroll_to_page_top()
    assert_visible("App language")
    tap_bottom_tab("Home")
    assert_library(1, package, VIDEOS)
    tap(LIBRARY_SHARE, button=True)

    def confirmed_filenames(confirmation, selected):
        # Redesigned share review (#218): horizontal mini-player
        # cards, no numbered list. Summary line + each card name +
        # play marker + Include checkbox present.
        tree = snapshot()
        if not nodes(tree, confirmation, starts=True):
            return False
        for name in selected:
            if not nodes(tree, name):
                return False
            if not [n for n in tree.iter("node")
                    if n.get("content-desc") == f"Play: {name}"]:
                return False
            if not [n for n in tree.iter("node")
                    if n.get("content-desc") == f"Include: {name}"
                    and n.get("checked") == "true"]:
                return False
        return not [n for n in tree.iter("node")
                    if re.match(r"^\d+\. ", n.get("text", ""))]

    until("one-clip confirmation names only the marked video",
          lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    capture_screen("share-review.png", "Share review mini players")
    tap("Close", button=True)
    assert_library(1, package, VIDEOS)
    print("PASS: share review mini-player card, play marker, Include checkbox, no numbered list.", flush=True)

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

    try:
        until("Back returns to BeatDrop",
              lambda: is_foreground(re.escape(package) + r"/(?:[^ ]*\.)?MainActivity\b"))
        assert_share_enabled(True)
    except AssertionError:
        print(f"After Back: chooser still focused = {is_foreground(chooser_component)}", flush=True)
        raise
    # The live app may show a delivery notice in place of its mark count.
    # Confirm the actual carried selection by reopening its one-video dialog.
    tap(LIBRARY_SHARE, button=True)
    until("Back preserved the one-video confirmation", lambda: nodes(snapshot(), CONFIRMATION, starts=True))
    tap("Close", button=True)
    print("PASS: Android Back returned to BeatDrop and the one-video selection was retained.", flush=True)

    adb("shell", "am", "force-stop", package)
    start_library(package)
    assert_library(1, package, VIDEOS)
    tap("Show only marked")
    assert_visible("1 video · 1 marked")
    assert_visible(VIDEOS[0])
    assert_share_enabled(True)
    tap("Show only marked")
    assert_library(1, package, VIDEOS)
    assert not nodes(snapshot(), "Search video names"), \
        "Video-name search was removed in the redesign"
    # Mark and unmark each clip, including the accented filename, through
    # its card checkbox; there is no bulk-mark or search any more.
    tap_mark(VIDEOS[1])
    assert_library(2, package, VIDEOS)
    tap_mark(VIDEOS[0])
    assert_library(1, package, VIDEOS)
    tap_mark(VIDEOS[1])
    assert_library(0, package, VIDEOS)
    assert_share_enabled(False)
    tap("Show only marked")
    assert_visible("No marked videos in this view")
    assert_visible("Show all local videos", enabled=True)
    assert_share_enabled(False)
    tap("Show all local videos", button=True)
    assert_library(0, package, VIDEOS)
    assert not nodes(snapshot(), "No marked videos in this view")
    print("PASS: the empty marked-only view recovered to all videos.", flush=True)
    tap_mark(VIDEOS[0])
    assert_library(1, package, VIDEOS)
    # Marking shows the sticky next action immediately, with the count.
    assert_visible("Choose recipients (1)", enabled=True)
    tap_mark(VIDEOS[1])
    assert_library(2, package, VIDEOS)
    assert_visible("Choose recipients (2)", enabled=True)
    tap("Choose recipients (2)", button=True)
    assert_visible("Send to")
    tap("Close", button=True)
    assert_library(2, package, VIDEOS)
    tap(LIBRARY_SHARE, button=True)
    until("two-clip confirmation names both marked videos", lambda: confirmed_filenames(
        "Share 2 videos?", VIDEOS))
    capture_screen("share-review-two.png", "Share review two mini players")
    # Play marker toggles to pause on the mini player.
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == f"Play: {VIDEOS[1]}",
        "play marker second video", verify=True)
    adb("shell", "input", "tap", str(x), str(y))
    until("play marker becomes pause",
          lambda: [n for n in snapshot().iter("node")
                   if n.get("content-desc") in (
                       f"Pause: {VIDEOS[1]}",
                       f"Replay: {VIDEOS[1]}")])
    # Uncheck Include for the second video: summary drops to one.
    _, x, y = find_visible(
        lambda node: node.get("content-desc") == f"Include: {VIDEOS[1]}",
        "include checkbox second video", verify=True)
    adb("shell", "input", "tap", str(x), str(y))
    until("unchecking Include drops summary to one",
          lambda: nodes(snapshot(), CONFIRMATION, starts=True))
    tap("Close", button=True)
    assert_library(2, package, VIDEOS)
    print("PASS: share review play/pause marker and Include selection before final send.", flush=True)

    clear_message = "Videos are not deleted."
    tap("Clear marks", button=True)
    until("clear marks confirmation", lambda: nodes(snapshot(), clear_message))
    tap("Close", button=True)
    assert_library(2, package, VIDEOS)
    tap("Clear marks", button=True)
    until("clear marks reconfirmation", lambda: nodes(snapshot(), clear_message))
    # Dialog and library both expose a Clear marks button. Tap the dialog's
    # platform-positive button, not the action behind the confirmation.
    tap("Clear marks", button=True, resource_id="android:id/button1")
    assert_library(0, package, VIDEOS)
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
            assert_library(1, package, VIDEOS)
            exercise_receiver(expected_digests[:1])
            tap_mark(VIDEOS[1])
            assert_library(2, package, VIDEOS)
            # Re-mark the first video last, reversing the confirmation order.
            tap_mark(VIDEOS[0])
            assert_library(1, package, VIDEOS)
            tap_mark(VIDEOS[0])
            assert_library(2, package, VIDEOS)
            tap(LIBRARY_SHARE, button=True)
            until("review follows the newly selected attachment order",
                  lambda: confirmed_filenames("Share 2 videos?", VIDEOS[::-1]))
            tap("Close", button=True)
            adb("shell", "am", "force-stop", package)
            start_library(package)
            assert_library(2, package, VIDEOS)
            tap(LIBRARY_SHARE, button=True)
            until("reopened review retains the explicit video order",
                  lambda: confirmed_filenames("Share 2 videos?", VIDEOS[::-1]))
            tap("Close", button=True)
            exercise_receiver(expected_digests[::-1])

            # This is a synthetic label, not a contact or an external destination.
            tap_card(VIDEOS[0], hold=True)
            for label in ("Play", "Send to", "Assigned recipients (0)",
                          "Google Photos link", "Video QR", "Close"):
                assert_visible(label)
            tap("Send to")
            assert_visible("QR")
            capture_screen("send-to-grid.png", "Send to category grid")
            tap("Close", button=True)
            assert_library(2, package, VIDEOS)
            exercise_backlog_deleted_clip(package)
        finally:
            adb("uninstall", "com.alroy.beatdrop.testreceiver")

    # The previous scenarios navigated away and reloaded a persisted set of marks.
    # Rebuild both marks in this screen so this review has a known attachment order.
    assert_library(2, package, VIDEOS)
    tap("Clear marks", button=True)
    until("clear only the synthetic fixture marks", lambda: nodes(snapshot(), clear_message))
    tap("Clear marks", button=True, resource_id="android:id/button1")
    assert_library(0, package, VIDEOS)
    for index, filename in enumerate(reversed(VIDEOS), start=1):
        tap_mark(filename)
        assert_library(index, package, VIDEOS)

    # Delete only the known synthetic fixture while its current review is open.
    tap(LIBRARY_SHARE, button=True)
    until("review is open before removing a marked fixture", lambda: confirmed_filenames(
        "Share 2 videos?", VIDEOS[::-1]))
    fixture = "/storage/emulated/0/Movies/" + VIDEOS[1]
    adb("shell", "rm", "--", fixture)
    adb("shell", "content", "call", "--uri", "content://media/",
        "--method", "scan_file", "--arg", fixture)
    query = ('content query --uri content://media/external/video/media '
             '--projection _id:_display_name --where "_display_name=\'' + VIDEOS[1] + '\'"')
    until("removed synthetic video is no longer indexed", lambda: "No result found" in adb("shell", query))
    tap("Share video", button=True)
    action = "Clear unavailable marks"
    unavailable_status = "1 video · 1 marked · 1 not on this phone"
    assert_visible(unavailable_status)
    assert_visible(action)
    assert_share_enabled(False)
    assert not input_focus_matches(r"/[^ ]*ChooserActivity[A-Za-z]*\b"), \
        "failed readability must not open a chooser"
    # The marked-only filter must not hide why Share is disabled or the
    # recovery action for the now-missing marked fixture.
    tap("Show only marked")
    assert_visible(unavailable_status)
    assert_visible(VIDEOS[0])
    assert not nodes(snapshot(), "No marked videos in this view")
    assert_visible(action)
    assert_share_enabled(False)
    tap("Show only marked")
    assert_visible(VIDEOS[0])
    assert_visible(action)
    # Revoking access must never convert unknown files into removable marks.
    permission = "android.permission.READ_MEDIA_VIDEO"
    adb("shell", "pm", "revoke", package, permission)
    try:
        adb("shell", "am", "force-stop", package)
        start_library(package)

        scroll_to_page_top()
        assert_visible("Ready when they are")
        assert_visible("Recent videos")
        assert_visible("Allow video access", enabled=True)
        assert_share_enabled(False)
        assert not nodes(snapshot(), action), \
            "access recovery shows no selective clear action"
    finally:
        adb("shell", "pm", "grant", package, permission)
    adb("shell", "am", "force-stop", package)
    start_library(package)
    assert_visible(action)
    tap(action, button=True)
    tap("Close", button=True)
    assert_visible(action)
    tap(action, button=True)
    tap(action, button=True, resource_id="android:id/button1")
    assert_library(1, package, VIDEOS[:1])
    tap(LIBRARY_SHARE, button=True)
    until("only the still-available fixture is ready to share",
          lambda: confirmed_filenames(CONFIRMATION, VIDEOS[:1]))
    tap("Close", button=True)
    print("PASS: clearing unavailable marks preserves available selections.", flush=True)
    exercise_language_and_appearance(package)
    # Both permissions granted: Setup readiness lines for review
    # (#215), captured last so the grant/restart cannot disturb any
    # earlier assertion. Video access is already granted again.
    adb("shell", "pm", "grant", package,
        "android.permission.POST_NOTIFICATIONS")
    adb("shell", "am", "force-stop", package)
    start_library(package)
    tap_bottom_tab("Settings")
    assert_visible("Ready to record")
    assert_visible("Setup")
    ready_lines = [node for node in snapshot().iter("node")
                   if node.get("text") == "Ready to record"]
    assert len(ready_lines) == 1, \
        f"'Ready to record' shown {len(ready_lines)} times, want once"
    capture_screen("setup-ready.png", "Setup card ready")
    # Restore the missing-permission state the later proof phases
    # in this emulator job were written against.
    adb("shell", "pm", "revoke", package,
        "android.permission.POST_NOTIFICATIONS")

    print("PASS: real MediaStore clips, one mark, confirmation, cancel, Android Sharesheet, "
          "Back, and mark persistence before receiver verification.")


if __name__ == "__main__":
    main()
