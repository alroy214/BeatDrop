"""Require both app languages to stay synced with resources and format arguments."""
from collections import Counter
from pathlib import Path
import re
from xml.etree import ElementTree

REPO = Path(__file__).resolve().parent.parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
PATTERN = re.compile(r"%(?:[0-9]+\$)?[a-zA-Z]")


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def resources(root):
    result = {}
    for node in root:
        key = (node.tag, node.get("name"))
        require(key not in result, f"Duplicate resource: {key}")
        result[key] = node
    return result


def formats(value):
    return Counter(PATTERN.findall(value or ""))


def check(default, locale, label):
    require(set(default) == set(locale), f"{label}: missing {set(default) - set(locale)}; "
            f"unexpected {set(locale) - set(default)}")
    for key, source in default.items():
        target = locale[key]
        if source.tag == "plurals":
            english = {n.get("quantity"): formats(n.text) for n in source}
            localized = {n.get("quantity"): formats(n.text) for n in target}
            require(all(q in localized for q in ("one", "other")), f"{label} {key}: missing plurals")
            require(all(formats_ == english.get(q, english["other"])
                        for q, formats_ in localized.items()), f"{label} {key}: changed plural formats")
        elif source.tag == "string-array":
            require(len(source) == len(target), f"{label} {key}: changed option count")
        else:
            require(formats(source.text) == formats(target.text), f"{label} {key}: changed formats")


def main():
    res = REPO / "app/src/main/res"
    config = ElementTree.parse(res / "xml/app_locales.xml").getroot()
    require([n.get(ANDROID + "name") for n in config] == ["en", "he", "es"],
            "Android picker options must match app language choices")
    expected = {key: node for key, node in resources(
        ElementTree.parse(res / "values/strings.xml").getroot()).items()
        if node.get("translatable", "true") != "false"}
    for qualifier in ("values-iw", "values-es"):
        check(expected, resources(ElementTree.parse(res / qualifier / "strings.xml").getroot()), qualifier)
    print(f"PASS: {len(expected)} resources in each language; preserves option counts and format arguments.")


if __name__ == "__main__":
    main()
