package com.alroy.beatdrop;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public final class SettingsTab extends androidx.fragment.app.Fragment {
    private Appearance appearance;
    private Runnable setupRender;
    private LinearLayout tierChips;
    private TextView tierNormal, tierRoot, tierXposed, tierLink, videoAccess, notificationAccess, readyLine, scopeLine, restartLine;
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
        // Checklist auto-checks (notifications, videos, module) are
        // detected, not remembered: re-detect on return from system
        // settings so a missing permission never reads as granted.
        if (setupRender != null) setupRender.run();
    }

    @Override public void onDestroyView() {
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

    private android.widget.Button tierAction(int label) {
        // Every tappable action gets a clear outlined pill shape.
        android.widget.Button button = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setAllCaps(false);
        return button;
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
                        if (setupRender != null) setupRender.run();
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


    /**
     * Setup as it was, with only the formerly hidden collapsed part
     * redesigned and visible (Eitan, 26 Dec): title, mode chips and
     * what's-running bullets restored; below them the selector,
     * switch checklist and actions that used to hide behind the
     * chevron, now always shown. Nothing else changed.
     */
    private void addSetup(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.setup_title);
        SetupState setup = new SetupState(requireContext());
        android.widget.HorizontalScrollView chipScroll =
                new android.widget.HorizontalScrollView(requireActivity());
        chipScroll.setHorizontalScrollBarEnabled(false);
        tierChips = new LinearLayout(requireActivity());
        chipScroll.addView(tierChips);
        card.addView(chipScroll);
        // Prior what's-running bullet lines, restored (Eitan: revert
        // Setup to what was before, only add what he said, keep the
        // switch checklist). Each line is a detected fact.
        tierNormal = addStatusLine(card, R.string.tier_normal_title, true);
        tierRoot = addStatusLine(card, R.string.tier_root_not_checked, false);
        tierXposed = addStatusLine(card, R.string.integration_module_not_detected, false);
        scopeLine = addStatusLine(card, R.string.setup_check_scope, setup.checked("scope"));
        restartLine = addStatusLine(card, R.string.setup_check_restart, setup.checked("restart"));
        tierLink = addStatusLine(card, R.string.tier_link_drive, true);
        videoAccess = addStatusLine(card, R.string.settings_video_access_missing, false);
        notificationAccess = addStatusLine(card,
                R.string.settings_notification_access_missing, false);
        readyLine = addStatusLine(card, R.string.setup_not_ready, false);
        com.google.android.material.button.MaterialButtonToggleGroup choices =
                new com.google.android.material.button.MaterialButtonToggleGroup(requireActivity());
        choices.setSingleSelection(true); choices.setSelectionRequired(true);
        card.addView(choices, MaterialUi.spaced(requireContext(), 8));
        MaterialButton regular = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        regular.setText(R.string.setup_regular); regular.setAllCaps(false);
        MaterialButton xposed = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        xposed.setText(R.string.setup_xposed); xposed.setAllCaps(false);
        // Segmented selector: equal halves, no margins between them.
        // Weighted margins made the halves overlap and break corners.
        choices.addView(regular, new LinearLayout.LayoutParams(
                0, MaterialUi.dp(requireContext(), 52), 1));
        choices.addView(xposed, new LinearLayout.LayoutParams(
                0, MaterialUi.dp(requireContext(), 52), 1));
        if (BuildConfig.STORE) choices.setVisibility(View.GONE);
        LinearLayout checklist = MaterialUi.column(requireActivity());
        card.addView(checklist, MaterialUi.spaced(requireContext(), 4));
        // Store is Regular only: never open on (or offer) Xposed.
        boolean[] xposedMode = {!BuildConfig.STORE
                && setup.xposedChosen(TierDetector.moduleLoaded())};
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            checklist.removeAllViews();
            boolean videos = EventPermissions.hasFullVideoAccess(requireContext());
            boolean notifications =
                    EventPermissions.hasNotificationsAvailable(requireContext());
            // Non-switch one-time/status items live only in the first
            // part above; the second part holds switches only.
            // Notifications stays a switch: off hides the notification.
            addCheck(checklist, R.string.allow_event_notifications,
                    notifications && setup.notificationsEnabled(), false,
                    v -> {
                        setup.setNotificationsEnabled(v);
                        if (!v) {
                            android.app.NotificationManager manager =
                                    requireContext().getSystemService(
                                            android.app.NotificationManager.class);
                            if (manager != null) manager.cancelAll();
                        }
                        refreshStatusLines(videos,
                                notifications && setup.notificationsEnabled());
                    });
            refreshStatusLines(videos,
                    notifications && setup.notificationsEnabled());
            appearance.tintOnCard(card);
        };
        // Initial checked state is the detected default, not a user
        // choice: set it before the listener so merely opening
        // Settings never persists Regular over a later-loaded module.
        (xposedMode[0] ? xposed : regular).setChecked(true);
        choices.addOnButtonCheckedListener((g, id, checked) -> {
            if (!checked) return;
            xposedMode[0] = id == xposed.getId();
            setup.choose(xposedMode[0]);
            render[0].run();
        });
        setupRender = render[0];
        render[0].run();
        LinearLayout actions = new LinearLayout(requireActivity());
        card.addView(actions, MaterialUi.spaced(requireContext(), 4));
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
    }


    private void refreshStatusLines(boolean videos, boolean notifications) {
        if (tierNormal == null) return;
        if (tierChips != null) {
            tierChips.removeAllViews();
            CapabilityTier.Tier tier = TierDetector.tier(requireContext());
            java.util.List<String> active = new java.util.ArrayList<>();
            active.add(getString(tier == CapabilityTier.Tier.XPOSED
                    ? R.string.setup_xposed : R.string.setup_regular));
            if (TierDetector.rootState(requireContext())
                    == CapabilityTier.RootState.GRANTED)
                active.add(getString(R.string.active_root_badge));
            for (String label : active) {
                TextView chip = MaterialUi.chip(requireContext(), label, true);
                LinearLayout.LayoutParams chipParams =
                        new LinearLayout.LayoutParams(-2, -2);
                chipParams.setMarginEnd(MaterialUi.dp(requireContext(), 8));
                tierChips.addView(chip, chipParams);
            }
        }
        CapabilityTier.RootState root = TierDetector.rootState(requireContext());
        boolean loaded = TierDetector.moduleLoaded();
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
        SetupState setup = new SetupState(requireContext());
        setStatusLine(scopeLine, R.string.setup_check_scope, setup.checked("scope"));
        setStatusLine(restartLine, R.string.setup_check_restart, setup.checked("restart"));
        setStatusLine(tierLink, TierDetector.linkSource(requireContext())
                == CapabilityTier.LinkSource.PHOTOS
                ? R.string.tier_link_photos : R.string.tier_link_drive, true);
        setStatusLine(videoAccess, videos
                ? R.string.settings_video_access_granted
                : R.string.settings_video_access_missing, videos);
        setStatusLine(notificationAccess, notifications
                ? R.string.settings_notification_access_granted
                : R.string.settings_notification_access_missing, notifications);
        boolean ready = videos && notifications
                && (!new SetupState(requireContext())
                        .xposedChosen(TierDetector.moduleLoaded())
                        || TierDetector.moduleLoaded());
        setStatusLine(readyLine, ready
                ? R.string.settings_ready_to_record
                : R.string.setup_not_ready, ready);
    }

    private TextView addStatusLine(LinearLayout root, int label, boolean active) {
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(0, MaterialUi.dp(requireContext(), 4), 0,
                MaterialUi.dp(requireContext(), 4));
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
        TextView indicator = new TextView(requireActivity());
        indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.setGravity(Gravity.CENTER);
        int size = MaterialUi.dp(requireContext(), 20);
        LinearLayout.LayoutParams indicatorParams =
                new LinearLayout.LayoutParams(size, size);
        indicatorParams.setMarginEnd(MaterialUi.dp(requireContext(), 8));
        row.addView(indicator, indicatorParams);
        setStatusIndicator(indicator, active);
        TextView view = new TextView(requireActivity());
        view.setText(label);
        MaterialUi.secondary(view);
        row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        return view;
    }

    private void setStatusLine(TextView view, int label, boolean active) {
        view.setText(label);
        TextView indicator = (TextView) ((LinearLayout) view.getParent()).getChildAt(0);
        setStatusIndicator(indicator, active);
    }

    private void setStatusIndicator(TextView indicator, boolean active) {
        // Checkmark restored for Xposed/Root status (Eitan, 26 Dec).
        indicator.setText(active ? "\u2713" : "\u25cb");
        indicator.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                indicator, active
                        ? com.google.android.material.R.attr.colorPrimary
                        : com.google.android.material.R.attr.colorOutline));
    }

    private void addIndicator(LinearLayout parent, int label, boolean active) {
        TextView pill = MaterialUi.chip(requireContext(),
                (active ? "\u2713 " : "") + getString(label), active);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        if (parent.getChildCount() > 0)
            params.setMarginStart(MaterialUi.dp(requireContext(), 8));
        parent.addView(pill, params);
    }

    /**
     * Checklist row in Pointify switch style: label, switch at the
     * end with a check in the thumb, whole row is the toggle. Auto
     * rows show detected state and never toggle by hand — an auto
     * switch flipped manually would read as granted while missing.
     */
    private void addCheck(LinearLayout parent, int label, boolean checked,
            boolean auto, java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = MaterialUi.dp(requireContext(), 6);
        row.setPaddingRelative(0, pad, 0, pad);
        TextView text = new TextView(requireActivity());
        text.setText(label);
        text.setTextAppearance(
                com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        com.google.android.material.materialswitch.MaterialSwitch toggle =
                new com.google.android.material.materialswitch.MaterialSwitch(
                        requireActivity());
        toggle.setChecked(checked);
        toggle.setThumbIconResource(R.drawable.ic_check);
        toggle.setContentDescription(getString(label));
        row.addView(toggle);
        if (auto) {
            toggle.setClickable(false);
            toggle.setFocusable(false);
        } else {
            row.setClickable(true);
            row.setFocusable(true);
            row.setContentDescription(getString(label));
            android.util.TypedValue ripple = new android.util.TypedValue();
            requireActivity().getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);
            toggle.setOnCheckedChangeListener((b, v) -> {
                if (onToggle != null) onToggle.accept(v);
            });
            row.setOnClickListener(v -> toggle.toggle());
        }
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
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

}
