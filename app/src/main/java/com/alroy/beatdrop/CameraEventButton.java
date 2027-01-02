package com.alroy.beatdrop;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.app.KeyguardManager;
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
import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Small in-process native entry, no camera permissions or capture interception. */
public final class CameraEventButton {
    private static final String TAG = "BeatDropCamera";
    private static final WeakHashMap<Activity, Binding> ACTIVE = new WeakHashMap<>();
    private static final java.util.concurrent.ExecutorService EVENTS =
            java.util.concurrent.Executors.newCachedThreadPool();
    // Last broker-confirmed mode for this camera process, so a recreated
    // binding shows the current state. Broker truth wins on every reply.
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static EventMode lastMode = EventMode.OFF;
    private CameraEventButton() {}

    private static boolean allowed(Activity a) {
        return notAllowedReason(a) == null;
    }

    // Null when the button may show; otherwise the exact gate that failed,
    // so a hidden button is diagnosable from the log alone (locked device
    // vs an intent action outside the whitelist look identical otherwise).
    private static String notAllowedReason(Activity a) {
        KeyguardManager keyguard = a.getSystemService(KeyguardManager.class);
        boolean locked = keyguard == null || keyguard.isKeyguardLocked();
        String action = a.getIntent() == null ? null : a.getIntent().getAction();
        if (CameraEventPolicy.allowed(a.getPackageName(), action, locked)) return null;
        return "NOT_ALLOWED locked=" + (keyguard == null ? "unknown" : locked)
                + " action=" + action;
    }

    public static void attach(Activity a, String owner) {
        // No allowed() gate here: a resume that lands while the device is
        // momentarily locked (or the intent is mid-transition) must still
        // create the binding, whose layout pass keeps the button INVISIBLE
        // and rechecks until allowed. Gating attach instead lost the
        // button for the rest of the camera session, because attach only
        // runs on resume and a static camera UI may never pause again.
        // Visibility and presses stay gated by allowed() exactly as before.
        if (!PhotosSettingsAnchor.owner(owner) || a.isFinishing() || a.isDestroyed()) return; Binding existing = ACTIVE.get(a); if (existing != null && !existing.closed) { existing.revive(); return; } if (existing != null) ACTIVE.remove(a);
        Binding binding = new Binding(a, owner);
        ACTIVE.put(a, binding);
        binding.decor.addOnAttachStateChangeListener(binding);
        binding.decor.getViewTreeObserver().addOnGlobalLayoutListener(binding);
        binding.decor.post(binding::onGlobalLayout); binding.scheduleRecheck();
    }
    /** Broker result carries the resulting mode; the button mirrors it. */
    public static void onBrokerResult(Activity a, android.content.Intent data) {
        Binding binding = ACTIVE.get(a);
        if (binding != null && data != null)
            binding.onBrokerResult(data.getStringExtra("com.alroy.beatdrop.CAMERA_MODE"));
    }
    /**
     * Consume touches on the button before the camera Activity sees them.
     * Activity.dispatchTouchEvent runs before child views, so a consumed
     * ImageButton click still let Pixel Camera observe the touch and exit
     * video on the physical device. Returning true here means the camera
     * never receives DOWN/MOVE/UP for our button at all.
     */
    public static boolean consumeTouch(Activity a, MotionEvent event) {
        Binding binding = ACTIVE.get(a);
        return binding != null && binding.consumeTouch(event);
    }
    public static void detach(Activity a) {
        Binding binding = ACTIVE.remove(a);
        if (binding != null) binding.close();
    }

    // BeatDrop's own launcher foreground, in white. No host resource lookup.
    private static final class EventIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        EventMode mode = EventMode.OFF;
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
            if (mode == EventMode.ONE) {
                paint.setStyle(Paint.Style.FILL);
                paint.setTextSize(17f);
                paint.setFakeBoldText(true);
                canvas.drawText("1", 34f, 17f, paint);
                paint.setStyle(Paint.Style.STROKE);
            } else if (mode == EventMode.PERSISTENT) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(38f, 10f, 4.5f, paint);
                paint.setStyle(Paint.Style.STROKE);
            }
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
        boolean closed, updating, recheckScheduled; final Runnable recheckTask = () -> { recheckScheduled = false; if (!closed) { onGlobalLayout(); scheduleRecheck(); } };
        EventMode mode = lastMode;
        final EventIcon icon = new EventIcon();
        String last = "";
        Binding(Activity a, String pkg) { activity = a; owner = pkg; decor = a.getWindow().getDecorView(); }
        void log(String msg) {
            if (!msg.equals(last)) { last = msg; Log.i(TAG, msg); }
        }
        @Override public void onViewAttachedToWindow(View v) { revive(); }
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
            scheduleRecheck();
        }
        void scheduleRecheck() { if (closed) return; recheckScheduled = true; MAIN.removeCallbacks(recheckTask); MAIN.postDelayed(recheckTask, 1500); }
        void revive() { if (closed) return; Log.i(TAG, "REVIVE"); onGlobalLayout(); scheduleRecheck(); }
        void close() { MAIN.removeCallbacks(recheckTask);
            closed = true;
            decor.removeOnAttachStateChangeListener(this);
            if (decor.getViewTreeObserver().isAlive())
                decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            remove();
        }
        int dp(int n) { return Math.round(n * decor.getResources().getDisplayMetrics().density); }
        @Override public void onGlobalLayout() {
            if (closed || updating) return;
            if (!decor.isAttachedToWindow()) {
                // A recheck that fires mid window transition must not be
                // the last one: without rescheduling, a hidden button
                // stays hidden until some unrelated layout pass, which a
                // static camera UI may never produce.
                scheduleRecheck();
                return;
            }
            updating = true;
            try {
                String notAllowed = notAllowedReason(activity);
                if (notAllowed != null) { hide(notAllowed); return; }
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
                    button.setImageDrawable(icon);
                    button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    button.setPadding(dp(8), dp(8), dp(8), dp(8));
                    button.setClickable(true);
                    button.setFocusable(false);
                    button.setFocusableInTouchMode(false);
                    button.setSoundEffectsEnabled(false);
                    button.setHapticFeedbackEnabled(false);
                    button.setElevation(dp(8));
                    button.setOnClickListener(v -> open(EventMode.Gesture.TAP));
                    button.setOnLongClickListener(v -> {
                        open(EventMode.Gesture.LONG_PRESS);
                        return true;
                    });
                    refreshVisual();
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
        /** Button shows the current state: gray off, amber one-video, green persistent. */
        void refreshVisual() {
            if (button == null) return;
            icon.mode = mode;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(switch (mode) {
                case OFF -> 0xDC363636;
                case ONE -> 0xDCB26A00;
                case PERSISTENT -> 0xDC1E7A34;
            });
            bg.setCornerRadius(dp(24));
            bg.setStroke(dp(1), 0xAAFFFFFF);
            button.setBackground(bg);
            button.setContentDescription("BeatDrop event mode: " + switch (mode) {
                case OFF -> "off";
                case ONE -> "one video";
                case PERSISTENT -> "persistent";
            });
            icon.invalidateSelf();
            button.invalidate();
        }
        void onBrokerResult(String resultMode) {
            mode = EventMode.parse(resultMode);
            lastMode = mode;
            Log.i(TAG, "MODE=" + mode);
            refreshVisual();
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
        // Own gesture detection, not View click/long-click dispatch:
        // dispatching copied events straight to the button fired taps
        // but never the long press (run 52019129463: TOUCH_CONSUMED on
        // the long-press DOWN, no LONG_PRESS), because the copied
        // stream bypasses the ViewGroup pressed/long-press machinery.
        // Tap on UP before the timeout, long press at the timeout
        // while still down; every event of a gesture that starts on
        // the button is consumed here, so the camera activity never
        // sees it and filming is never disturbed. The click/long-click
        // listeners stay for accessibility performClick only.
        private final android.os.Handler touchHandler =
                new android.os.Handler(android.os.Looper.getMainLooper());
        private boolean touchDown;
        private boolean longFired;
        private final Runnable longPressRunnable = () -> {
            if (!touchDown || closed) return;
            longFired = true;
            open(EventMode.Gesture.LONG_PRESS);
        };
        private void endTouch() {
            touchHandler.removeCallbacks(longPressRunnable);
            touchDown = false;
            if (button != null) button.setPressed(false);
        }
        boolean consumeTouch(MotionEvent event) {
            if (closed || button == null) return false;
            int[] location = new int[2];
            button.getLocationOnScreen(location);
            float x = event.getRawX(), y = event.getRawY();
            boolean inside = x >= location[0]
                    && x < location[0] + button.getWidth()
                    && y >= location[1]
                    && y < location[1] + button.getHeight();
            int action = event.getActionMasked();
            if (!touchDown && !inside) return false;
            // A press inside the button that is not consumed must say why
            // in the log; silently falling through to the camera is the
            // exact failure this path exists to prevent.
            if (!touchDown && (button.getVisibility() != View.VISIBLE
                    || !allowed(activity))) {
                if (action == MotionEvent.ACTION_DOWN)
                    Log.i(TAG, "TOUCH_IGNORED visible="
                            + (button.getVisibility() == View.VISIBLE)
                            + " reason=" + notAllowedReason(activity));
                return false;
            }
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    touchDown = true;
                    longFired = false;
                    button.setPressed(true);
                    touchHandler.removeCallbacks(longPressRunnable);
                    touchHandler.postDelayed(longPressRunnable,
                            android.view.ViewConfiguration.getLongPressTimeout());
                    Log.i(TAG, "TOUCH_CONSUMED camera_never_saw_touch=true");
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!inside) endTouch();
                }
                case MotionEvent.ACTION_UP -> {
                    boolean tap = touchDown && !longFired && inside;
                    endTouch();
                    if (tap) open(EventMode.Gesture.TAP);
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE, MotionEvent.ACTION_POINTER_DOWN -> endTouch();
                default -> { }
            }
            return true;
        }
        boolean starting; EventMode.Gesture queuedGesture; int clickGeneration; int activeGeneration;
        // No activity launch, ever: starting BeatDrop's no-display broker
        // activity paused Pixel Camera and reset an in-progress video on
        // the physical device. The gesture travels over Binder instead:
        // a ContentProvider call first, an explicit bound service if the
        // provider is hidden by package visibility (no URI grant in
        // force). Neither touches the camera activity lifecycle, so
        // filming continues and the camera stays foreground. The reply
        // carries the resulting mode and, for a start, the one-use start
        // command this visible camera window sends.
        void drainQueued() { EventMode.Gesture q=queuedGesture; queuedGesture=null; if (q!=null && !closed) open(q); } void open(EventMode.Gesture gesture) {
            Log.i(TAG, gesture == EventMode.Gesture.LONG_PRESS ? "LONG_PRESS" : "CLICK");
            if (starting) { queuedGesture=gesture; Log.i(TAG, "CLICK_QUEUED=starting"); return; }
            if (!allowed(activity)) { Log.i(TAG, "CLICK_DROPPED=not-allowed"); return; }
            starting = true; int generation=++clickGeneration; activeGeneration=generation; decor.postDelayed(() -> { if (starting && activeGeneration==generation) { Log.w(TAG, "CLICK_WATCHDOG=generation-"+generation); starting=false; activeGeneration=0; drainQueued(); } }, 4000);
            // Optimistic visual: the broker reply confirms or corrects it.
            EventMode previous = mode;
            mode = EventMode.next(mode, gesture);
            lastMode = mode;
            refreshVisual();
            String[] owners = owners();
            EVENTS.execute(() -> {
                for (String target : owners) {
                    try {
                        android.os.Bundle reply = activity.getContentResolver().call(
                                CameraEventProvider.uriFor(target),
                                CameraEventProvider.METHOD_GESTURE, gesture.name(), null);
                        if (reply != null) {
                            finish(reply.getString(CameraEventProvider.KEY_MODE),
                                    reply.getBoolean(CameraEventProvider.KEY_APPLIED),
                                    startCommand(reply), "provider", target, previous, generation);
                            return;
                        }
                        Log.i(TAG, "PROVIDER_CALL_FAILED=null owner=" + target);
                    } catch (IllegalArgumentException | SecurityException e) {
                        // Unknown authority / permission: the provider was
                        // never reached, so nothing applied and the bound
                        // service fallback cannot double-toggle.
                        Log.i(TAG, "PROVIDER_CALL_FAILED=" + e.getClass().getSimpleName()
                                + " owner=" + target + " msg=" + e.getMessage());
                    } catch (RuntimeException e) {
                        // Reached BeatDrop but failed mid-call: it may have
                        // applied, so never retry on another transport.
                        Log.i(TAG, "PROVIDER_CALL_FAILED=" + e.getClass().getSimpleName()
                                + " owner=" + target + " msg=" + e.getMessage());
                        finish(null, false, null, "provider", target, previous, generation);
                        return;
                    }
                }
                activity.runOnUiThread(() -> bindFallback(owners, 0, gesture, previous, generation));
            });
        }
        // The module owner's flavor first; the other flavor only if the
        // owner's transport is unreachable.
        String[] owners() {
            String other = "com.alroy.beatdrop".equals(owner)
                    ? "com.alroy.beatdrop.preview" : "com.alroy.beatdrop";
            return new String[]{owner, other};
        }
        @SuppressWarnings("deprecation")
        android.app.PendingIntent startCommand(android.os.Bundle reply) {
            Object value = reply.getParcelable(CameraEventProvider.KEY_START);
            return value instanceof android.app.PendingIntent candidate ? candidate : null;
        }
        void bindFallback(String[] owners, int index, EventMode.Gesture gesture,
                EventMode previous, int generation) {
            if (index >= owners.length) {
                finish(null, false, null, "none", owner, previous, generation);
                return;
            }
            String target = owners[index];
            boolean[] settled = {false};
            android.content.ServiceConnection connection =
                    new android.content.ServiceConnection() {
                        @Override public void onServiceConnected(
                                android.content.ComponentName name,
                                android.os.IBinder service) {
                            EVENTS.execute(() -> {
                                String resultMode = null;
                                boolean applied = false;
                                android.app.PendingIntent start = null;
                                android.os.Parcel data = android.os.Parcel.obtain();
                                android.os.Parcel reply = android.os.Parcel.obtain();
                                try {
                                    data.writeString(gesture.name());
                                    service.transact(
                                            CameraEventBrokerService.TRANSACTION_GESTURE,
                                            data, reply, 0);
                                    reply.readException();
                                    resultMode = reply.readString();
                                    applied = reply.readInt() == 1;
                                    @SuppressWarnings("deprecation")
                                    android.app.PendingIntent issued = reply.readParcelable(
                                            android.app.PendingIntent.class.getClassLoader());
                                    start = issued;
                                } catch (android.os.RemoteException | RuntimeException e) {
                                    Log.i(TAG, "BIND_CALL_FAILED="
                                            + e.getClass().getSimpleName()
                                            + " owner=" + target);
                                } finally {
                                    data.recycle();
                                    reply.recycle();
                                    activity.runOnUiThread(() -> {
                                        try { activity.unbindService(this); }
                                        catch (IllegalArgumentException ignored) {}
                                    });
                                }
                                String mode = resultMode;
                                boolean wasApplied = applied;
                                android.app.PendingIntent command = start;
                                activity.runOnUiThread(() -> {
                                    if (settled[0]) return;
                                    settled[0] = true;
                                    // A connected transact that failed may
                                    // still have applied: finish, never
                                    // retry on the other flavor.
                                    finish(mode, wasApplied, command, "bind", target,
                                            previous, generation);
                                });
                            });
                        }
                        @Override public void onServiceDisconnected(
                                android.content.ComponentName name) {}
                        @Override public void onBindingDied(
                                android.content.ComponentName name) {
                            Log.i(TAG, "BIND_DIED owner=" + target);
                            next();
                        }
                        @Override public void onNullBinding(
                                android.content.ComponentName name) {
                            Log.i(TAG, "BIND_NULL owner=" + target);
                            next();
                        }
                        void next() {
                            if (!settled[0]) {
                                settled[0] = true;
                                try { activity.unbindService(this); }
                                catch (IllegalArgumentException ignored) {}
                                bindFallback(owners, index + 1, gesture, previous, generation);
                            }
                        }
                    };
            // A bind that never connects must not wedge the button.
            decor.postDelayed(() -> {
                if (!settled[0]) {
                    settled[0] = true;
                    Log.i(TAG, "BIND_TIMEOUT owner=" + target);
                    try { activity.unbindService(connection); }
                    catch (IllegalArgumentException ignored) {}
                    bindFallback(owners, index + 1, gesture, previous, generation);
                }
            }, 8000);
            try {
                android.content.Intent request = new android.content.Intent()
                        .setClassName(target,
                                "com.alroy.beatdrop.CameraEventBrokerService");
                if (!activity.bindService(request, connection,
                        android.content.Context.BIND_AUTO_CREATE)) {
                    settled[0] = true;
                    Log.i(TAG, "BIND_REFUSED owner=" + target);
                    bindFallback(owners, index + 1, gesture, previous, generation);
                }
            } catch (RuntimeException e) {
                settled[0] = true;
                Log.i(TAG, "BIND_FAILED=" + e.getClass().getSimpleName()
                        + " owner=" + target);
                bindFallback(owners, index + 1, gesture, previous, generation);
            }
        }
        void finish(String resultMode, boolean applied,
                android.app.PendingIntent start, String transport, String target,
                EventMode previous, int generation) {
            activity.runOnUiThread(() -> { if (generation!=activeGeneration) { Log.w(TAG, "CLICK_STALE=generation-"+generation); drainQueued(); return; } activeGeneration=0; starting = false;
                if (resultMode == null) {
                    mode = previous;
                    lastMode = mode;
                    refreshVisual();
                    Log.i(TAG, "CLICK_DROPPED=broker-unreachable");
                    if (!closed && !activity.isFinishing() && !activity.isDestroyed())
                        unavailable();
                    drainQueued(); return;
                }
                if (applied && start != null) {
                    if (!target.equals(start.getCreatorPackage())) {
                        Log.i(TAG, "CLICK_DROPPED=start-creator");
                        mode = previous;
                        lastMode = mode;
                        refreshVisual();
                        drainQueued(); return;
                    }
                    try {
                        start.send();
                        Log.i(TAG, "START_SENT transport=" + transport
                                + " owner=" + target);
                    } catch (android.app.PendingIntent.CanceledException
                            | RuntimeException e) {
                        Log.i(TAG, "CLICK_DROPPED=send-" + e.getClass().getSimpleName());
                        mode = previous;
                        lastMode = mode;
                        refreshVisual();
                        if (!closed && !activity.isFinishing()
                                && !activity.isDestroyed()) unavailable();
                        drainQueued(); return;
                    }
                }
                // Broker truth wins over the optimistic visual.
                mode = EventMode.parse(resultMode);
                lastMode = mode;
                Log.i(TAG, "MODE=" + mode + " transport=" + transport);
                refreshVisual(); drainQueued();
            });
        }
        private void unavailable() {
            // No Toast/window over the camera: a new window can pause
            // filming. The button visual already reverts on failure.
            Log.i(TAG, "UNAVAILABLE no_window=true");
        }
    }
}
