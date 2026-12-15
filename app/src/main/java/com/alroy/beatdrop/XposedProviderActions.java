package com.alroy.beatdrop;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Experimental, in-process UI adapter. Never runs without an explicit BeatDrop
 * startActivityForResult request. No private provider method signatures assumed.
 * A missing UI match is failure, not a reason to guess.
 */
public final class XposedProviderActions {
    public static final String OP = "com.alroy.beatdrop.OP";
    public static final String NUMBER = "com.alroy.beatdrop.NUMBER";
    public static final String LINK = "com.alroy.beatdrop.LINK";
    public static final String MESSAGE = "com.alroy.beatdrop.MESSAGE";
    public static final String PHOTOS = "create_photos_link";
    public static final String SEND = "submit_whatsapp_draft";
    public static final int PHOTOS_REQUEST = 81;
    public static final int WHATSAPP_REQUEST = 82;
    private static final long LIMIT_MS = 20_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Session active;

    private XposedProviderActions() {}
    private static final class Session {
        final Activity activity;
        final String operation, uri, number, link, message, caller;
        final long deadline = SystemClock.elapsedRealtime() + LIMIT_MS;
        int phase;
        Session(Activity a, String operation) {
            activity = a; this.operation = operation;
            Intent i = a.getIntent();
            uri = i.getDataString(); number = i.getStringExtra(NUMBER); link = i.getStringExtra(LINK);
            message = i.hasExtra(MESSAGE) ? i.getStringExtra(MESSAGE) : link;
            caller = a.getCallingPackage();
        }
        boolean same() {
            return !activity.isFinishing() && !activity.isDestroyed()
                    && uri.equals(activity.getIntent().getDataString())
                    && caller.equals(activity.getCallingPackage());
        }
    }
    public static void resume(Activity a) {
        if (Looper.myLooper() != Looper.getMainLooper() || a.getIntent() == null) return;
        Intent intent = a.getIntent();
        if (!Intent.ACTION_VIEW.equals(intent.getAction())) return;
        String op = intent.getStringExtra(OP);
        if (!PHOTOS.equals(op) && !SEND.equals(op)) return;
        // Consume command before any operation: no replay after rotation or process restart.
        intent.removeExtra(OP);
        if (!ProviderActionPolicy.owner(a.getCallingPackage())) return;
        Session s = new Session(a, op);
        String target = a.getPackageName();
        if (PHOTOS.equals(op)) {
            if (!ProviderActionPolicy.PHOTOS.equals(target) || !ProviderActionPolicy.photos(s.caller,s.uri)) return;
        } else if (!(ProviderActionPolicy.WHATSAPP.equals(target) || ProviderActionPolicy.BUSINESS.equals(target))
                || !ProviderActionPolicy.draft(s.caller,s.uri,s.number,s.link,s.message)) return;
        if (active != null) cancel(active.activity);
        active = s;
        MAIN.postDelayed(() -> step(s), 500);
    }
    public static void cancel(Activity a) {
        Session s = active;
        if (s != null && s.activity == a) {
            active = null;
            a.setResult(Activity.RESULT_CANCELED);
        }
    }
    private static void step(Session s) {
        if (active != s) return;
        try {
            if (!s.same() || SystemClock.elapsedRealtime() >= s.deadline) { cancel(s.activity); return; }
            if (s.activity.hasWindowFocus()) {
                View root = s.activity.getWindow().getDecorView();
                if (PHOTOS.equals(s.operation)) {
                    if (s.phase == 0 && uniqueLabel(root, "Backed up", false) != null) {
                        View share = uniqueLabel(root, "Share", true);
                        if (share != null) {
                            s.phase = 1;
                            if (!share.performClick()) { cancel(s.activity); return; }
                        }
                    } else if (s.phase == 1) {
                        View create = uniqueLabel(root, "Create link", true);
                        if (create != null) {
                            // Accept a clipboard output only after this exact, authorized button press.
                            s.phase = 2;
                            if (!create.performClick()) { cancel(s.activity); return; }
                        }
                    }
                } else if (s.phase == 0 && verifiedHeader(root, s.number) && verifiedDraft(root, s.link, s.message)) {
                    View send = uniqueLabel(root, "Send", true);
                    if (send != null) {
                        s.phase = 1; active = null; // Never retry, even if the result is ambiguous.
                        boolean accepted = send.performClick();
                        s.activity.setResult(accepted ? Activity.RESULT_FIRST_USER : Activity.RESULT_CANCELED);
                        return; // A click is not delivery. User must review the real chat.
                    }
                }
            }
            if (active == s) MAIN.postDelayed(() -> step(s), 350);
        } catch (RuntimeException failure) { cancel(s.activity); }
    }
    /** Observes only a provider clipboard WRITE resulting from the authorized Create link step.
     * Never calls getPrimaryClip, never stores unrelated clipboard content. */
    public static void clipboard(ClipData data) {
        if (Looper.myLooper() != Looper.getMainLooper()) return; // no cross-thread capture or retention
        Session s = active;
        if (s == null || !PHOTOS.equals(s.operation) || s.phase != 2 || !s.same()
                || !s.activity.hasWindowFocus() || SystemClock.elapsedRealtime() >= s.deadline
                || data == null || data.getItemCount() != 1) return;
        CharSequence text = data.getItemAt(0).getText();
        if (text == null) return;
        final String link;
        try { link = PhotosLink.validate(text.toString()); }
        catch (IllegalArgumentException failure) { return; }
        active = null;
        s.activity.setResult(Activity.RESULT_OK, new Intent().putExtra(LINK,link));
        // Return only from the still-focused activity originally opened by BeatDrop.
        s.activity.finish();
    }
    private static boolean visible(View v) {
        return v.isShown() && v.isEnabled() && v.getGlobalVisibleRect(new Rect());
    }
    private static void collect(View v, List<View> out) {
        if (!visible(v)) return;
        out.add(v);
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) collect(g.getChildAt(i),out);
    }
    private static List<View> visibleViews(View root) {
        List<View> result = new ArrayList<>(); collect(root,result); return result;
    }
    private static boolean label(View v, String expected) {
        return expected.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())
                || (v instanceof TextView t && expected.contentEquals(t.getText()));
    }
    private static View uniqueLabel(View root, String expected, boolean clickable) {
        View found = null;
        for (View v : visibleViews(root)) if ((!clickable || v.isClickable()) && label(v,expected)) {
            if (found != null) return null;
            found = v;
        }
        return found;
    }
    private static boolean verifiedHeader(View root, String number) {
        int matches = 0;
        for (View v : visibleViews(root)) if (v instanceof TextView t && !(v instanceof EditText) && v.getId() != View.NO_ID) {
            try {
                String id = v.getResources().getResourceEntryName(v.getId());
                // Deliberately narrow candidate view ID: unknown/new layouts require verification.
                if ("conversation_contact_name".equals(id) && ProviderActionPolicy.recipient(t.getText().toString(),number)) matches++;
            } catch (android.content.res.Resources.NotFoundException ignored) { /* Not a recognized header. */ }
        }
        return matches == 1;
    }
    private static boolean verifiedDraft(View root, String link, String message) {
        int matches = 0;
        for (View v : visibleViews(root)) if (v instanceof EditText e
                && ProviderActionPolicy.sameMessage(e.getText().toString(),link,message)) matches++;
        return matches == 1;
    }
}
