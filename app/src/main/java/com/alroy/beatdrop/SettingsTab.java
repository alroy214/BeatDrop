package com.alroy.beatdrop;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public final class SettingsTab extends androidx.fragment.app.Fragment {
    private Appearance appearance;
    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        appearance = new Appearance(requireContext());
        ScrollView scroll = new ScrollView(requireActivity());
        LinearLayout root = new LinearLayout(requireActivity());
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = new TextView(requireActivity()); title.setText(R.string.settings_title); title.setTextSize(26); root.addView(title);
        MaterialButton language = new MaterialButton(requireActivity()); language.setText(R.string.choose_language); root.addView(language);
        language.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.choose_language)
                .setSingleChoiceItems(R.array.language_choices, AppLanguage.selectedIndex(), (d, i) -> {
                    d.dismiss(); AppLanguage.choose(i);
                }).setNegativeButton(android.R.string.cancel, null).show());
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), root, appearance);
        addIntegrationStatus(root);
        MaterialButton back = new MaterialButton(requireActivity()); back.setText(R.string.settings_done); root.addView(back);
        back.setOnClickListener(v -> TabHost.done(this));
        appearance.tint(root);
        return scroll;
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

        MaterialButton check = new MaterialButton(requireActivity());
        check.setText(R.string.integration_check_status);
        root.addView(check);
        check.setOnClickListener(v -> {
            int status = moduleStatus();
            module.setText(status);
            android.widget.Toast.makeText(requireActivity(), status, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    private TextView addStatusLine(LinearLayout root, int label) {
        TextView view = new TextView(requireActivity());
        view.setText(label);
        root.addView(view);
        return view;
    }

    private int moduleStatus() {
        return XposedStatus.isModuleLoaded()
                ? R.string.integration_module_loaded : R.string.integration_module_not_detected;
    }
}
