"""Read a verified BeatDrop candidate archive without extracting its paths."""

import hashlib
import io
from pathlib import Path
import re
from zipfile import ZipFile

APK = "BeatDrop-candidate.apk"
SUMS = "SHA256SUMS"
MAX_APK = 64 * 1024 * 1024
MAX_ARCHIVE = 80 * 1024 * 1024


def verified_archive_apk(archive, expected_archive_sha256):
    """Return (APK bytes, APK digest); this does not verify the APK certificate."""
    if re.fullmatch(r"[a-f0-9]{64}", expected_archive_sha256) is None:
        raise ValueError("Invalid expected archive digest")
    with Path(archive).open("rb") as stream:
        blob = stream.read(MAX_ARCHIVE + 1)
    if not 1 <= len(blob) <= MAX_ARCHIVE:
        raise ValueError("Invalid archive size")
    if hashlib.sha256(blob).hexdigest() != expected_archive_sha256:
        raise ValueError("Archive digest mismatch")
    with ZipFile(io.BytesIO(blob)) as candidate:
        entries = candidate.infolist()
        if len(entries) != 2 or {entry.filename for entry in entries} != {APK, SUMS}:
            raise ValueError("Unexpected or duplicate archive entry")
        if not (1 <= candidate.getinfo(APK).file_size <= MAX_APK
                and 1 <= candidate.getinfo(SUMS).file_size <= 128):
            raise ValueError("Invalid archive member size")
        with candidate.open(APK) as apk_stream, candidate.open(SUMS) as sums_stream:
            apk = apk_stream.read(MAX_APK + 1)
            sums = sums_stream.read(129)
    match = re.fullmatch(rb"([a-f0-9]{64})  BeatDrop-candidate[.]apk\n", sums)
    if len(apk) > MAX_APK or match is None or hashlib.sha256(apk).hexdigest().encode() != match.group(1):
        raise ValueError("APK digest does not match its manifest")
    return apk, match.group(1).decode("ascii")
