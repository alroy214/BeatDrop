#!/usr/bin/env python3
"""Offline decisions for the disposable Xposed Settings fixture. Never sends input."""
import re
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGES = {"com.alroy.beatdrop", "com.alroy.beatdrop.preview"}


def bounds(node):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not match:
        return None
    l, t, r, b = map(int, match.groups())
    return (l, t, r, b) if l < r and t < b else None


def inside(box, outer):
    return box is not None and outer[0] <= box[0] < box[2] <= outer[2] and outer[1] <= box[1] < box[3] <= outer[3]


def own_focus(focus, package, modal=False):
    component = {package + "/com.alroy.beatdrop.SettingsActivity", package + "/.SettingsActivity"}
    current = re.findall(r"^\s*mCurrentFocus\s*=\s*Window\{[^}\n]*?\bu\d+\s+([^}\s]+)", focus, re.M)
    if len(current) != 1:
        return False
    if current[0] in component:
        return True
    focused = re.findall(r"^\s*mFocusedApp\s*=\s*ActivityRecord\{[^}\n]*?\bu\d+\s+([^}\s]+)", focus, re.M)
    return modal and current == [package] and len(focused) == 1 and focused[0] in component


def decide(xml, focus, package, width, height, previous="-"):
    if package not in PACKAGES or not (0 < width <= 8192 and 0 < height <= 8192) or len(xml) > 2_000_000:
        return "blocked input"
    try:
        root = ET.fromstring(xml)
    except (ET.ParseError, ValueError):
        return "blocked malformed"
    top = list(root)
    if root.tag != "hierarchy" or len(top) != 1 or top[0].tag != "node":
        return "blocked hierarchy"
    nodes = list(root.iter("node"))
    if any(n.get("package") != package for n in nodes):
        return "blocked foreign-package"
    screen = (0, 0, width, height)
    outer = bounds(top[0])
    if not inside(outer, screen):
        return "blocked root-bounds"
    visible = [n for n in nodes if inside(bounds(n), outer) and n.get("enabled") == "true"]
    parents = {child: parent for parent in root.iter() for child in parent}

    def labelled(label):
        return [n for n in visible if n.get("text") == label or n.get("content-desc") == label]

    def button(label):
        hits = labelled(label)
        if len(hits) != 1:
            return None
        node = hits[0]
        # Observed Compose text label is not itself clickable; its immediate
        # parent is the enabled button. Do not climb to an arbitrary card.
        if node.get("clickable") != "true":
            node = parents.get(node)
        if node is None or node.get("package") != package or node.get("clickable") != "true" or node.get("enabled") != "true":
            return None
        box = bounds(node)
        return (node, box) if inside(box, outer) and inside(bounds(hits[0]), box) else None

    modal_markers = ("Hue and saturation color field", "Preset colors", "Apply color")
    if any(labelled(label) for label in modal_markers):
        # Exact real dialog from #721 disabled-phase XML. A partial, duplicate,
        # differently titled, disabled or foreign dialog grants no action.
        if not own_focus(focus, package, modal=True) or any(len(labelled(label)) != 1 for label in ("Text color", *modal_markers)):
            return "blocked modal-identity"
        cancel, apply = button("Cancel"), button("Apply color")
        if cancel is None or apply is None or parents.get(cancel[0]) is not parents.get(apply[0]):
            return "blocked modal-buttons"
        cancel, apply = cancel[1], apply[1]
        if not (cancel[2] <= apply[0] or apply[2] <= cancel[0]):
            return "blocked modal-overlap"
        if min(cancel[3], apply[3]) <= max(cancel[1], apply[1]):
            return "blocked modal-row"
        return f"cancel {(cancel[0]+cancel[2])//2} {(cancel[1]+cancel[3])//2}"

    if not own_focus(focus, package):
        return "blocked settings-focus"
    # SettingsTab's actual native outer ScrollView fills the Settings activity;
    # a narrow color/picker dialog has a different hierarchy/viewport.
    if (outer[2] - outer[0]) * 10 < width * 9:
        return "blocked window-width"
    viewports = []
    for node in visible:
        if node.get("class") != "android.widget.ScrollView":
            continue
        l, t, r, b = bounds(node)
        if (r-l)*10 >= (outer[2]-outer[0])*9 and (b-t)*2 >= outer[3]-outer[1]:
            viewports.append(node)
    if len(viewports) != 1:
        return "blocked settings-viewport"
    viewport = viewports[0]
    l, t, r, b = bounds(viewport)
    key = ":".join(map(str, (l, t, r, b)))
    if previous == "-":
        if not any(labelled(label) for label in ("Settings", "App language", "Setup")):
            return "blocked settings-entry"
    elif previous != key:
        return "blocked viewport-changed"
    y1, y2 = t + (b-t)*72//100, t + (b-t)*32//100
    if viewport.get("scrollable") != "true" or y1 <= y2:
        return f"settings {key} -1 0 0"
    # Start and end in the same narrow blank edge inside the outer viewport.
    # Avoid the entire gesture track intersecting any actionable native or
    # Compose control, even when it has no visible text.
    interactive = []
    for node in nodes:
        if node is viewport:
            continue
        if any(node.get(attr) == "true" for attr in ("clickable", "long-clickable", "checkable")) or node.get("class") in ("android.widget.EditText", "android.widget.SeekBar", "android.widget.Button"):
            box = bounds(node)
            if box is not None:
                interactive.append(box)
    margin = max(4, min(12, (r-l)//40))
    for x in (l+margin, r-margin):
        if not any(a <= x <= c and d >= y2 and e <= y1 for a, e, c, d in interactive):
            return f"settings {key} {x} {y1} {y2}"
    return f"settings {key} -1 0 0"


class DecisionTests(unittest.TestCase):
    pkg = "com.alroy.beatdrop.preview"
    focus = "mCurrentFocus=Window{123 u0 com.alroy.beatdrop.preview/com.alroy.beatdrop.SettingsActivity}"

    def node(self, text="", desc="", rect="[160,378][1120,2562]", cls="android.view.View", clickable=False, enabled=True, scrollable=False):
        return ET.Element("node", {"package": self.pkg, "class": cls, "text": text, "content-desc": desc, "bounds": rect, "clickable": str(clickable).lower(), "enabled": str(enabled).lower(), "scrollable": str(scrollable).lower()})

    def modal(self):
        root = ET.Element("hierarchy")
        panel = self.node()
        root.append(panel)
        for label in ("Text color", "Preset colors"):
            panel.append(self.node(text=label, rect="[232,450][550,546]"))
        panel.append(self.node(desc="Hue and saturation color field", rect="[232,594][688,600]"))
        for label, rect, label_rect in (("Cancel", "[530,2346][734,2490]", "[566,2388][698,2448]"), ("Apply color", "[758,2346][1048,2490]", "[794,2388][1012,2448]")):
            button = self.node(rect=rect, clickable=True)
            button.append(self.node(text=label, rect=label_rect, cls="android.widget.TextView"))
            panel.append(button)
        return root, panel

    def settings(self, label="App language"):
        root = ET.Element("hierarchy")
        parent = self.node(rect="[0,0][1280,2940]")
        root.append(parent)
        scroll = self.node(rect="[0,0][1280,2800]", cls="android.widget.ScrollView", scrollable=True)
        parent.append(scroll)
        if label:
            scroll.append(self.node(text=label, rect="[48,110][500,180]"))
        scroll.append(self.node(text="Text color", rect="[48,800][1232,1600]", clickable=True))
        return root, scroll

    def decision(self, root, focus=None, previous="-"):
        return decide(ET.tostring(root), self.focus if focus is None else focus, self.pkg, 1280, 2940, previous)

    def test_actual_modal_cancel_only(self):
        root, _ = self.modal()
        self.assertEqual(self.decision(root), "cancel 632 2418")
        modal_focus = "mCurrentFocus=Window{123 u0 " + self.pkg + "}\n"
        modal_focus += "mFocusedApp=ActivityRecord{456 u0 " + self.pkg + "/.SettingsActivity t1}"
        self.assertEqual(self.decision(root, modal_focus), "cancel 632 2418")
        self.assertEqual(self.decision(root, modal_focus.replace("SettingsActivity", "MainActivity")), "blocked modal-identity")

    def test_modal_focus_and_foreign_fail(self):
        root, _ = self.modal()
        self.assertEqual(self.decision(root, self.focus.replace(self.pkg, "com.fake")), "blocked modal-identity")
        next(iter(root.iter("node"))).set("package", "com.fake")
        self.assertEqual(self.decision(root), "blocked foreign-package")

    def test_ambiguous_or_disabled_cancel_fails(self):
        root, panel = self.modal()
        panel.append(self.node(text="Cancel", rect="[566,2388][698,2448]"))
        self.assertEqual(self.decision(root), "blocked modal-buttons")
        root, panel = self.modal()
        panel[-2].set("enabled", "false")
        self.assertEqual(self.decision(root), "blocked modal-buttons")

    def test_partial_or_wrong_modal_never_swipes(self):
        root, panel = self.modal()
        panel[0].set("text", "Background color")
        self.assertEqual(self.decision(root), "blocked modal-identity")
        root, panel = self.modal()
        panel.remove(panel[-1])
        self.assertEqual(self.decision(root), "blocked modal-identity")

    def test_blank_edge_not_color_control(self):
        root, scroll = self.settings()
        self.assertEqual(self.decision(root), "settings 0:0:1280:2800 12 2016 896")
        scroll.append(self.node(rect="[0,800][24,2500]", clickable=True))
        self.assertEqual(self.decision(root), "settings 0:0:1280:2800 1268 2016 896")
        scroll.append(self.node(rect="[1250,800][1280,2500]", clickable=True))
        self.assertEqual(self.decision(root), "settings 0:0:1280:2800 -1 0 0")

    def test_settings_identity_and_viewport_continuity(self):
        root, scroll = self.settings(label="")
        self.assertEqual(self.decision(root), "blocked settings-entry")
        self.assertEqual(self.decision(root, previous="0:0:1280:2800"), "settings 0:0:1280:2800 12 2016 896")
        self.assertEqual(self.decision(root, previous="0:0:1280:2700"), "blocked viewport-changed")
        self.assertEqual(self.decision(root, self.focus.replace("SettingsActivity", "MainActivity")), "blocked settings-focus")
        root, scroll = self.settings()
        scroll.set("bounds", "[100,0][1180,2800]")
        self.assertEqual(self.decision(root), "blocked settings-viewport")

    def test_malformed_xml_and_unknown_dialog_are_blocked(self):
        self.assertEqual(decide(b"<invalid", self.focus, self.pkg, 1280, 2940), "blocked malformed")
        root = ET.Element("hierarchy")
        root.append(self.node(text="Another dialog"))
        self.assertEqual(self.decision(root), "blocked window-width")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        unittest.main(argv=[sys.argv[0]])
    elif len(sys.argv) == 7:
        package, width, height, previous, xml_file, focus_file = sys.argv[1:]
        try:
            print(decide(Path(xml_file).read_bytes(), Path(focus_file).read_text(), package, int(width), int(height), previous))
        except (OSError, ValueError):
            print("blocked input-file")
    else:
        raise SystemExit(2)
