package com.alroy.beatdrop;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Small in-process native entry, no camera permissions or capture interception. */
public final class CameraEventButton {
    private static final String TAG = "BeatDropCamera";
    private static final WeakHashMap<Activity, Binding> ACTIVE = new WeakHashMap<>();
    private CameraEventButton() {}

    private static boolean allowed(Activity a, String owner) {
        if (CameraEventPolicy.PREVIEW.equals(owner) && Build.VERSION.SDK_INT < 34) return false;
        KeyguardManager keyguard = a.getSystemService(KeyguardManager.class);
        return keyguard != null && CameraEventPolicy.allowed(a.getPackageName(),
                a.getIntent() == null ? null : a.getIntent().getAction(), keyguard.isKeyguardLocked(), owner);
    }

    public static void attach(Activity a, String owner) {
        if (!PhotosSettingsAnchor.owner(owner) || !allowed(a, owner) || a.isFinishing() || a.isDestroyed()
                || ACTIVE.containsKey(a)) return;
        Binding binding = new Binding(a, owner);
        ACTIVE.put(a, binding);
        binding.decor.addOnAttachStateChangeListener(binding);
        binding.decor.getViewTreeObserver().addOnGlobalLayoutListener(binding);
        binding.decor.post(binding::onGlobalLayout);
    }
    public static void detach(Activity a) {
        Binding binding = ACTIVE.remove(a);
        if (binding != null) binding.close();
    }

    // BeatDrop's own launcher foreground, in white. No host resource lookup.
    private static final class EventIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path waveform = new Path();
        private final Path corners = new Path();
        EventIcon() {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            waveform.moveTo(9, 25);
            waveform.lineTo(15, 25);
            waveform.lineTo(18, 17);
            waveform.lineTo(23, 32);
            waveform.lineTo(28, 13);
            waveform.lineTo(32, 25);
            waveform.lineTo(39, 25);
            corners.moveTo(32, 7);
            corners.lineTo(39, 7);
            corners.lineTo(39, 14);
            corners.moveTo(9, 34);
            corners.lineTo(9, 41);
            corners.lineTo(16, 41);
        }
        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width() / 48f, bounds.height() / 48f);
            paint.setStrokeWidth(2.7f);
            canvas.drawPath(waveform, paint);
            paint.setStrokeWidth(2.1f);
            canvas.drawPath(corners, paint);
            canvas.restore();
        }
        @Override public int getIntrinsicWidth() { return 48; }
        @Override public int getIntrinsicHeight() { return 48; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Binding implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        final Activity activity;
        final String owner;
        final View decor;
        View button;
        boolean preview() { return CameraEventPolicy.PREVIEW.equals(owner); }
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
            decor.removeOnAttachStateChangeListener(this);
            if (decor.getViewTreeObserver().isAlive())
                decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            remove();
        }
        int dp(int n) { return Math.round(n * decor.getResources().getDisplayMetrics().density); }
        @Override public void onGlobalLayout() {
            if (closed || updating || !decor.isAttachedToWindow()) return;
            updating = true;
            try {
                if (!allowed(activity, owner)) { remove(); return; }
                View content = activity.findViewById(android.R.id.content);
                if (!(content instanceof FrameLayout host) || !host.isShown()) {
                    remove(); log("NO_CONTENT_HOST"); return;
                }
                Rect bounds = new Rect();
                if (!host.getGlobalVisibleRect(bounds) || host.getWidth() == 0) return;
                Rect screen = new Rect();
                if (!decor.getGlobalVisibleRect(screen)) return;
                WindowInsets insets = decor.getRootWindowInsets();
                if (insets != null) {
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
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
                List<CameraEventPolicy.Area> controls = new ArrayList<>();
                collect(host, host, bounds, controls);
                CameraEventPolicy.Area viewport = new CameraEventPolicy.Area(
                        usable.left-bounds.left, usable.top-bounds.top,
                        usable.right-bounds.left, usable.bottom-bounds.top);
                CameraEventPolicy.Area area = preview()
                        ? CameraEventPolicy.previewPosition(viewport, dp(48), dp(48), dp(8), controls)
                        : CameraEventPolicy.position(viewport, dp(80), dp(48), dp(8), controls);
                if (area == null) { remove(); log("NO_SAFE_SLOT"); return; }
                if (button != null && button.getParent() != host) remove();
                if (button == null) {
                    if (preview()) {
                        ImageButton image = new ImageButton(activity);
                        image.setImageDrawable(new EventIcon());
                        image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                        image.setPadding(dp(8), dp(8), dp(8), dp(8));
                        button = image;
                    } else {
                        TextView label = new TextView(activity);
                        label.setText("BeatDrop");
                        label.setTextColor(Color.WHITE);
                        label.setTextSize(13);
                        label.setGravity(Gravity.CENTER);
                        button = label;
                    }
                    button.setContentDescription("BeatDrop event mode");
                    button.setClickable(true);
                    button.setFocusable(true);
                    button.setElevation(dp(8));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(preview() ? 0xDC363636 : 0xDC202124);
                    bg.setCornerRadius(dp(24));
                    bg.setStroke(dp(1), 0xAAFFFFFF);
                    button.setBackground(bg);
                    button.setOnClickListener(v -> open());
                    host.addView(button, params(area));
                    log("INSERTED");
                } else {
                    FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) button.getLayoutParams();
                    if (p.leftMargin != area.left() || p.topMargin != area.top())
                        button.setLayoutParams(params(area));
                    if (host.indexOfChild(button) != host.getChildCount()-1) button.bringToFront();
                }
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
        void collect(View v, View host, Rect bounds, List<CameraEventPolicy.Area> out) {
            if (v == button || !v.isShown() || v.getAlpha() <= 0f) return;
            Rect r = new Rect();
            if (!v.getGlobalVisibleRect(r)) return;
            // Ignore the full-screen tap-to-focus preview, but not its smaller controls.
            if (v != host && (v.isClickable() || v.isLongClickable())
                    && r.width() < bounds.width()*0.85f && r.height() < bounds.height()*0.85f)
                out.add(new CameraEventPolicy.Area(r.left-bounds.left, r.top-bounds.top,
                        r.right-bounds.left, r.bottom-bounds.top));
            if (v instanceof ViewGroup g)
                for (int i=0;i<g.getChildCount();i++) collect(g.getChildAt(i), host, bounds, out);
        }
        void open() {
            if (!allowed(activity, owner)) return;
            if (preview()) {
                if (Build.VERSION.SDK_INT < 34) return;
                // Share caller identity only with the exact BeatDrop component. No caller extra or token.
                Intent start = new Intent("com.alroy.beatdrop.REQUEST_EVENT_START")
                        .setClassName(owner, "com.alroy.beatdrop.ExternalEventStartReceiver");
                try {
                    activity.sendBroadcast(start, null,
                            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
                }
                catch (SecurityException unavailable) { /* No activity, prompt, or retry fallback. */ }
                return;
            }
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
