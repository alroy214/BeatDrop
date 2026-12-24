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
    private LinearLayout tierChips;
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
        // Panel carries its own Theme heading; an outer Appearance title made a nested-card look.
        LinearLayout theme = MaterialUi.section(root, 0);
        androidx.core.view.ViewCompat.setAccessibilityHeading(theme.getChildAt(0), true);
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), theme, appearance);
        addIntegrationStatus(root);
        addMuseConnect(root);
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
        // Clean full-width row: label, value, chevron. The half-width pill
        // button next to a floating value read as broken (Preview 557).
        TextView language = new TextView(requireActivity());
        language.setText(R.string.choose_language);
        language.setTextAppearance(
                com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        row.addView(language, new LinearLayout.LayoutParams(0, -2, 1));
        TextView selected = new TextView(requireActivity());
        MaterialUi.secondary(selected);
        selected.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        String[] choices = getResources().getStringArray(R.array.language_choices);
        int index = AppLanguage.selectedIndex();
        selected.setText(index == 0 ? getString(R.string.settings_system_language)
                : index > 0 && index < choices.length ? choices[index]
                : getString(R.string.settings_language_unavailable));
        row.addView(selected, new LinearLayout.LayoutParams(-2, -2));
        TextView chevron = new TextView(requireActivity());
        chevron.setText("\u203a");
        MaterialUi.secondary(chevron);
        chevron.setPaddingRelative(MaterialUi.dp(requireContext(), 8), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron, new LinearLayout.LayoutParams(-2, -2));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(getString(R.string.choose_language));
        android.util.TypedValue ripple = new android.util.TypedValue();
        requireActivity().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        int rowPad = MaterialUi.dp(requireContext(), 8);
        row.setPaddingRelative(0, rowPad, 0, rowPad);
        row.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireActivity())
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
        tierChips = null;
        tierRestart = null;
        super.onDestroyView();
    }

    /**
     * One-time Muse connection. Connect shares a pairing code once;
     * after Muse confirms in chat, queue items hand off automatically
     * when their link is ready and approval happens in chat. Manual
     * export/import stays as an advanced fallback in Queue.
     */
    private void addMuseConnect(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.muse_connect_title);
        SetupState setup = new SetupState(requireContext());
        TextView state = MaterialUi.body(requireContext(),
                setup.museConnected() ? R.string.muse_connected : R.string.muse_not_connected);
        card.addView(state);
        MaterialButton action = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        action.setAllCaps(false);
        action.setText(setup.museConnected() ? R.string.muse_disconnect : R.string.muse_connect);
        card.addView(action, MaterialUi.spaced(requireContext(), 12));
        // One button, three states: Connect -> Muse confirmed -> Disconnect.
        final boolean[] awaitingConfirm = {false};
        action.setOnClickListener(v -> {
            if (setup.museConnected()) {
                setup.setMuseConnected(false);
                awaitingConfirm[0] = false;
                state.setText(R.string.muse_not_connected);
                action.setText(R.string.muse_connect);
                return;
            }
            if (awaitingConfirm[0]) {
                setup.setMuseConnected(true);
                awaitingConfirm[0] = false;
                state.setText(R.string.muse_connected);
                action.setText(R.string.muse_disconnect);
                return;
            }
            android.content.Intent share = new android.content.Intent(
                    android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT,
                            getString(R.string.muse_pairing_message, setup.musePairingCode()));
            try {
                startActivity(android.content.Intent.createChooser(share,
                        getString(R.string.muse_connect)));
                awaitingConfirm[0] = true;
                action.setText(R.string.muse_confirmed);
            } catch (android.content.ActivityNotFoundException ignored) { }
        });
    }

    private void addRecordingReadiness(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.settings_recording_readiness);
        androidx.core.view.ViewCompat.setAccessibilityHeading(card.getChildAt(0), true);
        videoAccess = MaterialUi.body(requireContext(), 0);
        card.addView(videoAccess);
        notificationAccess = videoAccess;
        refreshRecordingReadiness();
    }

    private void refreshRecordingReadiness() {
        if (videoAccess == null) return;
        boolean videos = EventPermissions.hasFullVideoAccess(requireContext());
        boolean notifications = EventPermissions.hasNotificationsAvailable(requireContext());
        videoAccess.setText(videos && notifications ? R.string.settings_ready_to_record
                : !videos ? R.string.settings_video_access_missing
                : R.string.settings_notification_access_missing);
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
        LinearLayout card = MaterialUi.section(root, R.string.event_tier_section);
        androidx.core.view.ViewCompat.setAccessibilityHeading(card.getChildAt(0), true);
        // Mode + actions + a small guide link only. The long explanations
        // live in docs/INTEGRATION_MODES.md, not in the app (Eitan, 24 Dec).
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(requireActivity());
        scroll.setHorizontalScrollBarEnabled(false);
        tierChips = new LinearLayout(requireActivity());
        scroll.addView(tierChips);
        card.addView(scroll);
        LinearLayout actions = new LinearLayout(requireActivity());
        card.addView(actions, MaterialUi.spaced(requireContext(), 8));
        android.widget.Button checkRoot = tierAction(R.string.tier_root_check);
        MaterialUi.weighted(actions, checkRoot);
        tierRestart = tierAction(R.string.tier_restart_camera);
        MaterialUi.weighted(actions, tierRestart);
        checkRoot.setOnClickListener(v -> confirmRootCheck());
        tierRestart.setOnClickListener(v -> confirmRestartCamera());
        LinearLayout second = new LinearLayout(requireActivity());
        card.addView(second);
        MaterialButton rerun = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        rerun.setText(R.string.setup_rerun);
        rerun.setAllCaps(false);
        MaterialUi.weighted(second, rerun);
        rerun.setOnClickListener(v -> {
            new SetupState(requireContext()).reset();
            android.widget.Toast.makeText(requireActivity(),
                    R.string.setup_rerun_hint, android.widget.Toast.LENGTH_LONG).show();
        });
        MaterialButton guide = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        guide.setText(R.string.settings_guide);
        guide.setAllCaps(false);
        MaterialUi.weighted(second, guide);
        guide.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(
                                "https://github.com/alroy214/BeatDrop/blob/main/docs/INTEGRATION_MODES.md")));
            } catch (android.content.ActivityNotFoundException ignored) { }
        });
        refreshTier();
    }

    private android.widget.Button tierAction(int label) {
        // Every tappable action gets a clear outlined pill shape.
        android.widget.Button button = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setAllCaps(false);
        return button;
    }

    private void refreshTier() {
        if (tierChips == null) return;
        android.content.Context context = requireContext();
        CapabilityTier.Tier tier = TierDetector.tier(context);
        CapabilityTier.RootState root = TierDetector.rootState(context);
        boolean loaded = TierDetector.moduleLoaded();
        // One active mode, clearly: Regular or Xposed. Root is only an
        // optional badge when granted, never a mode of its own.
        java.util.List<String> active = new java.util.ArrayList<>();
        active.add(getString(tier == CapabilityTier.Tier.XPOSED
                ? R.string.setup_xposed : R.string.setup_regular));
        if (root == CapabilityTier.RootState.GRANTED)
            active.add(getString(R.string.active_root_badge));
        tierChips.removeAllViews();
        for (String label : active) {
            TextView chip = MaterialUi.chip(context, label, true);
            LinearLayout.LayoutParams chipParams =
                    new LinearLayout.LayoutParams(-2, -2);
            chipParams.setMarginEnd(MaterialUi.dp(context, 8));
            tierChips.addView(chip, chipParams);
        }
        // Chips are created after the tint pass on refresh; retint them.
        appearance.tintOnCard(tierChips);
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
