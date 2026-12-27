#!/usr/bin/env python3
import importlib.util
import pathlib

spec = importlib.util.spec_from_file_location(
    "muse_queue_check",
    pathlib.Path(__file__).resolve().parent.parent / "scripts" / "muse-queue-check.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

rows = [
    {"id": "a", "state": "READY", "channel": "INSTAGRAM",
     "identifier": "dancer.one", "link": "https://drive.google.com/file/d/X/view",
     "driveFileId": "X"},
    {"id": "b", "state": "READY", "channel": "WHATSAPP_DRAFT",
     "identifier": "+972500000000", "link": "https://drive.google.com/file/d/X/view",
     "driveFileId": "X"},
    {"id": "c", "state": "READY", "channel": "EMAIL",
     "identifier": "dancer@example.com", "link": "https://photos.app.goo.gl/Y",
     "driveFileId": None},
    {"id": "d", "state": "PENDING_LINK", "channel": "EMAIL",
     "identifier": "later@example.com", "link": None, "driveFileId": None},
]
result = module.check(rows)
assert [r["id"] for r in result["ready"]] == ["a", "b"], result
assert result["ready"][0]["action"] == "await_owner_approval"
assert result["ready"][1]["action"] == "whatsapp_draft_for_owner"
assert [r["id"] for r in result["review"]] == ["c"], result
assert result["statusFile"]["results"] == [
    {"id": "c", "outcome": "review_required"}]
print("muse_queue_check_test OK")
