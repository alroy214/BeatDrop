package com.alroy.beatdrop;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public final class SettingsTab extends androidx.fragment.app.Fragment {
    private Appearance appearance;
    private TextView videoAccess;
    private TextView notificationAccess;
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
        TextView title = new TextView(requireActivity());
        title.setText(R.string.settings_title);
        MaterialUi.header(title);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.bottomMargin = MaterialUi.dp(requireContext(), 12);
        root.addView(title, titleParams);
        addLanguage(root);
        LinearLayout theme = MaterialUi.column(requireContext());
        LinearLayout.LayoutParams themeParams = new LinearLayout.LayoutParams(-1, -2);
        themeParams.bottomMargin = MaterialUi.dp(requireContext(), 12);
        root.addView(theme, themeParams);
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), theme, appearance);
        addIntegrationStatus(root);
        addRecordingReadiness(root);
        if (PreviewUpdateGate.PACKAGE.equals(requireContext().getPackageName())
                && requireContext().getPackageManager().resolveContentProvider(
                        requireContext().getPackageName() + ".previewupdates", 0) != null) {
            LinearLayout updateCard = MaterialUi.section(root, R.string.preview_update_section);
            MaterialButton update = new MaterialButton(requireActivity());
            update.setText(R.string.preview_update_check);
            updateCard.addView(update);
            update.setOnClickListener(v -> PreviewUpdater.check(requireActivity(), update));
        }
        if (!(requireActivity() instanceof MainActivity)) {
            MaterialButton back = new MaterialButton(requireActivity(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            back.setText(R.string.settings_done);
            root.addView(back);
            back.setOnClickListener(v -> TabHost.done(this));
        }
        appearance.tint(root);
        return scroll;
    }

    private void addLanguage(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, 0);
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        android.widget.Button language = new android.widget.Button(requireActivity(), null,
                android.R.attr.borderlessButtonStyle);
        language.setText(R.string.choose_language);
        language.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        language.setPaddingRelative(0, 0, MaterialUi.dp(requireContext(), 8), 0);
        language.setAllCaps(false);
        row.addView(language, new LinearLayout.LayoutParams(0, -2, 3));
        TextView selected = new TextView(requireActivity());
        MaterialUi.secondary(selected);
        selected.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        String[] choices = getResources().getStringArray(R.array.language_choices);
        int index = AppLanguage.selectedIndex();
        selected.setText(index == 0 ? getString(R.string.settings_system_language)
                : index > 0 && index < choices.length ? choices[index]
                : getString(R.string.settings_language_unavailable));
        row.addView(selected, new LinearLayout.LayoutParams(0, -2, 2));
        language.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.choose_language)
                .setSingleChoiceItems(choices, AppLanguage.selectedIndex(), (d, i) -> {
                    d.dismiss();
                    AppLanguage.choose(i);
                }).setNegativeButton(android.R.string.cancel, null).show());
    }

    @Override public void onResume() {
        super.onResume();
        refreshRecordingReadiness();
    }

    @Override public void onDestroyView() {
        videoAccess = null;
        notificationAccess = null;
        super.onDestroyView();
    }

    private void addRecordingReadiness(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.settings_recording_readiness);
        androidx.core.view.ViewCompat.setAccessibilityHeading(card.getChildAt(0), true);
        videoAccess = addStatusLine(card, R.string.settings_video_access_missing, false);
        notificationAccess = addStatusLine(card, R.string.settings_notification_access_missing, false);
        refreshRecordingReadiness();
    }

    private void refreshRecordingReadiness() {
        if (videoAccess == null || notificationAccess == null) return;
        boolean videos = EventPermissions.hasFullVideoAccess(requireContext());
        boolean notifications = EventPermissions.hasNotificationsAvailable(requireContext());
        setStatusLine(videoAccess, videos ? R.string.settings_video_access_granted
                : R.string.settings_video_access_missing, videos);
        setStatusLine(notificationAccess, notifications ? R.string.settings_notification_access_granted
                : R.string.settings_notification_access_missing, notifications);
    }

    private void setStatusLine(TextView line, int status, boolean enabled) {
        line.setText(status);
        setStatusIndicator(((LinearLayout) line.getParent()).getChildAt(0), enabled);
    }

    private void addIntegrationStatus(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.integration_status_heading);
        androidx.core.view.ViewCompat.setAccessibilityHeading(card.getChildAt(0), true);
        addStatusLine(card, R.string.integration_standard_active, true);
        addStatusLine(card, R.string.integration_root_unchecked, false);
        int currentStatus = moduleStatus();
        TextView module = addStatusLine(card, currentStatus, currentStatus == R.string.integration_module_loaded);
        addStatusLine(card, R.string.integration_providers_unverified, false);

        android.widget.Button check = new android.widget.Button(requireActivity(), null,
                android.R.attr.borderlessButtonStyle);
        check.setText(R.string.integration_check_status);
        check.setAllCaps(false);
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.END;
        card.addView(check, action);
        check.setOnClickListener(v -> {
            int status = moduleStatus();
            setStatusLine(module, status, status == R.string.integration_module_loaded);
            refreshRecordingReadiness();
            android.widget.Toast.makeText(requireActivity(), status, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    private TextView addStatusLine(LinearLayout root, int label, boolean active) {
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(0, MaterialUi.dp(requireContext(), 4), 0, MaterialUi.dp(requireContext(), 4));
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
        View indicator = new View(requireActivity());
        indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = MaterialUi.dp(requireContext(), 8);
        LinearLayout.LayoutParams indicatorParams = new LinearLayout.LayoutParams(size, size);
        indicatorParams.setMarginEnd(MaterialUi.dp(requireContext(), 12));
        row.addView(indicator, indicatorParams);
        setStatusIndicator(indicator, active);
        TextView view = new TextView(requireActivity());
        view.setText(label);
        MaterialUi.secondary(view);
        row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        return view;
    }

    private void setStatusIndicator(View indicator, boolean active) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        if (active) {
            dot.setColor(MaterialColors.getColor(indicator, com.google.android.material.R.attr.colorPrimary));
        } else {
            dot.setStroke(MaterialUi.dp(requireContext(), 1),
                    MaterialColors.getColor(indicator, com.google.android.material.R.attr.colorOutline));
        }
        indicator.setBackground(dot);
    }

    private int moduleStatus() {
        return XposedStatus.isModuleLoaded()
                ? R.string.integration_module_loaded : R.string.integration_module_not_detected;
    }
}
