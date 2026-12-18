package com.alroy.beatdrop;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class SettingsActivity extends AppCompatActivity {
    private Appearance appearance;
    @Override public void onCreate(Bundle state) {
        appearance = new Appearance(this);
        appearance.apply(this);
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        BeatDropNavigation.showSecondary(this,scroll,BeatDropNavigation.SETTINGS);
        TextView title = new TextView(this); title.setText(R.string.settings_title); title.setTextSize(26); root.addView(title);
        MaterialButton language = new MaterialButton(this); language.setText(R.string.choose_language); root.addView(language);
        language.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.choose_language)
                .setSingleChoiceItems(R.array.language_choices, AppLanguage.selectedIndex(), (d, i) -> {
                    d.dismiss(); AppLanguage.choose(i);
                }).setNegativeButton(android.R.string.cancel, null).show());
        SharedAppearanceHost.add(this, root, appearance);
        TextView mode = new TextView(this); mode.setText(R.string.mode_summary); root.addView(mode);
        TextView details = new TextView(this); details.setText(R.string.mode_details); root.addView(details);
        TextView xposed = new TextView(this); root.addView(xposed);
        xposed.setText(XposedStatus.isModuleLoaded() ? R.string.xposed_loaded : R.string.xposed_inactive);
        MaterialButton back = new MaterialButton(this); back.setText(R.string.settings_done); root.addView(back);
        back.setOnClickListener(v -> { setResult(RESULT_OK); finish(); });
        appearance.tint(root);
    }
}
