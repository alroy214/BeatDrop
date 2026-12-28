#!/usr/bin/env python3
"""Guard shared semantic typography roles and Queue token usage."""
import pathlib
import subprocess
import tempfile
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



def check_backlog_selectors(backlog):
    # Separate visible labels and values; single actionable, keyboard-accessible row.
    assert "labels.addView(label);" in backlog and "labels.addView(value);" in backlog
    assert "card.setContentDescription(label.getText()" in backlog
    assert "card.setFocusable(true)" in backlog and "info.setClassName(Button.class.getName())" in backlog
    assert "LAYOUT_DIRECTION_RTL) dx = -dx" in backlog
    assert "\\u203a" not in backlog
    assert "ListView.CHOICE_MODE_SINGLE" in backlog
    assert "visible.indexOf(checked)" in backlog and "list.clearChoices()" in backlog
    assert "int index = visible.get(position);" in backlog and "onPick.accept(index);" in backlog
    assert "zones.indexOf(zone.getText().toString()), true" in backlog
    assert 'List.of("5", "10", "15", "30", "60", "120")' in backlog
    assert "25/12/2026" in backlog and "12/25/2026" in backlog
    assert "scan.setOnClickListener(v -> scan())" in backlog
    assert "invalidateMatchOptions()" in backlog and "R.string.backlog_share_file_confirmation" in backlog
    names = {"backlog_zone_search", "backlog_zone_no_results"}
    for qualifier in ("values", "values-iw", "values-es"):
        root = ET.parse(ROOT / "app/src/main/res" / qualifier / "backlog_picker_strings.xml").getroot()
        assert {node.get("name") for node in root} == names
        assert all(node.text and node.text.strip() for node in root)
    # Compile and exercise the exact pure matcher extracted from the app source.
    start = backlog.index("    static boolean zoneMatches(")
    end = backlog.index("\n    /** Consistent native radio selection", start)
    method = backlog[start:end]
    java = "import java.util.*; class BacklogZoneFixture {\n" + method + r"""
        public static void main(String[] args) {
            if (!zoneMatches("Asia/Jerusalem", "JERUSALEM")) throw new AssertionError();
            if (!zoneMatches("Asia/Jerusalem", "asia jerusalem")) throw new AssertionError();
            if (!zoneMatches("America/New_York", "new york")) throw new AssertionError();
            if (!zoneMatches("America/New_York", "New_York")) throw new AssertionError();
            if (!zoneMatches("Europe/Madrid", "  ")) throw new AssertionError();
            if (zoneMatches("Asia/Jerusalem", "asia madrid")) throw new AssertionError();
            if (zoneMatches("America/New_York", "not found")) throw new AssertionError();
        }
    }
    """
    with tempfile.TemporaryDirectory() as directory:
        path = pathlib.Path(directory) / "BacklogZoneFixture.java"
        path.write_text(java)
        subprocess.run(["javac", "--release", "17", "-d", directory, str(path)], check=True)
        subprocess.run(["java", "-cp", directory, "BacklogZoneFixture"], check=True)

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
    check_backlog_selectors(backlog)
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
