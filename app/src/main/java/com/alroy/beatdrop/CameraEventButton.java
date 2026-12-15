package com.alroy.beatdrop;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

/** In-process camera entry; never intercepts the shutter or recording. */
public final class CameraEventButton {
    private static final String TAG = "BeatDropCamera";
    private static final WeakHashMap<Activity, Binding> ACTIVE = new WeakHashMap<>();
    private CameraEventButton() {}

    private static boolean allowed(Activity a) {
        KeyguardManager keyguard = a.getSystemService(KeyguardManager.class);
        return keyguard != null && CameraEventPolicy.allowed(a.getPackageName(),
                a.getIntent() == null ? null : a.getIntent().getAction(), keyguard.isKeyguardLocked());
    }

    public static void attach(Activity a, String owner) {
        if (!ProviderActionPolicy.owner(owner) || !allowed(a) || a.isFinishing() || a.isDestroyed()
                || ACTIVE.containsKey(a)) return;
        Binding binding = new Binding(a, owner);
        ACTIVE.put(a, binding);
        binding.decor.addOnAttachStateChangeListener(binding);
        binding.decor.getViewTreeObserver().addOnGlobalLayoutListener(binding);
        binding.decor.post(binding.tick);
    }
    public static void detach(Activity a) {
        Binding binding = ACTIVE.remove(a);
        if (binding != null) binding.close();
    }

    private static String name(View view) {
        if (view.getId() == View.NO_ID) return "";
        try { return view.getResources().getResourceEntryName(view.getId()).toLowerCase(Locale.ROOT); }
        catch (RuntimeException e) { return ""; }
    }
    private static String normalized(CharSequence value) {
        return value == null ? "" : value.toString().strip().toLowerCase(Locale.ROOT);
    }
    private static boolean oneOf(String value, String... values) {
        for (String candidate : values) if (candidate.equals(value)) return true;
        return false;
    }
    private static CameraEventPolicy.Area area(Rect r) {
        return new CameraEventPolicy.Area(r.left, r.top, r.right, r.bottom);
    }

    /** Original ic_beatdrop foreground paths, drawn in white without the launcher tile. */
    private static final class LogoButton extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path waveform = new Path(), corners = new Path();
        int gray;
        LogoButton(Activity context, int color) {
            super(context);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            waveform.moveTo(9,25); waveform.lineTo(15,25); waveform.lineTo(18,17);
            waveform.lineTo(23,32); waveform.lineTo(28,13); waveform.lineTo(32,25);
            waveform.lineTo(39,25);
            corners.moveTo(32,7); corners.lineTo(39,7); corners.lineTo(39,14);
            corners.moveTo(9,34); corners.lineTo(9,41); corners.lineTo(16,41);
            setGray(color);
            setContentDescription("BeatDrop event mode");
            setFocusable(true);
        }
        void setGray(int color) {
            if (gray == color && getBackground() != null) return;
            gray = color;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(color);
            setBackground(bg);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight()) * .65f;
            canvas.save();
            canvas.translate((getWidth()-size)/2f, (getHeight()-size)/2f);
            canvas.scale(size/48f, size/48f);
            paint.setStrokeWidth(2.7f); canvas.drawPath(waveform, paint);
            paint.setStrokeWidth(2.1f); canvas.drawPath(corners, paint);
            canvas.restore();
        }
    }

    private static final class Scan {
        final List<CameraEventPolicy.Area> controls = new ArrayList<>();
        View settings;
        Rect settingsRect;
        boolean videoSelected, start, recording, photo;
        CameraEventPolicy.Mode mode() {
            return CameraEventPolicy.mode(videoSelected, start, recording, photo);
        }
    }

    private static final class Binding implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        final Activity activity;
        final String owner;
        final View decor;
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (closed) return;
                refresh();
                if (!closed) decor.postDelayed(this, 250);
            }
        };
        LogoButton button;
        boolean closed, updating;
        String last = "";
        Binding(Activity a, String pkg) { activity = a; owner = pkg; decor = a.getWindow().getDecorView(); }
        void log(String msg) {
            if (!msg.equals(last)) { last = msg; Log.i(TAG, msg); }
        }
        @Override public void onViewAttachedToWindow(View v) {}
        @Override public void onViewDetachedFromWindow(View v) { detach(activity); }
        void remove() {
            if (button != null && button.getParent() instanceof ViewGroup parent) parent.removeView(button);
            button = null;
        }
        void close() {
            closed = true;
            decor.removeCallbacks(tick);
            decor.removeOnAttachStateChangeListener(this);
            if (decor.getViewTreeObserver().isAlive())
                decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            remove();
        }
        int dp(int n) { return Math.round(n * decor.getResources().getDisplayMetrics().density); }
        @Override public void onGlobalLayout() { refresh(); }

        void scan(View v, View host, Rect bounds, Scan s) {
            if (v == button || !v.isShown() || v.getAlpha() <= 0f) return;
            Rect r = new Rect();
            if (!v.getGlobalVisibleRect(r)) return;
            String id = name(v);
            String desc = normalized(v.getContentDescription());
            String label = v instanceof TextView tv ? normalized(tv.getText()) : "";
            boolean selected = v.isSelected() || v.isActivated()
                    || (v instanceof Checkable c && c.isChecked());
            boolean video = oneOf(id, "video", "video_mode", "mode_video", "video_mode_button")
                    || oneOf(desc, "video", "\u05d5\u05d9\u05d3\u05d0\u05d5")
                    || oneOf(label, "video", "\u05d5\u05d9\u05d3\u05d0\u05d5");
            if (video && (selected || (v.getParent() instanceof View p && p.isSelected())))
                s.videoSelected = true;
            if (v.isEnabled() && oneOf(desc, "start recording", "record video", "start video recording",
                    "start video", "\u05d4\u05ea\u05d7\u05dc\u05ea \u05d4\u05e7\u05dc\u05d8\u05d4",
                    "\u05d4\u05ea\u05d7\u05dc \u05d4\u05e7\u05dc\u05d8\u05d4")) s.start = true;
            if (oneOf(desc, "take photo", "take picture", "capture photo", "take a photo",
                    "\u05e6\u05d9\u05dc\u05d5\u05dd \u05ea\u05de\u05d5\u05e0\u05d4")
                    || (selected && (oneOf(id, "photo_mode", "mode_photo", "camera_mode")
                    || oneOf(label, "photo", "\u05ea\u05de\u05d5\u05e0\u05d4")))) s.photo = true;
            if (oneOf(desc, "stop recording", "stop video recording", "pause recording", "resume recording",
                    "stop video", "pause video recording", "resume video recording",
                    "\u05e2\u05e6\u05d9\u05e8\u05ea \u05d4\u05e7\u05dc\u05d8\u05d4",
                    "\u05d4\u05e9\u05d4\u05d9\u05d9\u05ea \u05d4\u05e7\u05dc\u05d8\u05d4",
                    "\u05d4\u05de\u05e9\u05da \u05d4\u05e7\u05dc\u05d8\u05d4")
                    || oneOf(id, "pause_recording_button", "resume_recording_button", "stop_recording_button")
                    || ((id.contains("recording_time") || id.contains("recording_timer"))
                    && label.matches("[0-9]{1,2}:[0-9]{2}(:[0-9]{2})?"))) s.recording = true;
            boolean small = v != host && r.width() < bounds.width()*.85f
                    && r.height() < bounds.height()*.85f;
            if (small && (v.isClickable() || v.isLongClickable())) s.controls.add(area(r));
            boolean settings = oneOf(desc, "settings", "camera settings", "quick settings", "more settings",
                    "\u05d4\u05d2\u05d3\u05e8\u05d5\u05ea", "\u05d4\u05d2\u05d3\u05e8\u05d5\u05ea \u05de\u05e6\u05dc\u05de\u05d4")
                    || oneOf(id, "settings", "settings_button", "settings_toggle", "quick_settings",
                    "quick_settings_button", "settings_icon", "settings_chip", "camera_settings_button",
                    "settings_toggle_button", "mode_settings_button");
            if (settings) {
                View anchor = v;
                while (!anchor.isClickable() && anchor.getParent() instanceof View p && p != host) anchor = p;
                Rect a = new Rect();
                if (anchor.isClickable() && anchor.getGlobalVisibleRect(a)
                        && a.width() >= dp(28) && a.height() >= dp(28)
                        && a.width() <= dp(100) && a.height() <= dp(100)
                        && a.left >= bounds.centerX() && a.top >= bounds.top + bounds.height()*3/4
                        && (s.settingsRect == null || a.bottom > s.settingsRect.bottom)) {
                    s.settings = anchor;
                    s.settingsRect = a;
                }
            }
            if (v instanceof ViewGroup g)
                for (int i=0; i<g.getChildCount(); i++) scan(g.getChildAt(i), host, bounds, s);
        }

        int settingsGray(View settings) {
            int fallback = 0xff353535;
            if (settings.getBackground() instanceof ColorDrawable c && Color.alpha(c.getColor()) >= 64)
                return c.getColor();
            if (settings.getBackground() instanceof GradientDrawable g) {
                ColorStateList color = g.getColor();
                if (color != null && Color.alpha(color.getDefaultColor()) >= 64) return color.getDefaultColor();
            }
            return fallback;
        }

        void refresh() {
            if (closed || updating || !decor.isAttachedToWindow()) return;
            updating = true;
            try {
                if (!allowed(activity) || !decor.hasWindowFocus()) { remove(); return; }
                View content = activity.findViewById(android.R.id.content);
                if (!(content instanceof FrameLayout host) || !host.isShown()) {
                    remove(); log("NO_CONTENT_HOST"); return;
                }
                Rect bounds = new Rect(), screen = new Rect();
                if (!host.getGlobalVisibleRect(bounds) || !decor.getGlobalVisibleRect(screen)) {
                    remove(); return;
                }
                WindowInsets insets = decor.getRootWindowInsets();
                if (insets != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets safe = insets.getInsetsIgnoringVisibility(
                                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                        screen.left += safe.left; screen.top += safe.top;
                        screen.right -= safe.right; screen.bottom -= safe.bottom;
                    } else {
                        screen.left += insets.getStableInsetLeft(); screen.top += insets.getStableInsetTop();
                        screen.right -= insets.getStableInsetRight(); screen.bottom -= insets.getStableInsetBottom();
                    }
                }
                Rect usable = new Rect(bounds);
                if (!usable.intersect(screen)) { remove(); return; }
                Scan s = new Scan();
                scan(host, host, bounds, s);
                CameraEventPolicy.Mode mode = s.mode();
                if (mode == CameraEventPolicy.Mode.HIDDEN) { remove(); log("MODE_HIDDEN"); return; }
                if (s.settings == null) { remove(); log("NO_SETTINGS_ANCHOR mode=" + mode); return; }
                CameraEventPolicy.Area slot = CameraEventPolicy.mirror(area(bounds), area(usable),
                        area(s.settingsRect), s.controls);
                if (slot == null) { remove(); log("MIRROR_OCCUPIED_OR_OUTSIDE mode=" + mode); return; }
                CameraEventPolicy.Area local = new CameraEventPolicy.Area(slot.left()-bounds.left,
                        slot.top()-bounds.top, slot.right()-bounds.left, slot.bottom()-bounds.top);
                if (button != null && button.getParent() != host) remove();
                if (button == null) {
                    button = new LogoButton(activity, settingsGray(s.settings));
                    button.setOnClickListener(v -> open());
                    host.addView(button, params(local));
                } else {
                    button.setGray(settingsGray(s.settings));
                    FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) button.getLayoutParams();
                    if (p.leftMargin != local.left() || p.topMargin != local.top()
                            || p.width != local.right()-local.left() || p.height != local.bottom()-local.top())
                        button.setLayoutParams(params(local));
                }
                boolean ready = mode == CameraEventPolicy.Mode.VIDEO_READY;
                button.setEnabled(ready);
                button.setClickable(ready);
                if (host.indexOfChild(button) != host.getChildCount()-1) button.bringToFront();
                log("BOTTOM_BAR mode=" + mode + " anchor=" + name(s.settings));
            } catch (RuntimeException e) {
                remove(); log("INSERTION_ERROR=" + e.getClass().getSimpleName());
            } finally { updating = false; }
        }
        @android.annotation.SuppressLint("RtlHardcoded")
        FrameLayout.LayoutParams params(CameraEventPolicy.Area a) {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(a.right()-a.left(),
                    a.bottom()-a.top(), Gravity.TOP | Gravity.LEFT);
            p.leftMargin = a.left(); p.topMargin = a.top();
            return p;
        }

        void open() {
            // Re-read the live camera state at the point of activation; never trust the previous frame.
            refresh();
            if (closed || !allowed(activity) || button == null || !button.isEnabled()
                    || !decor.hasWindowFocus()) return;
            Intent i = new Intent("com.alroy.beatdrop.OPEN_EVENT")
                    .setClassName(owner, "com.alroy.beatdrop.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { activity.startActivity(i); }
            catch (android.content.ActivityNotFoundException | SecurityException e) {
                Toast.makeText(activity, "BeatDrop unavailable", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
