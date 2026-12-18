"""Check the final Android manifest without depending on artifact signing or OAuth."""
import re
import sys


def elements(lines, kind):
    block = None
    depth = 0
    for raw in lines:
        value = raw.lstrip()
        indent = len(raw) - len(value)
        if block is not None and indent <= depth:
            yield block
            block = None
        if re.match(r"E: " + kind + r"(?:\s|$)", value):
            block = []
            depth = indent
        elif block is not None and indent == depth + 2 and value.startswith("A: "):
            block.append(value)
    if block is not None:
        yield block


def main():
    expected = sys.argv[1] == "true"
    lines = sys.stdin.read().splitlines()
    if not any(re.match(r"\s*E: manifest\s", line) for line in lines):
        raise SystemExit("No Android manifest found")
    activity = [
        attrs for attrs in elements(lines, "activity")
        if any(re.match(r'A: android:name\([^)]*\)="(?:com\.alroy\.beatdrop)?\.DriveDeliveryActivity"', attr) for attr in attrs)
    ]
    has_internet = any(
        re.match(r'A: android:name\([^)]*\)="android\.permission\.INTERNET"', attr)
        for attrs in elements(lines, "uses-permission") for attr in attrs
    )
    if expected:
        if len(activity) != 1 or not has_internet:
            raise SystemExit("Drive Preview must include its activity and INTERNET")
        if not any(re.match(r"A: android:exported\([^)]*\)=\(type 0x12\)0x0(?:\s|$)", attr) for attr in activity[0]):
            raise SystemExit("Drive activity must be explicitly non-exported")
    elif activity or has_internet:
        raise SystemExit("Default build unexpectedly includes Drive or INTERNET")


if __name__ == "__main__":
    main()
