package com.alroy.beatdrop;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PendingIntent;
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

/** Small in-process native entry, no camera permissions or capture interception. */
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
            // Direct start, no dialog: bind BeatDrop's broker service, get
            // its one-use start command, send it from this visible window.
            starting = true;
            android.content.Intent request = new android.content.Intent()
                    .setClassName(owner, "com.alroy.beatdrop.CameraEventStartService");
            android.content.ServiceConnection connection =
                    new android.content.ServiceConnection() {
                        @Override public void onServiceConnected(
                                android.content.ComponentName name, android.os.IBinder service) {
                            PendingIntent command = null;
                            android.os.Parcel data = android.os.Parcel.obtain();
                            android.os.Parcel reply = android.os.Parcel.obtain();
                            try {
                                service.transact(android.os.IBinder.FIRST_CALL_TRANSACTION,
                                        data, reply, 0);
                                reply.readException();
                                @SuppressWarnings("deprecation")
                                PendingIntent issued = reply.readParcelable(
                                        PendingIntent.class.getClassLoader());
                                command = issued;
                            } catch (android.os.RemoteException | RuntimeException e) {
                                Log.i(TAG, "BROKER_BIND_FAILED=" + e.getClass().getSimpleName());
                            } finally {
                                data.recycle();
                                reply.recycle();
                                try { activity.unbindService(this); }
                                catch (IllegalArgumentException ignored) {}
                            }
                            if (command != null && !owner.equals(command.getCreatorPackage()))
                                command = null;
                            send(command);
                        }
                        @Override public void onServiceDisconnected(
                                android.content.ComponentName name) {}
                        @Override public void onBindingDied(
                                android.content.ComponentName name) {
                            Log.i(TAG, "BROKER_BIND_DIED");
                            send(null);
                        }
                        @Override public void onNullBinding(
                                android.content.ComponentName name) {
                            Log.i(TAG, "BROKER_BIND_NULL");
                            send(null);
                        }
                    };
            try {
                if (!activity.bindService(request, connection,
                        android.content.Context.BIND_AUTO_CREATE)) {
                    Log.i(TAG, "BROKER_BIND_REFUSED");
                    send(null);
                }
            } catch (SecurityException e) {
                Log.i(TAG, "BROKER_BIND_FAILED=" + e.getClass().getSimpleName());
                send(null);
            }
        }
        void send(PendingIntent issued) {
            starting = false;
            if (issued == null || closed || activity.isFinishing() || activity.isDestroyed()
                    || !allowed(activity)) {
                Log.i(TAG, "CLICK_DROPPED=broker-null");
                if (!closed && !activity.isFinishing() && !activity.isDestroyed()) unavailable();
                return;
            }
            try {
                issued.send();
                Log.i(TAG, "START_SENT");
            } catch (PendingIntent.CanceledException | SecurityException e) {
                Log.i(TAG, "CLICK_DROPPED=send-" + e.getClass().getSimpleName());
                unavailable();
            }
        }
        private void unavailable() {
            Toast.makeText(activity, "BeatDrop not ready", Toast.LENGTH_SHORT).show();
        }
    }
}
