#!/usr/bin/env python3
"""Guard shared semantic typography roles and Queue token usage."""
import pathlib
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent


def styles(path):
    result = {}
    for element in ET.parse(path).getroot().iter("style"):
        result[element.get("name")] = (
            element.get("parent"),
            {item.get("name"): item.text.strip()
             for item in element.findall("item") if item.text},
        )
    return result


def main():
    style_path = ROOT / "app/src/main/res/values/styles.xml"
    all_styles = styles(style_path)
    roles = {
        "TextAppearance.BeatDrop.PageTitle": "TextAppearance.Material3.TitleLarge",
        "TextAppearance.BeatDrop.Body": "TextAppearance.Material3.BodyMedium",
        "TextAppearance.BeatDrop.Caption": "TextAppearance.Material3.BodySmall",
        "TextAppearance.BeatDrop.StatusLabel": "TextAppearance.Material3.LabelMedium",
        "TextAppearance.BeatDrop.Button": "TextAppearance.Material3.LabelLarge",
        "TextAppearance.BeatDrop.BottomTab": "TextAppearance.Material3.LabelMedium",
    }
    for name, parent in roles.items():
        assert all_styles[name][0] == parent, (name, all_styles[name])
    assert all_styles["TextAppearance.BeatDrop.PageTitle"][1]["android:textStyle"] == "bold"
    assert all_styles["TextAppearance.BeatDrop.RowTitle"] == \
        all_styles["TextAppearance.BeatDrop.SectionTitle"]

    widget_roles = {
        "Widget.BeatDrop.TextView": "@style/TextAppearance.BeatDrop.Body",
        "Widget.BeatDrop.Button": "@style/TextAppearance.BeatDrop.Button",
        "Widget.BeatDrop.Button.Outlined": "@style/TextAppearance.BeatDrop.Button",
    }
    for name, text_appearance in widget_roles.items():
        assert all_styles[name][1]["android:textAppearance"] == text_appearance

    expected_widgets = {
        "android:textViewStyle": "@style/Widget.BeatDrop.TextView",
        "materialButtonStyle": "@style/Widget.BeatDrop.Button",
        "materialButtonOutlinedStyle": "@style/Widget.BeatDrop.Button.Outlined",
    }
    for path in (style_path, ROOT / "app/src/main/res/values-night/styles.xml"):
        theme_styles = styles(path)
        attrs = theme_styles["Theme.BeatDrop"][1]
        for attr, expected in expected_widgets.items():
            assert attrs.get(attr) == expected, (path, attr, attrs.get(attr))

    assert "TextAppearance.BeatDrop.CompactButton" not in all_styles
    assert "Widget.BeatDrop.CheckBox" not in all_styles
    material_ui = (ROOT / "app/src/main/java/com/alroy/beatdrop/MaterialUi.java").read_text()
    queue_tab = (ROOT / "app/src/main/java/com/alroy/beatdrop/QueueTab.java").read_text()
    assert "R.style.TextAppearance_BeatDrop_StatusLabel" in material_ui
    assert "MaterialUi.statusLabel(subtitle)" in queue_tab
    assert "statusLabel(view);" in material_ui
    queue_row = queue_tab[
        queue_tab.index("private View queueRow"):
        queue_tab.index("private int channelIcon")
    ]
    assert "card.setMinimumHeight(MaterialUi.dp(c, ROW_MIN_HEIGHT_DP));" in queue_row
    assert "ROW_ICON_SIZE_DP = 24" in queue_tab
    assert "body.setPaddingRelative(pad, pad, pad, pad);" in queue_row
    assert "subtitle.setText(getString(R.string.queue_row_title," in queue_row
    assert queue_row.index("text.addView(title)") < queue_row.index("text.addView(subtitle")
    assert "subtitle.setMaxLines(2);" in queue_row
    assert "subtitle.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);" in queue_row
    assert "subtitleParams.setMarginStart" not in queue_row
    assert "startInset = rtl ? bars.right : bars.left;" in queue_tab
    assert "endInset = rtl ? bars.left : bars.right;" in queue_tab
    main_activity = (ROOT / "app/src/main/java/com/alroy/beatdrop/MainActivity.java").read_text()
    backlog = (ROOT / "app/src/main/java/com/alroy/beatdrop/BacklogTab.java").read_text()
    for name in ("markedOnly", "eventOnlyCheck", "mark", "include"):
        assert "MaterialUi.body(" + name + ");" in main_activity
    assert "MaterialUi.body(dayFirst);" in backlog
    for source in (ROOT / "app/src/main/java").rglob("*.java"):
        content = source.read_text()
        assert "setLineSpacing(" not in content, source
        if source.name != "MaterialUi.java":
            assert ".setTextAppearance(" not in content, source
    layout = ET.parse(ROOT / "app/src/main/res/layout/event_widget.xml").getroot()
    for element in layout.iter():
        appearance = element.get("{http://schemas.android.com/apk/res/android}textAppearance")
        if appearance:
            assert appearance.startswith("@style/TextAppearance.BeatDrop."), appearance
    print("ui_typography_contract_test OK")


if __name__ == "__main__":
    main()
