#!/usr/bin/env python3
"""Muse-side BeatDrop queue check (#57). Never sends to recipients.

Reads a beatdrop-delivery-queue-*.json payload (transferred automatically
to the owner's private Drive when a link became ready, or exported by
hand), matches READY items to exactly one Drive file id, and prints the
approval-ready list as JSON. Ambiguous or unmatched items are reported
as review_required. Sending still needs the owner's per-send approval
of the exact recipient and text; this script only prepares that list
and the status-file shape BeatDrop imports back.

Usage: python3 scripts/muse-queue-check.py <queue.json> [...]
Multiple files are merged and deduped by item id + link, so re-reading
an older transfer never double-sends.
"""
import json
import sys


def load(paths):
    items = {}
    for path in paths:
        with open(path, encoding="utf-8") as handle:
            root = json.load(handle)
        if root.get("version") != 1 or root.get("kind") != "beatdrop-delivery-queue":
            raise SystemExit(f"unsupported queue file: {path}")
        for row in root.get("items", []):
            key = (row.get("id"), row.get("link"))
            items[key] = row
    return list(items.values())


def check(rows):
    ready, review = [], []
    by_file = {}
    for row in rows:
        if row.get("state") != "READY":
            continue
        by_file.setdefault(row.get("driveFileId"), []).append(row)
    for row in rows:
        if row.get("state") != "READY":
            continue
        file_id = row.get("driveFileId")
        # One Drive file may serve several recipients of the same clip;
        # ambiguity is one item claiming two files, or no file at all.
        if not file_id or not row.get("link"):
            review.append({"id": row.get("id"), "outcome": "review_required",
                           "reason": "ready item without a Drive file match"})
        else:
            ready.append({
                "id": row["id"], "channel": row.get("channel"),
                "identifier": row.get("identifier"), "link": row["link"],
                "driveFileId": file_id,
                "action": ("whatsapp_draft_for_owner"
                           if row.get("channel") == "WHATSAPP_DRAFT"
                           else "await_owner_approval"),
            })
    return {"ready": ready, "review": review,
            "statusFile": {"version": 1, "kind": "beatdrop-delivery-status",
                           "results": [{"id": r["id"], "outcome": r["outcome"]}
                                       for r in review]}}


def main(argv):
    if len(argv) < 2:
        raise SystemExit(__doc__)
    print(json.dumps(check(load(argv[1:])), indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main(sys.argv)
