#!/usr/bin/env python3
"""WCAG contrast gate for every selectable BeatDrop theme, light and dark.

Resolves style inheritance in values/styles.xml and values-night/styles.xml
and requires >= 4.5:1 for every text/background pair the UI actually uses,
including outlined-button text (colorPrimary) on the hero card
(colorPrimaryContainer) and on cards (colorSurfaceContainerLow).
"""
import pathlib
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
THEMES = ["Theme.BeatDrop", "Theme.BeatDrop.Blue", "Theme.BeatDrop.Green",
          "Theme.BeatDrop.Rose", "Theme.BeatDrop.Orange"]
# (text role, background role)
PAIRS = [
    ("colorOnPrimary", "colorPrimary"),
    ("colorOnPrimaryContainer", "colorPrimaryContainer"),
    ("colorPrimary", "colorPrimaryContainer"),   # outlined hero buttons
    ("colorPrimary", "colorSurface"),
    ("colorPrimary", "colorSurfaceContainerLow"),  # outlined buttons on cards
    ("colorOnSecondary", "colorSecondary"),
    ("colorOnSecondaryContainer", "colorSecondaryContainer"),
    ("colorSecondary", "colorSurface"),
    ("colorOnSurface", "colorSurface"),
    ("colorOnSurface", "colorSurfaceContainerLow"),
    ("colorOnSurfaceVariant", "colorSurfaceVariant"),
    ("colorOnSurfaceVariant", "colorSurface"),
    ("colorOnSurfaceVariant", "colorSurfaceContainerHighest"),  # chips
    ("colorOnSurfaceVariant", "colorSecondaryContainer"),  # ready status chips
    ("colorOnBackground", "android:colorBackground"),
    ("colorOnError", "colorError"),
    ("colorOnErrorContainer", "colorErrorContainer"),
]


def styles(path):
    out = {}
    for style in ET.parse(path).getroot().iter("style"):
        out[style.get("name")] = (
            style.get("parent"),
            {item.get("name"): item.text.strip()
             for item in style.iter("item") if item.text},
        )
    return out


def resolve(all_styles, name):
    parent, items = all_styles[name]
    merged = resolve(all_styles, parent) if parent in all_styles else {}
    merged.update(items)
    return merged


def luminance(hex_color):
    value = hex_color.lstrip("#")
    channels = [int(value[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
              for c in channels]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def contrast(a, b):
    high, low = sorted((luminance(a), luminance(b)), reverse=True)
    return (high + 0.05) / (low + 0.05)


def main():
    failures = []
    for mode, rel in (("light", "app/src/main/res/values/styles.xml"),
                      ("dark", "app/src/main/res/values-night/styles.xml")):
        all_styles = styles(ROOT / rel)
        for theme in THEMES:
            roles = resolve(all_styles, theme)
            ratios = []
            for text, background in PAIRS:
                if text not in roles or background not in roles:
                    failures.append(f"{mode} {theme}: missing {text}/{background}")
                    continue
                ratio = contrast(roles[text], roles[background])
                ratios.append(ratio)
                if ratio < 4.5:
                    failures.append(
                        f"{mode} {theme}: {text} {roles[text]} on "
                        f"{background} {roles[background]} = {ratio:.2f}:1 (< 4.5)")
            if ratios:
                print(f"{mode:5} {theme:22} min {min(ratios):.2f}:1  "
                      f"onPrimary/primary {contrast(roles['colorOnPrimary'], roles['colorPrimary']):.2f}  "
                      f"primary/primaryContainer "
                      f"{contrast(roles['colorPrimary'], roles['colorPrimaryContainer']):.2f}  "
                      f"onPrimaryContainer/primaryContainer "
                      f"{contrast(roles['colorOnPrimaryContainer'], roles['colorPrimaryContainer']):.2f}")
    if failures:
        raise SystemExit("theme contrast failures:\n" + "\n".join(failures))
    print("all theme text pairs >= 4.5:1")


if __name__ == "__main__":
    main()
