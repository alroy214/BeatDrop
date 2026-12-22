package com.alroy.beatdrop;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Small in-process native entry, no camera permissions or capture interception. */
public final class CameraEventButton {
    private static final String TAG = "BeatDropCamera";
    private static final ExecutorService EVENTS = Executors.newSingleThreadExecutor();
    private static final WeakHashMap<Activity, Binding> ACTIVE = new WeakHashMap<>();
    private CameraEventButton() {}

    private static boolean allowed(Activity a) {
        KeyguardManager keyguard = a.getSystemService(KeyguardManager.class);
        return keyguard != null && CameraEventPolicy.allowed(a.getPackageName(),
                a.getIntent() == null ? null : a.getIntent().getAction(), keyguard.isKeyguardLocked());
    }

    public static void attach(Activity a, String owner) {
        if (!PhotosSettingsAnchor.owner(owner) || !allowed(a) || a.isFinishing() || a.isDestroyed()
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
        ImageButton button;
        boolean closed, updating, recheckScheduled;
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
        // Transient host states (a zoom/focus control crossing the slot, a
        // dialog taking the window, the keyguard) must not delete the button
        // for the rest of the camera session: a static camera UI may never
        // relayout again. Hide instead and recheck until the slot is free;
        // detach on pause still ends the binding outright.
        void hide(String reason) {
            if (button != null) button.setVisibility(View.INVISIBLE);
            log(reason);
            if (!closed && !recheckScheduled) {
                recheckScheduled = true;
                decor.postDelayed(() -> { recheckScheduled = false; onGlobalLayout(); }, 1500);
            }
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
                if (!allowed(activity)) { hide("NOT_ALLOWED"); return; }
                View content = activity.findViewById(android.R.id.content);
                if (!(content instanceof FrameLayout host) || !host.isShown()) {
                    hide("NO_CONTENT_HOST"); return;
                }
                Rect bounds = new Rect();
                if (!host.getGlobalVisibleRect(bounds) || host.getWidth() == 0) {
                    hide("NO_HOST_BOUNDS"); return;
                }
                Rect screen = new Rect();
                if (!decor.getGlobalVisibleRect(screen)) { hide("NO_SCREEN_BOUNDS"); return; }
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
                if (!usable.intersect(screen)) { hide("NO_USABLE_AREA"); return; }
                List<CameraEventPolicy.Area> controls = new ArrayList<>();
                collect(host, host, bounds, controls);
                CameraEventPolicy.Area area = CameraEventPolicy.position(
                        new CameraEventPolicy.Area(usable.left-bounds.left, usable.top-bounds.top,
                                usable.right-bounds.left, usable.bottom-bounds.top),
                        dp(48), dp(48), dp(8), controls, activity.getPackageName());
                if (area == null) { hide("NO_SAFE_SLOT"); return; }
                if (button != null && button.getParent() != host) remove();
                if (button == null) {
                    button = new ImageButton(activity);
                    button.setContentDescription("BeatDrop event mode");
                    button.setImageDrawable(new EventIcon());
                    button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    button.setPadding(dp(8), dp(8), dp(8), dp(8));
                    button.setClickable(true);
                    button.setFocusable(true);
                    button.setElevation(dp(8));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(0xDC363636);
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
                    if (button.getVisibility() != View.VISIBLE) {
                        button.setVisibility(View.VISIBLE);
                        log("INSERTED");
                    }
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
        boolean starting;
        void open() {
            Log.i(TAG, "CLICK");
            if (starting) { Log.i(TAG, "CLICK_DROPPED=starting"); return; }
            if (!allowed(activity)) { Log.i(TAG, "CLICK_DROPPED=not-allowed"); return; }
            // Pixel Camera and Camera Go alike: ask BeatDrop's trusted broker for its one-use start
            // command off the UI thread, then send it from this visible
            // window. No Activity launch or permission prompt as a fallback.
            starting = true;
            try {
                EVENTS.execute(() -> {
                    PendingIntent command = null;
                    try {
                        Uri uri = new Uri.Builder().scheme("content")
                                .authority(owner + CameraEventPolicy.BROKER_SUFFIX).build();
                        try {
                            activity.getContentResolver().takePersistableUriPermission(uri,
                                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                            | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        } catch (SecurityException ignored) {
                            // No grant yet: the call below fails closed.
                        }
                        Bundle response = activity.getContentResolver().call(
                                uri, CameraEventPolicy.ISSUE_START, null, null);
                        if (response != null) {
                            Object value = response.get(CameraEventPolicy.START_COMMAND);
                            if (value instanceof PendingIntent candidate
                                    && owner.equals(candidate.getCreatorPackage()))
                                command = candidate;
                        }
                    } catch (IllegalArgumentException | SecurityException e) {
                        // Broker absent or caller untrusted: fail closed below.
                        Log.i(TAG, "BROKER_CALL_FAILED=" + e.getClass().getSimpleName()
                                + " owner=" + owner + " msg=" + e.getMessage());
                    }
                    PendingIntent issued = command;
                    activity.runOnUiThread(() -> {
                        if (issued != null) sendWhenFocused(issued, 24);
                        else requestViaBroadcast();
                    });
                });
            } catch (RejectedExecutionException e) {
                starting = false;
                Log.i(TAG, "CLICK_DROPPED=executor");
                unavailable();
            }
        }
        // Package visibility can hide BeatDrop's provider from the camera
        // process entirely. An explicit ordered broadcast still reaches
        // BeatDrop's receiver, which verifies the sender the same way and
        // returns the one-use command in the result extras.
        void requestViaBroadcast() {
            android.content.Intent request = new android.content.Intent(
                    CameraEventPolicy.ISSUE_START_ACTION)
                    .setClassName(owner, "com.alroy.beatdrop.CameraEventStartReceiver");
            android.content.BroadcastReceiver result =
                    new android.content.BroadcastReceiver() {
                        @Override public void onReceive(android.content.Context context,
                                android.content.Intent intent) {
                            PendingIntent command = null;
                            Bundle extras = getResultExtras(false);
                            if (extras != null) {
                                Object value = extras.get(CameraEventPolicy.START_COMMAND);
                                if (value instanceof PendingIntent candidate
                                        && owner.equals(candidate.getCreatorPackage()))
                                    command = candidate;
                            }
                            Log.i(TAG, command == null
                                    ? "BROKER_BROADCAST_EMPTY" : "BROKER_BROADCAST_ISSUED");
                            sendWhenFocused(command, 24);
                        }
                    };
            try {
                activity.sendOrderedBroadcast(request, null, result, null,
                        Activity.RESULT_CANCELED, null, null);
            } catch (SecurityException e) {
                Log.i(TAG, "BROKER_BROADCAST_FAILED=" + e.getClass().getSimpleName());
                sendWhenFocused(null, 0);
            }
        }
        // A system dialog or compat tooltip can hold window focus for a few
        // seconds around the tap. The issued command is one-use and short
        // lived, so retry briefly while the camera stays resumed and
        // allowed, then fail closed exactly as before.
        void sendWhenFocused(PendingIntent issued, int attemptsLeft) {
            if (closed || activity.isFinishing() || activity.isDestroyed()) {
                starting = false;
                Log.i(TAG, "CLICK_DROPPED=closed");
                return;
            }
            if (!allowed(activity)) {
                starting = false;
                Log.i(TAG, "CLICK_DROPPED=not-allowed");
                return;
            }
            if (issued == null) {
                starting = false;
                Log.i(TAG, "CLICK_DROPPED=broker-null");
                unavailable();
                return;
            }
            if (!activity.hasWindowFocus()) {
                if (attemptsLeft > 0) {
                    decor.postDelayed(() -> sendWhenFocused(issued, attemptsLeft - 1), 250);
                } else {
                    starting = false;
                    Log.i(TAG, "CLICK_DROPPED=no-focus");
                    unavailable();
                }
                return;
            }
            try {
                issued.send();
                Log.i(TAG, "START_SENT");
            } catch (PendingIntent.CanceledException | SecurityException e) {
                Log.i(TAG, "CLICK_DROPPED=send-" + e.getClass().getSimpleName());
                unavailable();
            } finally {
                starting = false;
            }
        }
        private void unavailable() {
            Toast.makeText(activity, "BeatDrop not ready", Toast.LENGTH_SHORT).show();
        }
    }
}
