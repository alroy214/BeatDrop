#!/usr/bin/env python3
"""Ensure pending-link statuses share one translated canonical label."""
import pathlib
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent

CANONICAL = {
    "values": "Link pending",
    "values-es": "Enlace pendiente",
    "values-iw": "הקישור ממתין",
}
PENDING_STATUS_KEYS = (
    "queue_pending_link",
    "clip_link_pending",
    "video_ready_pending",
    "delivery_link_pending_drive",
    "video_ready_pending_drive",
)


def strings(path):
    return {
        element.get("name"): element.text or ""
        for element in ET.parse(path).getroot().findall("string")
    }


def main():
    for locale, canonical in CANONICAL.items():
        path = ROOT / "app/src/main/res" / locale / "strings.xml"
        values = strings(path)
        assert values["link_pending_label"] == canonical, (locale, values.get("link_pending_label"))
        assert "queue_instagram_pending" not in values
        for key in PENDING_STATUS_KEYS:
            if key in values:
                assert values[key].startswith(canonical), (locale, key, values[key])
        content = path.read_text()
        assert "Awaiting link" not in content
        assert "Esperando enlace" not in content
        assert "ממתין לקישור" not in content

    queue = (ROOT / "app/src/main/java/com/alroy/beatdrop/QueueTab.java").read_text()
    assert "R.string.link_pending_label" in queue
    assert "R.string.queue_instagram_pending" not in queue
    print("link_status_wording_test OK")


if __name__ == "__main__":
    main()
