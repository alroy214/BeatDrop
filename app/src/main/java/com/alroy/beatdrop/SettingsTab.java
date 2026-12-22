package com.alroy.beatdrop;

import android.Manifest;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.fragment.app.Fragment;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public final class SettingsTab extends Fragment {
    private Appearance appearance;
    private TextView videoStatus;
    private TextView notificationStatus;

    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        appearance = new Appearance(requireActivity());
        ScrollView scroll = new ScrollView(requireActivity());
        scroll.setFillViewport(true);
        LinearLayout root = column();
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad);
            return insets;
        });
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        TextView title = label(R.string.settings_title,
                com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall);
        ViewCompat.setAccessibilityHeading(title, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.bottomMargin = dp(12);
        root.addView(title, titleParams);
        showAppearance(section(root, R.string.choose_theme));
        LinearLayout recording = section(root, R.string.settings_recording_heading);
        videoStatus = addValueRow(recording, R.string.settings_video_access);
        notificationStatus = addValueRow(recording, R.string.settings_notifications);
        TextView diagnostic = label(XposedStatus.isModuleLoaded()
                        ? R.string.settings_local_module_loaded : R.string.settings_local_module_inactive,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        diagnostic.setTextColor(MaterialColors.getColor(diagnostic,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        root.addView(diagnostic, new LinearLayout.LayoutParams(-1, -2));
        MaterialButton done = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        done.setText(R.string.settings_done);
        done.setAllCaps(false);
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.END;
        root.addView(done, action);
        done.setOnClickListener(v -> TabHost.done(this, true));
        return scroll;
    }

    @Override public void onResume() {
        super.onResume();
        String videoPermission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        boolean fullVideo = requireActivity().checkSelfPermission(videoPermission) == PackageManager.PERMISSION_GRANTED;
        boolean selectedVideo = Build.VERSION.SDK_INT >= 34 && requireActivity().checkSelfPermission(
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
        videoStatus.setText(fullVideo ? R.string.settings_access_full : selectedVideo
                ? R.string.settings_access_selected : R.string.settings_access_off);
        notificationStatus.setText(EventMonitorService.notificationsAvailable(requireActivity())
                ? R.string.settings_notifications_on : R.string.settings_access_off);
    }

    private void showAppearance(LinearLayout card) {
        card.addView(label(R.string.settings_theme_label,
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium));
        var themes = getResources().getStringArray(R.array.theme_choices);
        boolean stacked = getResources().getConfiguration().fontScale > 1.3f
                || getResources().getConfiguration().screenWidthDp < 340;
        MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(requireActivity());
        group.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        int[] ids = new int[themes.length];
        for (int i = 0; i < themes.length; i++) {
            MaterialButton option = new MaterialButton(requireActivity(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            ids[i] = View.generateViewId();
            option.setId(ids[i]);
            option.setText(themes[i]);
            option.setAllCaps(false);
            option.setMinHeight(dp(48));
            option.setPaddingRelative(dp(8), 0, dp(8), 0);
            group.addView(option, stacked ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1f));
        }
        group.check(ids[appearance.night()]);
        group.addOnButtonCheckedListener((g, id, checked) -> {
            if (!checked) return;
            for (int i = 0; i < ids.length; i++) if (ids[i] == id && i != appearance.night()) {
                appearance.saveNight(i);
                appearanceChanged();
                return;
            }
        });
        card.addView(group, new LinearLayout.LayoutParams(-1, -2));

        var colors = getResources().getStringArray(R.array.color_choices);
        MaterialButton color = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        color.setText(R.string.choose_color);
        color.setAllCaps(false);
        int accent = appearance.palette() == 6 ? appearance.custom()
                : MaterialColors.getColor(color, com.google.android.material.R.attr.colorPrimary);
        GradientDrawable swatch = new GradientDrawable();
        swatch.setShape(GradientDrawable.OVAL);
        swatch.setSize(dp(16), dp(16));
        swatch.setColor(accent);
        color.setIcon(swatch);
        color.setIconTint(ColorStateList.valueOf(accent));
        color.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.choose_color)
                .setSingleChoiceItems(colors, appearance.palette(), (d, index) -> {
                    d.dismiss();
                    if (index == 6) AccentPicker.show(requireActivity(), appearance.custom(), chosen -> {
                        appearance.saveCustom(chosen);
                        appearanceChanged();
                    });
                    else if (index != appearance.palette()) {
                        appearance.savePalette(index);
                        appearanceChanged();
                    }
                }).setNegativeButton(android.R.string.cancel, null).show());
        LinearLayout row = row();
        row.addView(color, new LinearLayout.LayoutParams(-2, -2));
        value(row).setText(colors[appearance.palette()]);
        LinearLayout.LayoutParams colorParams = new LinearLayout.LayoutParams(-1, -2);
        colorParams.topMargin = dp(8);
        card.addView(row, colorParams);
    }

    private void appearanceChanged() {
        requireActivity().setResult(android.app.Activity.RESULT_OK);
        requireActivity().recreate();
    }

    private LinearLayout section(LinearLayout parent, int title) {
        MaterialCardView surface = new MaterialCardView(requireActivity());
        surface.setRadius(dp(20));
        surface.setCardElevation(0);
        surface.setStrokeWidth(dp(1));
        surface.setStrokeColor(MaterialColors.getColor(surface,
                com.google.android.material.R.attr.colorOutlineVariant));
        surface.setCardBackgroundColor(MaterialColors.getColor(surface,
                com.google.android.material.R.attr.colorSurfaceContainerLow));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        parent.addView(surface, params);
        LinearLayout body = column();
        body.setPadding(dp(16), dp(12), dp(16), dp(12));
        surface.addView(body, new android.widget.FrameLayout.LayoutParams(-1, -2));
        TextView heading = label(title, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        ViewCompat.setAccessibilityHeading(heading, true);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.bottomMargin = dp(8);
        body.addView(heading, headingParams);
        return body;
    }

    private TextView addValueRow(LinearLayout card, int name) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(36));
        row.addView(label(name, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium),
                new LinearLayout.LayoutParams(-2, -2));
        TextView result = value(row);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return result;
    }

    private TextView value(LinearLayout row) {
        TextView value = new TextView(requireActivity());
        value.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        value.setTextColor(MaterialColors.getColor(value, com.google.android.material.R.attr.colorOnSurfaceVariant));
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMarginStart(dp(12));
        row.addView(value, params);
        return value;
    }

    private TextView label(int text, int style) {
        TextView label = new TextView(requireActivity());
        label.setText(text);
        label.setTextAppearance(style);
        return label;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(requireActivity());
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
