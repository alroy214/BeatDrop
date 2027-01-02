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
    private android.widget.Button checkRootButton;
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
        /* below Setup */
        // Panel carries its own Theme heading; an outer Appearance title made a nested-card look.
        LinearLayout theme = MaterialUi.section(root, 0);
        SharedAppearanceHost.add((AppCompatActivity) requireActivity(), theme, appearance);
        addSetup(root);
        if (BuildConfig.PRODUCT_ACCOUNT) addProductAccount(root);
        addGoogleConnection(root); addMuseConnect(root);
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

    private void addProductAccount(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.product_account_title);
        MaterialButton action = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        action.setText(R.string.product_account_open);
        action.setAllCaps(false);
        card.addView(action);
        action.setOnClickListener(v -> startActivity(new android.content.Intent()
                .setClassName(requireActivity(), "com.alroy.beatdrop.ProductAccountActivity")));
    }

    /** Simple one-tap ways to connect Drive / Photos; no account data is stored. */
    private void addGoogleConnection(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.google_connect_title);
        TextView body = new TextView(requireActivity());
        body.setText(R.string.google_connect_body);
        card.addView(body);
        addGoogleButton(card, R.string.connect_drive,
                "com.google.android.apps.docs", "https://drive.google.com");
        addGoogleButton(card, R.string.connect_photos,
                PhotosBackupProvider.PHOTOS_PACKAGE, "https://photos.google.com");
        MaterialButton paste = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        paste.setText(R.string.paste_photos_link);
        paste.setOnClickListener(v -> pastePhotosLink());
        card.addView(paste);
    }

    private void addGoogleButton(LinearLayout card, int title, String pkg, String web) {
        MaterialButton button = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        android.content.Intent launch =
                requireActivity().getPackageManager().getLaunchIntentForPackage(pkg);
        button.setText(getString(title) + (launch != null ? " \u2713" : ""));
        button.setOnClickListener(v -> {
            try {
                startActivity(launch != null ? launch : new android.content.Intent(
                        android.content.Intent.ACTION_VIEW, android.net.Uri.parse(web)));
            } catch (RuntimeException e) {
                android.widget.Toast.makeText(requireActivity(),
                        R.string.google_app_missing, android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        card.addView(button);
    }

    private void pastePhotosLink() {
        android.widget.EditText input = new android.widget.EditText(requireActivity());
        input.setHint(R.string.paste_photos_link);
        input.setSingleLine(true);
        new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.paste_photos_link)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String canonical = PhotosLink.validate(String.valueOf(input.getText()));
                    if (canonical == null) {
                        android.widget.Toast.makeText(requireActivity(),
                                R.string.photos_link_invalid,
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    requireActivity().getSharedPreferences("beatdrop",
                            android.content.Context.MODE_PRIVATE).edit()
                            .putString("photos_link", canonical).apply();
                    android.widget.Toast.makeText(requireActivity(),
                            R.string.photos_link_saved,
                            android.widget.Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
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
        MaterialUi.rowTitle(language);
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
     * Setup, audited line by line: every line is a detected fact, no
     * fact is printed twice, and nothing unverified reads as ready.
     * The selector is the one place the mode is named (no mode chip,
     * no "Normal" bullet). Scope/restart were manual flags nothing
     * ever set, so they are gone; their guidance lives in the module
     * and root explanations. The link source was always checked
     * before any link existed, so it is gone too; the mode
     * explanation says where the link comes from and that it is only
     * ready once captured. Notifications are the switch only, not a
     * status line plus a switch. Root and module lines show only in
     * Xposed mode, where they mean something. Every line carries an
     * explanation dialog with a copy button.
     */
    private void addSetup(LinearLayout root) {
        LinearLayout card = MaterialUi.section(root, R.string.setup_title);
        SetupState setup = new SetupState(requireContext());
        LinearLayout selectorRow = new LinearLayout(requireActivity());
        selectorRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(selectorRow, MaterialUi.spaced(requireContext(), 4));
        com.google.android.material.button.MaterialButtonToggleGroup choices =
                new com.google.android.material.button.MaterialButtonToggleGroup(requireActivity());
        choices.setSingleSelection(true); choices.setSelectionRequired(true);
        selectorRow.addView(choices, new LinearLayout.LayoutParams(0, -2, 1));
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
        LinearLayout statusLines = MaterialUi.column(requireActivity());
        card.addView(statusLines, MaterialUi.spaced(requireContext(), 4));
        LinearLayout checklist = MaterialUi.column(requireActivity());
        card.addView(checklist, MaterialUi.spaced(requireContext(), 4));
        // Store is Regular only: never open on (or offer) Xposed.
        boolean[] xposedMode = {!BuildConfig.STORE
                && setup.xposedChosen(TierDetector.moduleLoaded())};
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            statusLines.removeAllViews();
            checklist.removeAllViews();
            boolean videos = EventPermissions.hasFullVideoAccess(requireContext());
            boolean notificationsAvailable =
                    EventPermissions.hasNotificationsAvailable(requireContext());
            boolean notifications = notificationsAvailable
                    && setup.notificationsEnabled();
            boolean loaded = TierDetector.moduleLoaded();
            if (xposedMode[0] && !BuildConfig.STORE) {
                addStatusLine(statusLines, loaded
                        ? R.string.integration_module_loaded
                        : R.string.integration_module_not_detected, loaded,
                        R.string.setup_xposed_steps);
                CapabilityTier.RootState rootState =
                        TierDetector.rootState(requireContext());
                addStatusLine(statusLines, switch (rootState) {
                    case NOT_CHECKED -> R.string.tier_root_not_checked;
                    case NOT_FOUND -> R.string.tier_root_not_found;
                    case PRESENT -> R.string.tier_root_present;
                    case GRANTED -> R.string.tier_root_granted;
                    case DENIED -> R.string.tier_root_denied;
                }, rootState == CapabilityTier.RootState.GRANTED,
                        R.string.tier_root_body);
            }
            addStatusLine(statusLines, videos
                    ? R.string.settings_video_access_granted
                    : R.string.settings_video_access_missing, videos,
                    R.string.setup_explain_videos);
            // Notifications are optional: recording works without them.
            boolean ready = setup.hasChosenMode() && (!xposedMode[0] || loaded);
            addStatusLine(statusLines, ready
                    ? R.string.settings_ready_to_record
                    : R.string.setup_not_ready, ready,
                    ready ? 0 : R.string.setup_explain_not_ready);
            if (checkRootButton != null)
                checkRootButton.setVisibility(
                        xposedMode[0] && !BuildConfig.STORE
                                ? View.VISIBLE : View.GONE);
            // Notifications stays a switch: off hides the
            // notification. The switch reads on only when Android
            // actually allows notifications and the preference is
            // on; turning it on without permission asks Android
            // instead of painting the switch on.
            addCheck(checklist, R.string.allow_event_notifications,
                    notifications, R.string.setup_explain_notifications,
                    v -> {
                        setup.setNotificationsEnabled(v);
                        if (!v) {
                            android.app.NotificationManager manager =
                                    requireContext().getSystemService(
                                            android.app.NotificationManager.class);
                            if (manager != null) manager.cancelAll();
                        } else if (!notificationsAvailable) {
                            requestNotifications();
                        }
                        render[0].run();
                    });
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
        LinearLayout actions = new LinearLayout(requireActivity());
        card.addView(actions, MaterialUi.spaced(requireContext(), 4));
        checkRootButton = tierAction(R.string.tier_root_check);
        MaterialUi.weighted(actions, checkRootButton);
        checkRootButton.setOnClickListener(v -> confirmRootCheck());
        MaterialButton guide = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        guide.setText(R.string.settings_guide);
        guide.setAllCaps(false);
        MaterialUi.weighted(actions, guide);
        guide.setOnClickListener(v -> showGuide());
        render[0].run();
    }

    private void requestNotifications() {
        if (!EventPermissions.hasNotificationPermission(requireContext())) {
            requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    41);
        } else {
            // Permission granted but notifications off in system
            // settings: only system settings can turn them back on.
            try {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,
                                requireContext().getPackageName()));
            } catch (android.content.ActivityNotFoundException ignored) { }
        }
    }

    /** Compact, locale-aware explanation action; the visible arrow is small but the target is 48dp. */
    private TextView explanationChevron(int title, int explanation) {
        TextView arrow = new TextView(requireActivity());
        boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        arrow.setText(rtl ? "\u2039" : "\u203a");
        MaterialUi.secondary(arrow);
        arrow.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20);
        arrow.setGravity(Gravity.CENTER);
        int target = MaterialUi.dp(requireContext(), 48);
        arrow.setLayoutParams(new LinearLayout.LayoutParams(target, target));
        arrow.setContentDescription(getString(R.string.setup_explain_action, getString(title)));
        arrow.setOnClickListener(v -> showExplanation(title, explanation));
        arrow.setFocusable(true);
        applySetupRipple(arrow);
        return arrow;
    }

    private void applySetupRipple(View view) {
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (requireActivity().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0)
            view.setBackgroundResource(ripple.resourceId);
    }

    private LinearLayout setupRow() {
        LinearLayout row = new LinearLayout(requireActivity());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(MaterialUi.dp(requireContext(), 48));
        int padding = MaterialUi.dp(requireContext(), 2);
        row.setPaddingRelative(0, padding, 0, padding);
        // Children provide the single accessibility action for each control;
        // the larger row remains a convenient touch target without duplicate focus.
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        applySetupRipple(row);
        return row;
    }

    private void showExplanation(int title, int explanation) {
        String body = getString(explanation);
        MaterialUi.dialog(requireActivity())
                .setTitle(title)
                .setMessage(body)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.backlog_help_copy, (d, w) -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) requireActivity()
                                    .getSystemService(
                                            android.content.Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(android.content.ClipData
                            .newPlainText(getString(title), body));
                    android.widget.Toast.makeText(requireActivity(),
                            R.string.backlog_help_copied,
                            android.widget.Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void addStatusLine(LinearLayout root, int label, boolean active,
            int explanation) {
        LinearLayout row = setupRow();
        TextView indicator = new TextView(requireActivity());
        indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.setGravity(Gravity.CENTER);
        int size = MaterialUi.dp(requireContext(), 20);
        LinearLayout.LayoutParams indicatorParams = new LinearLayout.LayoutParams(size, size);
        indicatorParams.setMarginEnd(MaterialUi.dp(requireContext(), 8));
        row.addView(indicator, indicatorParams);
        setStatusIndicator(indicator, active);
        TextView view = new TextView(requireActivity());
        view.setText(label);
        MaterialUi.rowTitle(view);
        row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        if (explanation != 0) row.addView(explanationChevron(label, explanation));
        if (explanation != 0) row.setOnClickListener(v -> showExplanation(label, explanation));
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void setStatusIndicator(TextView indicator, boolean active) {
        // Same verified/not-verified state and theme colors.
        indicator.setText(active ? "\u2713" : "\u25cb");
        indicator.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                indicator, active
                        ? com.google.android.material.R.attr.colorPrimary
                        : com.google.android.material.R.attr.colorOutline));
    }

    /** A binary switch owns the checked state; its adjacent explanation never toggles it. */
    private void addCheck(LinearLayout parent, int label, boolean checked,
            int explanation, java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = setupRow();
        TextView text = new TextView(requireActivity());
        text.setText(label);
        MaterialUi.rowTitle(text);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        com.google.android.material.materialswitch.MaterialSwitch toggle =
                new com.google.android.material.materialswitch.MaterialSwitch(requireActivity());
        toggle.setChecked(checked);
        BinarySwitchStyle.apply(toggle);
        toggle.setContentDescription(getString(label));
        row.addView(toggle);
        if (explanation != 0) row.addView(explanationChevron(label, explanation));
        toggle.setOnCheckedChangeListener((b, v) -> {
            if (onToggle != null) onToggle.accept(v);
        });
        row.setOnClickListener(v -> { if (toggle.isEnabled()) toggle.toggle(); });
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
            MaterialUi.body(row);
            body.addView(row, MaterialUi.spaced(requireContext(), 8));
        }
        MaterialUi.dialog(requireActivity())
                .setTitle(R.string.settings_guide)
                .setView(body)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

}
