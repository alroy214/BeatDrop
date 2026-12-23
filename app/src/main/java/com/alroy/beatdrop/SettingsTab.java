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
    private TextView tierCurrent;
    private TextView tierNormal;
    private TextView tierRoot;
    private TextView tierXposed;
    private TextView tierLink;
    private android.widget.Button tierRestart;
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
        LinearLayout theme = MaterialUi.section(root, R.string.choose_theme);
        androidx.core.view.ViewCompat.setAccessibilityHeading(theme.getChildAt(0), true);
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), theme, appearance);
        addIntegrationStatus(root);
        addRecordingReadiness(root);
        // Official Preview updater (main): only present in Preview builds.
        if (PreviewUpdates.available(requireActivity()))
            PreviewUpdates.add(requireActivity(),
                    MaterialUi.section(root, R.string.preview_updates));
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
        refreshTier();
    }

    @Override public void onDestroyView() {
        videoAccess = null;
        notificationAccess = null;
        tierCurrent = null;
        tierNormal = null;
        tierRoot = null;
        tierXposed = null;
        tierLink = null;
        tierRestart = null;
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

    /**
     * Capability tiers, honestly: what is detected, what each tier enables,
     * and the link source that follows from it. Root is only ever probed
     * from the explicit check button below, never on opening Settings.
     */
    private void addIntegrationStatus(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.tier_heading);
        androidx.core.view.ViewCompat.setAccessibilityHeading(card.getChildAt(0), true);
        tierCurrent = new TextView(requireActivity());
        tierCurrent.setTextAppearance(
                com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        card.addView(tierCurrent);
        tierNormal = addStatusLine(card, R.string.tier_normal_title, true);
        tierRoot = addStatusLine(card, R.string.tier_root_not_checked, false);
        LinearLayout rootActions = new LinearLayout(requireActivity());
        rootActions.setOrientation(LinearLayout.VERTICAL);
        rootActions.setGravity(Gravity.START);
        card.addView(rootActions, MaterialUi.spaced(requireContext(), 4));
        android.widget.Button checkRoot = tierAction(R.string.tier_root_check);
        rootActions.addView(checkRoot);
        tierRestart = tierAction(R.string.tier_restart_camera);
        rootActions.addView(tierRestart);
        checkRoot.setOnClickListener(v -> confirmRootCheck());
        tierRestart.setOnClickListener(v -> confirmRestartCamera());
        tierXposed = addStatusLine(card, R.string.integration_module_not_detected, false);
        tierLink = addStatusLine(card, R.string.tier_link_drive, true);
        addStatusLine(card, R.string.integration_whatsapp, true);
        // Summary only by default; the explanation wall expands on tap.
        LinearLayout details = MaterialUi.expandableDetails(card);
        addBodyLine(details, R.string.tier_normal_body);
        addBodyLine(details, R.string.tier_root_body);
        addBodyLine(details, R.string.tier_xposed_body);
        addBodyLine(details, R.string.tier_scope_guidance);
        addBodyLine(details, R.string.tier_instagram_muse);
        addBodyLine(details, R.string.event_tile_widget_hint);
        refreshTier();
    }

    private android.widget.Button tierAction(int label) {
        android.widget.Button button = new android.widget.Button(requireActivity(), null,
                android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        return button;
    }

    private void addBodyLine(LinearLayout card, int text) {
        TextView body = MaterialUi.body(requireContext(), text);
        card.addView(body, MaterialUi.spaced(requireContext(), 2));
    }

    private void refreshTier() {
        if (tierCurrent == null) return;
        android.content.Context context = requireContext();
        CapabilityTier.Tier tier = TierDetector.tier(context);
        CapabilityTier.RootState root = TierDetector.rootState(context);
        boolean loaded = TierDetector.moduleLoaded();
        tierCurrent.setText(switch (tier) {
            case NORMAL -> R.string.tier_current_normal;
            case ROOT -> R.string.tier_current_root;
            case XPOSED -> R.string.tier_current_xposed;
        });
        setStatusLine(tierNormal, R.string.tier_normal_title, true);
        setStatusLine(tierRoot, switch (root) {
            case NOT_CHECKED -> R.string.tier_root_not_checked;
            case NOT_FOUND -> R.string.tier_root_not_found;
            case PRESENT -> R.string.tier_root_present;
            case GRANTED -> R.string.tier_root_granted;
            case DENIED -> R.string.tier_root_denied;
        }, root == CapabilityTier.RootState.GRANTED);
        setStatusLine(tierXposed, loaded
                ? R.string.integration_module_loaded
                : R.string.integration_module_not_detected, loaded);
        setStatusLine(tierLink, CapabilityTier.linkSource(tier)
                == CapabilityTier.LinkSource.PHOTOS
                ? R.string.tier_link_photos : R.string.tier_link_drive, true);
        tierRestart.setEnabled(CapabilityTier.canRestartCamera(root));
    }

    private void confirmRootCheck() {
        new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.tier_root_check_title)
                .setMessage(R.string.tier_root_check_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tier_root_check, (d, w) -> {
                    android.widget.Toast.makeText(requireActivity(),
                            R.string.tier_root_checking, android.widget.Toast.LENGTH_SHORT).show();
                    RootActions.checkRoot(requireContext(), (granted, detail) -> {
                        if (!isAdded()) return;
                        refreshTier();
                        android.widget.Toast.makeText(requireActivity(),
                                switch (TierDetector.rootState(requireContext())) {
                                    case GRANTED -> R.string.tier_root_granted;
                                    case NOT_FOUND -> R.string.tier_root_not_found;
                                    case PRESENT -> R.string.tier_root_present;
                                    case NOT_CHECKED -> R.string.tier_root_not_checked;
                                    case DENIED -> R.string.tier_root_denied;
                                },
                                android.widget.Toast.LENGTH_LONG).show();
                        // Verified root plus a loaded module: offer the
                        // restart that applies changed Xposed scope.
                        if (granted && TierDetector.moduleLoaded()) confirmRestartCamera();
                    });
                }).show();
    }

    private void confirmRestartCamera() {
        new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.tier_restart_title)
                .setMessage(R.string.tier_restart_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tier_restart_camera, (d, w) ->
                        RootActions.restartCameras(requireContext(), (ok, stopped) -> {
                            if (!isAdded()) return;
                            android.widget.Toast.makeText(requireActivity(), ok
                                    ? R.string.tier_restart_done
                                    : R.string.tier_restart_failed,
                                    android.widget.Toast.LENGTH_LONG).show();
                        })).show();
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

}
