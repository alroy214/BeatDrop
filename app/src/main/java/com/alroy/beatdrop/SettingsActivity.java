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
        addIntegrationStatus(root);
        MaterialButton back = new MaterialButton(this); back.setText(R.string.settings_done); root.addView(back);
        back.setOnClickListener(v -> { setResult(RESULT_OK); finish(); });
        appearance.tint(root);
    }

    private void addIntegrationStatus(LinearLayout root) {
        TextView heading = addStatusLine(root, R.string.integration_status_heading);
        heading.setTextSize(18);
        heading.setPadding(0, (int) (12 * getResources().getDisplayMetrics().density), 0, 0);
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);

        addStatusLine(root, R.string.integration_standard_active);
        addStatusLine(root, R.string.integration_root_unchecked);
        TextView module = addStatusLine(root, moduleStatus());
        addStatusLine(root, R.string.integration_providers_unverified);

        MaterialButton check = new MaterialButton(this);
        check.setText(R.string.integration_check_status);
        root.addView(check);
        check.setOnClickListener(v -> {
            int status = moduleStatus();
            module.setText(status);
            android.widget.Toast.makeText(this, status, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    private TextView addStatusLine(LinearLayout root, int label) {
        TextView view = new TextView(this);
        view.setText(label);
        root.addView(view);
        return view;
    }

    private int moduleStatus() {
        return XposedStatus.isModuleLoaded()
                ? R.string.integration_module_loaded : R.string.integration_module_not_detected;
    }
}
