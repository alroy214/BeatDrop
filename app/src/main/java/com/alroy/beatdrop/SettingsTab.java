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
    private TextView tierNormal;
    private TextView tierRoot;
    private TextView tierXposed;
    private TextView tierLink;
    private Runnable setupRender;
    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        appearance = new Appearance(requireContext());
        ScrollView scroll = new ScrollView(requireActivity());
        LinearLayout root = new LinearLayout(requireActivity());
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = MaterialUi.dp(requireContext(), 16);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        MaterialUi.pageHeader(root, R.string.settings_title);
        addLanguage(root);
        // Panel carries its own Theme heading; an outer Appearance title made a nested-card look.
        LinearLayout theme = MaterialUi.section(root, 0);
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), theme, appearance);
        addSetup(root);
        addMuseConnect(root);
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
        row.setOnClickListener(v -> MaterialUi.dialog(requireActivity())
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
        // Checklist auto-checks (notifications, videos, module) are
        // detected, not remembered: re-detect on return from system
        // settings so a missing permission never reads as granted.
        if (setupRender != null) setupRender.run();
    }

    @Override public void onDestroyView() {
        videoAccess = null;
        notificationAccess = null;
        tierChips = null;
        tierNormal = null;
        tierRoot = null;
        tierXposed = null;
        tierLink = null;
        setupRender = null;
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
        // Bullet status lines like the version that worked.
        videoAccess = addStatusLine(card, R.string.settings_video_access_missing, false);
        notificationAccess = addStatusLine(card,
                R.string.settings_notification_access_missing, false);
        refreshRecordingReadiness();
    }

    private void refreshRecordingReadiness() {
        if (videoAccess == null) return;
        boolean videos = EventPermissions.hasFullVideoAccess(requireContext());
        boolean notifications = EventPermissions.hasNotificationsAvailable(requireContext());
        setStatusLine(videoAccess, videos
                ? R.string.settings_ready_to_record
                : R.string.settings_video_access_missing, videos);
        setStatusLine(notificationAccess, notifications
                ? R.string.settings_ready_to_record
                : R.string.settings_notification_access_missing, notifications);
        // Both ready would print "Ready to record" twice; show it
        // once. A missing permission always keeps its own line.
        ((View) notificationAccess.getParent()).setVisibility(
                videos && notifications ? View.GONE : View.VISIBLE);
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
        // Bullet status lines, restored from the version that worked
        // (0e20bf8): dot + one short line each, no explanation wall.
        tierNormal = addStatusLine(card, R.string.tier_normal_title, true);
        tierRoot = addStatusLine(card, R.string.tier_root_not_checked, false);
        tierXposed = addStatusLine(card, R.string.integration_module_not_detected, false);
        tierLink = addStatusLine(card, R.string.tier_link_drive, true);
        // Organized buttons: one row of two, then one full-width.
        LinearLayout actions = new LinearLayout(requireActivity());
        card.addView(actions, MaterialUi.spaced(requireContext(), 8));
        android.widget.Button checkRoot = tierAction(R.string.tier_root_check);
        MaterialUi.weighted(actions, checkRoot);
        checkRoot.setOnClickListener(v -> confirmRootCheck());
        MaterialButton guide = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        guide.setText(R.string.settings_guide);
        guide.setAllCaps(false);
        MaterialUi.weighted(actions, guide);
        guide.setOnClickListener(v -> showGuide());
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
        if (BuildConfig.STORE) {
            tierChips.removeAllViews();
            TextView chip = MaterialUi.chip(requireContext(),
                    getString(R.string.setup_regular), true);
            tierChips.addView(chip);
            appearance.tintOnCard(tierChips);
            if (tierNormal != null) {
                setStatusLine(tierNormal, R.string.tier_normal_title, true);
                setStatusLine(tierLink, R.string.tier_link_drive, true);
                appearance.tintOnCard(cardForBullets());
            }
            return;
        }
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
        if (tierNormal != null) {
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
            appearance.tintOnCard(cardForBullets());
        }
    }
    private LinearLayout cardForBullets() {
        return (LinearLayout) tierNormal.getParent().getParent();
    }

    private void confirmRootCheck() {
        MaterialUi.dialog(requireActivity())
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
                        // Verified root: restart the camera ourselves so
                        // scope changes apply. Never ask the user to do
                        // by hand what root lets the app do itself.
                        if (granted) restartCameraAutomatically();
                    });
                }).show();
    }

    private void restartCameraAutomatically() {
        RootActions.restartCameras(requireContext(), (ok, stopped) -> {
            if (!isAdded()) return;
            android.widget.Toast.makeText(requireActivity(), ok
                    ? R.string.tier_restart_done
                    : R.string.tier_restart_failed,
                    android.widget.Toast.LENGTH_LONG).show();
        });
    }


    /** Setup always visible in Settings (not Home/Event). Root optional. */
    private void addSetup(LinearLayout root) {
        // One elegant card: mode, what's running, checklist, ready.
        // Setup + Before recording + integration status were three
        // cards repeating notifications/video access (Eitan, 25 Dec).
        LinearLayout card = MaterialUi.section(root, R.string.setup_title);
        SetupState setup = new SetupState(requireContext());
        android.widget.HorizontalScrollView chipScroll =
                new android.widget.HorizontalScrollView(requireActivity());
        chipScroll.setHorizontalScrollBarEnabled(false);
        tierChips = new LinearLayout(requireActivity());
        chipScroll.addView(tierChips);
        card.addView(chipScroll);
        tierNormal = addStatusLine(card, R.string.tier_normal_title, true);
        tierRoot = addStatusLine(card, R.string.tier_root_not_checked, false);
        tierXposed = addStatusLine(card, R.string.integration_module_not_detected, false);
        if (BuildConfig.STORE) {
            // Store is Regular only: no root/module status to report.
            ((View) tierRoot.getParent()).setVisibility(View.GONE);
            ((View) tierXposed.getParent()).setVisibility(View.GONE);
        }
        tierLink = addStatusLine(card, R.string.tier_link_drive, true);
        videoAccess = addStatusLine(card, R.string.settings_video_access_missing, false);
        notificationAccess = addStatusLine(card,
                R.string.settings_notification_access_missing, false);
        // Second part (mode selector, checklist, actions) collapsed
        // by default; the status above stays visible. One tap on the
        // chevron row expands it. No wording added or changed.
        LinearLayout details = MaterialUi.column(requireActivity());
        details.setVisibility(View.GONE);
        LinearLayout toggle = new LinearLayout(requireActivity());
        toggle.setId(R.id.setup_expand_toggle);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setClickable(true);
        toggle.setFocusable(true);
        toggle.setContentDescription(getString(R.string.setup_title));
        android.util.TypedValue ripple = new android.util.TypedValue();
        requireActivity().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true);
        toggle.setBackgroundResource(ripple.resourceId);
        int togglePad = MaterialUi.dp(requireContext(), 8);
        toggle.setPaddingRelative(0, togglePad, 0, togglePad);
        TextView chevron = new TextView(requireActivity());
        chevron.setText("\u203a");
        chevron.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20);
        MaterialUi.secondary(chevron);
        chevron.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        toggle.addView(chevron, new LinearLayout.LayoutParams(-1, -2));
        toggle.setOnClickListener(v -> {
            boolean expand = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expand ? View.VISIBLE : View.GONE);
            chevron.setText(expand ? "\u2304" : "\u203a");
        });
        card.addView(toggle);
        card.addView(details);
        com.google.android.material.button.MaterialButtonToggleGroup choices =
                new com.google.android.material.button.MaterialButtonToggleGroup(requireActivity());
        choices.setSingleSelection(true); choices.setSelectionRequired(true);
        details.addView(choices, MaterialUi.spaced(requireContext(), 4));
        MaterialButton regular = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        regular.setText(R.string.setup_regular); regular.setAllCaps(false);
        MaterialButton xposed = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        xposed.setText(R.string.setup_xposed); xposed.setAllCaps(false);
        MaterialUi.weighted(choices, regular); MaterialUi.weighted(choices, xposed);
        if (BuildConfig.STORE) choices.setVisibility(View.GONE);
        LinearLayout checklist = MaterialUi.column(requireActivity());
        details.addView(checklist, MaterialUi.spaced(requireContext(), 8));
        boolean[] xposedMode = {!BuildConfig.STORE
                && setup.xposedChosen(TierDetector.moduleLoaded())};
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            checklist.removeAllViews();
            if (xposedMode[0]) {
                addCheck(checklist, R.string.setup_check_module, TierDetector.moduleLoaded(), true, null);
                addCheck(checklist, R.string.setup_check_scope, setup.checked("scope"), false,
                        v -> setup.setChecked("scope", v));
                boolean rootGranted = TierDetector.rootState(requireContext())
                        == CapabilityTier.RootState.GRANTED;
                if (rootGranted && !setup.checked("restart")) {
                    setup.setChecked("restart", true);
                    RootActions.restartCameras(requireActivity(), (ok, stopped) -> {});
                }
                addCheck(checklist, R.string.setup_check_restart, setup.checked("restart"), rootGranted,
                        v -> setup.setChecked("restart", v));
            } else {
                addCheck(checklist, R.string.setup_check_tile, true, true, null);
                addCheck(checklist, R.string.setup_check_videos,
                        EventPermissions.hasFullVideoAccess(requireContext()), true, null);
            }
            addCheck(checklist, R.string.allow_event_notifications,
                    EventPermissions.hasNotificationsAvailable(requireContext()), true, null);
            appearance.tintOnCard(checklist);
        };
        choices.addOnButtonCheckedListener((g, id, checked) -> {
            if (!checked) return;
            xposedMode[0] = id == xposed.getId();
            setup.choose(xposedMode[0]);
            render[0].run();
        });
        (xposedMode[0] ? xposed : regular).setChecked(true);
        setupRender = render[0];
        render[0].run();
        LinearLayout actions = new LinearLayout(requireActivity());
        details.addView(actions, MaterialUi.spaced(requireContext(), 8));
        android.widget.Button checkRoot = tierAction(R.string.tier_root_check);
        if (BuildConfig.STORE) checkRoot.setVisibility(View.GONE);
        MaterialUi.weighted(actions, checkRoot);
        checkRoot.setOnClickListener(v -> confirmRootCheck());
        MaterialButton guide = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        guide.setText(R.string.settings_guide);
        guide.setAllCaps(false);
        MaterialUi.weighted(actions, guide);
        guide.setOnClickListener(v -> showGuide());
        refreshTier();
        refreshRecordingReadiness();
    }

    private void addCheck(LinearLayout parent, int label, boolean checked,
            boolean auto, java.util.function.Consumer<Boolean> onToggle) {
        com.google.android.material.checkbox.MaterialCheckBox box =
                new com.google.android.material.checkbox.MaterialCheckBox(requireActivity());
        box.setText(label); box.setChecked(checked);
        // Auto-detected means detected: never tappable, checked or
        // not. An unchecked auto box that could be ticked by hand
        // read as granted while the permission was still missing.
        if (auto) box.setEnabled(false);
        box.setOnCheckedChangeListener((b, v) -> {
            if (onToggle != null) onToggle.accept(v);
            if (auto && v != checked) b.setChecked(checked);
        });
        parent.addView(box);
    }

    /** Built-in guide: a short checklist, not a document wall. */
    private void showGuide() {
        LinearLayout body = MaterialUi.column(requireActivity());
        int pad = MaterialUi.dp(requireContext(), 24);
        body.setPadding(pad, MaterialUi.dp(requireContext(), 8), pad, 0);
        int[] steps = {
            R.string.guide_step_film, R.string.guide_step_tap,
            R.string.guide_step_recipients, R.string.guide_step_send,
            R.string.guide_step_modes
        };
        for (int step : steps) {
            TextView row = new TextView(requireActivity());
            row.setText(step);
            row.setTextAppearance(
                    com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            body.addView(row, MaterialUi.spaced(requireContext(), 8));
        }
        MaterialUi.dialog(requireActivity())
                .setTitle(R.string.settings_guide)
                .setView(body)
                .setPositiveButton(android.R.string.ok, null)
                .show();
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
