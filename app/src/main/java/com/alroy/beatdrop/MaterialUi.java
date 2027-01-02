package com.alroy.beatdrop;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

final class MaterialUi {
    static final String CARD_TAG = "beatdrop_card";
    static final String HERO_TAG = "beatdrop_hero";
    static final String CHIP_TAG = "beatdrop_chip";
    private MaterialUi() {}
    static int dp(Context c,int value) { return Math.round(value*c.getResources().getDisplayMetrics().density); }
    /**
     * Every dialog: modern Material 3, rounded 28dp, surface matching the
     * user's chosen background (theme dialogs kept the old navy surface
     * inside a custom-background app), text/buttons tinted to match.
     */
    static com.google.android.material.dialog.MaterialAlertDialogBuilder dialog(Context c) {
        // One exit on every dialog, always: a visible Close button
        // (system Back also dismisses). A plain Cancel with no action
        // is relabelled Close; a dialog built without any negative
        // button gets Close added. No dialog is a dead end.
        return new com.google.android.material.dialog.MaterialAlertDialogBuilder(c) {
            private boolean hasNegative;
            private boolean hasNeutral;
            private boolean negativeIsExit;
            @Override public com.google.android.material.dialog.MaterialAlertDialogBuilder
                    setNegativeButton(int textId,
                            android.content.DialogInterface.OnClickListener listener) {
                hasNegative = true;
                negativeIsExit = listener == null
                        && (textId == android.R.string.cancel
                                || textId == R.string.close);
                return super.setNegativeButton(
                        textId == android.R.string.cancel && listener == null
                                ? R.string.close : textId, listener);
            }
            @Override public com.google.android.material.dialog.MaterialAlertDialogBuilder
                    setNegativeButton(CharSequence text,
                            android.content.DialogInterface.OnClickListener listener) {
                hasNegative = true;
                negativeIsExit = listener == null;
                return super.setNegativeButton(text, listener);
            }
            @Override public com.google.android.material.dialog.MaterialAlertDialogBuilder
                    setNeutralButton(int textId,
                            android.content.DialogInterface.OnClickListener listener) {
                hasNeutral = true;
                return super.setNeutralButton(textId, listener);
            }
            @Override public com.google.android.material.dialog.MaterialAlertDialogBuilder
                    setNeutralButton(CharSequence text,
                            android.content.DialogInterface.OnClickListener listener) {
                hasNeutral = true;
                return super.setNeutralButton(text, listener);
            }
            private void ensureClose() {
                if (!hasNegative) {
                    hasNegative = true;
                    negativeIsExit = true;
                    super.setNegativeButton(R.string.close, null);
                } else if (!negativeIsExit && !hasNeutral) {
                    // Negative button is an action (e.g. Revoke): the
                    // dialog still gets a plain Close exit beside it.
                    hasNeutral = true;
                    super.setNeutralButton(R.string.close, null);
                }
            }
            @Override public androidx.appcompat.app.AlertDialog create() {
                ensureClose();
                androidx.appcompat.app.AlertDialog dialog = super.create();
                styleDialog(c, dialog);
                return dialog;
            }
            @Override public androidx.appcompat.app.AlertDialog show() {
                ensureClose();
                androidx.appcompat.app.AlertDialog dialog = super.show();
                styleDialog(c, dialog);
                return dialog;
            }
        };
    }
    private static void centerDialog(androidx.appcompat.app.AlertDialog dialog) { try { int titleId = dialog.getContext().getResources().getIdentifier("alertTitle", "id", "com.google.android.material"); android.view.View t = titleId != 0 ? dialog.findViewById(titleId) : dialog.findViewById(android.R.id.title); if (t instanceof android.widget.TextView) { ((android.widget.TextView) t).setGravity(android.view.Gravity.CENTER); if (t.getLayoutParams() != null) { t.getLayoutParams().width = -1; t.requestLayout(); } } for (int which : new int[]{android.content.DialogInterface.BUTTON_NEGATIVE, android.content.DialogInterface.BUTTON_NEUTRAL, android.content.DialogInterface.BUTTON_POSITIVE}) { android.widget.Button b = dialog.getButton(which); if (b != null && b.getParent() instanceof android.widget.LinearLayout) { android.widget.LinearLayout bar = (android.widget.LinearLayout) b.getParent(); bar.setGravity(android.view.Gravity.CENTER_HORIZONTAL); for (int i = 0; i < bar.getChildCount(); i++) { android.view.View child = bar.getChildAt(i); if (child instanceof android.widget.Space) child.setVisibility(android.view.View.GONE); else if (child.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams) { android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) child.getLayoutParams(); lp.width = -2; lp.weight = 0; child.setLayoutParams(lp); } } } } } catch (Exception ignored) {} }     private static void styleDialog(Context c, androidx.appcompat.app.AlertDialog dialog) {
        if (dialog.getWindow() == null) return;
        Appearance appearance = new Appearance(c); android.view.View host = c instanceof android.app.Activity && ((android.app.Activity)c).getWindow()!=null ? ((android.app.Activity)c).getWindow().getDecorView() : dialog.getWindow().getDecorView(); Appearance.Scheme scheme = appearance.schemeForHost(host); // wallpaper/palette from host, not dialog overlay
        int surface = scheme.card;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(c, 28));
        bg.setColor(surface);
        dialog.getWindow().setBackgroundDrawable(bg); android.view.Window win = dialog.getWindow(); win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL); win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND); win.setDimAmount(0.32f); win.setGravity(android.view.Gravity.CENTER); android.view.WindowManager.LayoutParams lp = win.getAttributes(); lp.gravity = android.view.Gravity.CENTER; lp.width = Math.min(c.getResources().getDisplayMetrics().widthPixels - dp(c, 32), dp(c, 560)); lp.height = android.view.WindowManager.LayoutParams.WRAP_CONTENT; win.setAttributes(lp); dialog.setCanceledOnTouchOutside(true);
        dialog.getWindow().getDecorView().post(() ->
                { appearance.tintOnCard(dialog.getWindow().getDecorView(), scheme); centerDialog(dialog); int maxH=(int)(c.getResources().getDisplayMetrics().heightPixels*0.88f); if(dialog.getWindow().getDecorView().getHeight()>maxH){ android.view.WindowManager.LayoutParams capped=dialog.getWindow().getAttributes(); capped.height=maxH; dialog.getWindow().setAttributes(capped); } });
    }
    /** Outlined rounded field, aligned with dialog padding. */
    static LinearLayout field(
            Context c, android.widget.EditText edit, int hint) {
        com.google.android.material.textfield.TextInputLayout layout =
                new com.google.android.material.textfield.TextInputLayout(c, null,
                        com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint(hint);
        // One hint only: the layout's floating label. Callers also set
        // the same hint on the EditText, and both rendering together
        // overlapped inside the outline (Paste chat text dialog).
        edit.setHint(null);
        if (edit.getContentDescription() == null)
            edit.setContentDescription(c.getString(hint));
        layout.setBoxCornerRadii(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        // Field padding standard, RTL/LTR alike: text starts at the
        // start edge with 16dp horizontal / 12dp vertical breathing
        // room inside the outline, never flush to either edge.
        edit.setTextAlignment(android.view.View.TEXT_ALIGNMENT_VIEW_START);
        edit.setPaddingRelative(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        layout.addView(edit);
        LinearLayout wrap = column(c);
        int inset = dp(c, 24);
        wrap.setPaddingRelative(inset, dp(c, 8), inset, 0);
        wrap.addView(layout);
        return wrap;
    }
    static LinearLayout column(Context c) {
        LinearLayout v=new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL); return v;
    }
    static MaterialCardView card(Context c) {
        MaterialCardView card=new MaterialCardView(c);
        card.setRadius(dp(c,20)); card.setCardElevation(0);
        card.setStrokeWidth(dp(c,1));
        card.setStrokeColor(MaterialColors.getColor(card,com.google.android.material.R.attr.colorOutlineVariant));
        card.setTag(CARD_TAG);
        Appearance.Scheme scheme = new Appearance(c).scheme(card);
        card.setCardBackgroundColor(scheme != null ? scheme.card
                : MaterialColors.getColor(card,com.google.android.material.R.attr.colorSurfaceContainerLow));
        if (scheme != null) card.setStrokeColor(scheme.outline);
        return card;
    }
    static LinearLayout section(LinearLayout parent,int title) {
        Context c=parent.getContext(); MaterialCardView card=card(c);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(c,12);
        parent.addView(card,p); LinearLayout body=column(c);
        int pad=dp(c,16); body.setPadding(pad,pad,pad,pad); card.addView(body);
        if(title!=0) { TextView text=new TextView(c); text.setText(title);
            sectionTitle(text);
            LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(-1,-2);
            titleParams.bottomMargin=dp(c,8);body.addView(text,titleParams); }
        return body;
    }
    static LinearLayout.LayoutParams spaced(Context c,int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(c,top);return p;
    }
    static void header(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_PageTitle);
    }
    static void sectionTitle(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_SectionTitle);
    }
    static void rowTitle(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_RowTitle);
    }
    static void body(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_Body);
    }
    static void caption(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_Caption);
        view.setTextColor(MaterialColors.getColor(view,com.google.android.material.R.attr.colorOnSurfaceVariant));
    }
    static void statusLabel(TextView view) {
        view.setTextAppearance(R.style.TextAppearance_BeatDrop_StatusLabel);
        view.setTextColor(MaterialColors.getColor(view,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
    }
    /**
     * Floating centered header on every page: one pill card centered
     * in the page, logo + BeatDrop + page title in a single row,
     * even internal spacing, soft shadow. Returns the title view
     * for dynamic titles (Home).
     */
    static TextView pageHeader(LinearLayout parent, int title) {
        Context c = parent.getContext();
        MaterialCardView pill = card(c);
        pill.setRadius(dp(c, 999));
        pill.setCardElevation(dp(c, 6));
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(c, 18), padV = dp(c, 10);
        row.setPaddingRelative(padH, padV, padH, padV);
        android.widget.ImageView logo = new android.widget.ImageView(c);
        logo.setImageResource(R.drawable.ic_beatdrop);
        logo.setContentDescription(c.getString(R.string.app_name));
        int logoSize = dp(c, 28);
        row.addView(logo, new LinearLayout.LayoutParams(logoSize, logoSize));
        TextView brand = new TextView(c);
        brand.setText(R.string.app_name);
        secondary(brand);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(-2, -2);
        brandParams.setMarginStart(dp(c, 10));
        row.addView(brand, brandParams);
        TextView pageTitle = new TextView(c);
        if (title != 0) pageTitle.setText(title);
        header(pageTitle);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.setMarginStart(dp(c, 12));
        row.addView(pageTitle, titleParams);
        pill.addView(row);
        LinearLayout.LayoutParams pillParams =
                new LinearLayout.LayoutParams(-2, -2);
        pillParams.gravity = Gravity.CENTER_HORIZONTAL;
        pillParams.topMargin = dp(c, 4);
        pillParams.bottomMargin = dp(c, 16);
        parent.addView(pill, pillParams);
        return pageTitle;
    }
    static void secondary(TextView view) {
        body(view);
        view.setTextColor(MaterialColors.getColor(view,com.google.android.material.R.attr.colorOnSurfaceVariant));
    }
    /** Expressive hero surface: primary container, same 20dp shape as cards. */
    static LinearLayout hero(LinearLayout parent) {
        Context c=parent.getContext(); MaterialCardView card=card(c);
        card.setStrokeWidth(0);
        card.setTag(HERO_TAG);
        Appearance.Scheme scheme = new Appearance(c).scheme(card);
        card.setCardBackgroundColor(scheme != null ? scheme.hero
                : MaterialColors.getColor(card,
                com.google.android.material.R.attr.colorPrimaryContainer));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(c,16);
        parent.addView(card,p); LinearLayout body=column(c);
        int pad=dp(c,20); body.setPadding(pad,pad,pad,pad); card.addView(body);
        return body;
    }
    /** Hero sits on primaryContainer; its text must use the paired color. */
    static void onHero(TextView view) {
        view.setTextColor(MaterialColors.getColor(view,
                com.google.android.material.R.attr.colorOnPrimaryContainer));
    }
    static TextView title(Context c,int text) {
        TextView view=new TextView(c); view.setText(text);
        header(view);
        return view;
    }
    static TextView sectionTitle(Context c,int text) {
        TextView view=new TextView(c); view.setText(text);
        sectionTitle(view);
        androidx.core.view.ViewCompat.setAccessibilityHeading(view,true);
        return view;
    }
    static TextView body(Context c,int text) {
        TextView view=new TextView(c); if(text!=0)view.setText(text); secondary(view); return view;
    }
    /** Small state pill; text carries the meaning, color only supports it. */
    static TextView chip(Context c,String text,boolean ready) {
        TextView view=new TextView(c); view.setText(text);
        statusLabel(view);
        int padH=dp(c,10),padV=dp(c,4); view.setPaddingRelative(padH,padV,padH,padV);
        GradientDrawable pill=new GradientDrawable(); pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dp(c,999));
        pill.setColor(MaterialColors.getColor(view, ready
                ? com.google.android.material.R.attr.colorSecondaryContainer
                : com.google.android.material.R.attr.colorSurfaceContainerHighest));
        view.setBackground(pill);
        view.setTag(CHIP_TAG);
        return view;
    }
    static LinearLayout emptyState(LinearLayout parent,int title,int body) {
        Context c=parent.getContext(); LinearLayout card=section(parent,0);
        TextView heading=title(c,title); heading.setGravity(Gravity.CENTER);
        card.addView(heading);
        TextView text=body(c,body); text.setGravity(Gravity.CENTER);
        card.addView(text,spaced(c,6));
        return card;
    }

    /**
     * THE expand standard (docs/DESIGN.md): one header row — title at
     * start, chevron at end — whole row toggles, chevron rotates
     * 0 to 90 degrees in 200ms, content expands under the header.
     * Used everywhere expansion exists (Queue Muse advanced details);
     * never to hide a section that should be redesigned visible
     * (Setup stays fully visible, #218).
     */
    static LinearLayout expandableDetails(LinearLayout parent) {
        return expandableSection(parent, R.string.show_details);
    }
    static LinearLayout expandableSection(LinearLayout parent, int title) {
        Context c=parent.getContext();
        LinearLayout details=column(c);
        details.setVisibility(View.GONE);
        LinearLayout header=new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setClickable(true); header.setFocusable(true);
        header.setContentDescription(c.getString(title));
        android.util.TypedValue ripple=new android.util.TypedValue();
        c.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true);
        header.setBackgroundResource(ripple.resourceId);
        int pad=dp(c,8); header.setPaddingRelative(0,pad,0,pad);
        TextView label=new TextView(c); label.setText(title);
        sectionTitle(label);
        header.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        TextView chevron=new TextView(c); chevron.setText("\u203a");
        secondary(chevron);
        chevron.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,20);
        chevron.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(chevron);
        parent.setLayoutTransition(new android.animation.LayoutTransition());
        header.setOnClickListener(v -> {
            boolean expand=details.getVisibility()!=View.VISIBLE;
            details.setVisibility(expand?View.VISIBLE:View.GONE);
            chevron.animate().rotation(expand?90f:0f).setDuration(200).start();
            header.setContentDescription(c.getString(title));
        });
        parent.addView(header,spaced(c,4));
        parent.addView(details);
        return details;
    }
    static void weighted(LinearLayout row,View v) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.topMargin=dp(row.getContext(),8);
        if(row.getChildCount()>0)p.setMarginStart(dp(row.getContext(),8));
        row.addView(v,p);
    }
}
