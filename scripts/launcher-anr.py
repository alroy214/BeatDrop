#!/usr/bin/env python3
"""Detect the exact Pixel Launcher ANR dialog in a UIAutomator dump.

Prints the center point of the dialog's "Close app" button as "x y" and
exits 0 only when the dump contains exactly one system ANR dialog for
Pixel Launcher. Any other content exits 1, so callers never tap through
an unrelated dialog. Two exact dialog shapes are accepted, both seen on
the CI emulator:

- title + android:id/aerr_close "Close app" (app-error dialog variant)
- title + android:id/button1 "Close app" + android:id/button3 "Wait"
  (the shape in the failed main run 50205978771)
"""
import re
import sys
import xml.etree.ElementTree as ET


def system_nodes(nodes, resource_id, label):
    return [node for node in nodes if node.get("package") == "android"
            and node.get("resource-id") == resource_id
            and node.get("text") == label]


def close_point(nodes):
    title = system_nodes(nodes, "android:id/alertTitle",
                         "Pixel Launcher isn't responding")
    if len(title) != 1:
        return None
    close = system_nodes(nodes, "android:id/aerr_close", "Close app")
    if not close:
        close = system_nodes(nodes, "android:id/button1", "Close app")
        wait = system_nodes(nodes, "android:id/button3", "Wait")
        if len(wait) != 1:
            return None
    if len(close) != 1 or close[0].get("clickable") != "true":
        return None
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",
                          close[0].get("bounds", ""))
    if not bounds:
        return None
    x1, y1, x2, y2 = map(int, bounds.groups())
    if not (0 <= x1 < x2 <= 10000 and 0 <= y1 < y2 <= 10000):
        return None
    return (x1 + x2) // 2, (y1 + y2) // 2


def main(argv):
    try:
        nodes = list(ET.parse(argv[1]).iter("node"))
    except (ET.ParseError, OSError, IndexError):
        return 1
    point = close_point(nodes)
    if point is None:
        return 1
    print(point[0], point[1])
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
