package com.alroy.beatdrop;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.fragment.app.Fragment;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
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
        addLanguage(section(root, 0));
        LinearLayout recording = section(root, R.string.settings_recording_heading);
        videoStatus = addValueRow(recording, R.string.settings_video_access);
        notificationStatus = addValueRow(recording, R.string.settings_notifications);
        TextView diagnostic = label(XposedStatus.isModuleLoaded()
                        ? R.string.settings_local_module_loaded : R.string.settings_local_module_inactive,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        diagnostic.setTextColor(MaterialColors.getColor(diagnostic,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        LinearLayout integrations = section(root, R.string.settings_integrations_heading);
        integrations.addView(diagnostic, new LinearLayout.LayoutParams(-1, -2));
        if (CameraEnrollment.installed(requireActivity()) != null) {
            MaterialButton camera = new MaterialButton(requireActivity(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            camera.setAllCaps(false);
            Runnable update = () -> camera.setText(CameraEnrollment.enrollment(requireActivity()) == null
                    ? R.string.camera_event_control : R.string.camera_event_disconnect);
            update.run();
            camera.setOnClickListener(v -> {
                if (CameraEnrollment.enrollment(requireActivity()) == null)
                    CameraEnrollment.offer(requireActivity(), update);
                else {
                    boolean saved = CameraEnrollment.revoke(requireActivity());
                    update.run();
                    if (!saved) android.widget.Toast.makeText(requireActivity(),
                            R.string.camera_event_unavailable, android.widget.Toast.LENGTH_SHORT).show();
                }
            });
            integrations.addView(camera, new LinearLayout.LayoutParams(-1, -2));
        }
        SharedAppearanceHost.add((androidx.appcompat.app.AppCompatActivity) requireActivity(), section(root, R.string.choose_theme), appearance);
        if (PreviewUpdates.available(requireActivity()))
            PreviewUpdates.add(requireActivity(), section(root, R.string.preview_updates));
        if (!(requireActivity() instanceof MainActivity)) {
            MaterialButton done = new MaterialButton(requireActivity(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            done.setText(R.string.settings_done);
            done.setAllCaps(false);
            LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
            action.gravity = Gravity.END;
            root.addView(done, action);
            done.setOnClickListener(v -> TabHost.done(this, true));
        }
        appearance.tint(root);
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

    private void addLanguage(LinearLayout card) {
        LinearLayout row = row();
        MaterialButton language = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        language.setText(R.string.choose_language);
        language.setAllCaps(false);
        row.addView(language, new LinearLayout.LayoutParams(-2, -2));
        var choices = getResources().getStringArray(R.array.language_choices);
        int index = AppLanguage.selectedIndex();
        TextView current = value(row);
        current.setText(index == 0 ? getString(R.string.settings_system_language)
                : index > 0 && index < choices.length ? choices[index]
                : getString(R.string.settings_language_unavailable));
        language.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.choose_language)
                .setSingleChoiceItems(choices, AppLanguage.selectedIndex(), (dialog, selection) -> {
                    dialog.dismiss();
                    AppLanguage.choose(selection);
                }).setNegativeButton(android.R.string.cancel, null).show());
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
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
        if (title != 0) {
            TextView heading = label(title, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
            ViewCompat.setAccessibilityHeading(heading, true);
            LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
            headingParams.bottomMargin = dp(8);
            body.addView(heading, headingParams);
        }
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
