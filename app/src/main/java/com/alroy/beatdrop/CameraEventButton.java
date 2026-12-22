package com.alroy.beatdrop;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.net.Uri;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.widget.PopupWindow;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Small in-process native entry, no camera permissions or capture interception. */
public final class CameraEventButton {
    private static final String TAG = "BeatDropCamera";
    private static final Executor CONTROL = Executors.newSingleThreadExecutor();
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
        binding.decor.post(binding::poll);
    }
    public static void detach(Activity a) {
        Binding binding = ACTIVE.remove(a);
        if (binding != null) binding.close();
    }

    // BeatDrop's #139 white waveform. It uses no resources from the host application.
    private static final class EventIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path waveform = new Path();
        private final Path corners = new Path();

        EventIcon(String mode) {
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
            if ("busy".equals(mode)) paint.setColor(0xffe1e2e5);
            if (!"active".equals(mode) && !"busy".equals(mode)) {
                waveform.reset();
                if ("single".equals(mode)) {
                    waveform.moveTo(18, 15); waveform.lineTo(32, 24);
                    waveform.lineTo(18, 33); waveform.close();
                } else if ("pending".equals(mode)) {
                    waveform.moveTo(20, 24); waveform.lineTo(28, 24);
                } else {
                    waveform.moveTo(12, 24); waveform.lineTo(36, 24);
                    paint.setColor(0xffe1e2e5);
                }
            }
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
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Binding implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        final Activity activity;
        final String owner;
        final View decor;
        TextView button;
        boolean closed, updating, polling, enabled, commandInFlight;
        String mode = "off", generation, result = "";
        String gestureMode = "off", gestureGeneration;
        String awaitingAction;
        long actionDeadline;
        PopupWindow hint;
        final Runnable pollTask = this::poll;
        String last = "";
        Binding(Activity a, String pkg) { activity = a; owner = pkg; decor = a.getWindow().getDecorView(); }
        void log(String msg) {
            if (!msg.equals(last)) { last = msg; Log.i(TAG, msg); }
        }
        @Override public void onViewAttachedToWindow(View v) {}
        @Override public void onViewDetachedFromWindow(View v) { detach(activity); }
        void remove() {
            if (hint != null) { hint.dismiss(); hint = null; }
            if (button != null && button.getParent() instanceof ViewGroup parent) parent.removeView(button);
            button = null;
        }
        void close() {
            closed = true;
            decor.removeCallbacks(pollTask);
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
                if (!enabled || !allowed(activity) || !activity.hasWindowFocus()) { remove(); return; }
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
                CameraEventPolicy.Area area = CameraEventPolicy.position(
                        new CameraEventPolicy.Area(usable.left-bounds.left, usable.top-bounds.top,
                                usable.right-bounds.left, usable.bottom-bounds.top),
                        dp(48), dp(48), dp(8), controls);
                if (area == null) { remove(); log("NO_SAFE_SLOT"); return; }
                if (button != null && button.getParent() != host) remove();
                if (button == null) {
                    button = new TextView(activity);
                    button.setContentDescription(label());
                    button.setClickable(true);
                    button.setFocusable(true);
                    button.setElevation(dp(8));
                    updateArtwork();
                    button.setOnClickListener(v -> { gestureMode = mode; gestureGeneration = generation; singleTap(); });
                    button.setOnLongClickListener(v -> {
                        gestureMode = mode; gestureGeneration = generation; longTap(); return true;
                    });
                    GestureDetector gestures = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
                        @Override public boolean onDown(MotionEvent e) {
                            gestureMode = mode; gestureGeneration = generation; return true;
                        }
                        @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                            if (!gestureStillCurrent()) { showHint(label()); return true; }
                            return button != null && button.performClick();
                        }
                        @Override public boolean onDoubleTap(MotionEvent e) {
                            doubleTap(); return true;
                        }
                        @Override public void onLongPress(MotionEvent e) {
                            if (!gestureStillCurrent()) { showHint(label()); return; }
                            if (button != null) button.performLongClick();
                        }
                    });
                    button.setOnTouchListener((v, e) -> gestures.onTouchEvent(e));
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
        private boolean foreground() {
            return !closed && decor.isAttachedToWindow() && activity.hasWindowFocus() && allowed(activity);
        }
        private Uri controlUri() { return Uri.parse("content://" + owner + ".camera_event"); }
        void poll() {
            decor.removeCallbacks(pollTask);
            if (closed) return;
            if (!foreground()) { remove(); }
            else if (!polling && !commandInFlight) {
                polling = true;
                CONTROL.execute(() -> {
                    Bundle response = null;
                    try { response = activity.getContentResolver().call(controlUri(), "status", null, null); }
                    catch (RuntimeException ignored) { /* no enrolled local control */ }
                    Bundle reply = response;
                    decor.post(() -> {
                        polling = false;
                        if (!foreground()) { remove(); return; }
                        applyStatus(reply);
                    });
                });
            }
            decor.postDelayed(pollTask, 1500L);
        }
        private void applyStatus(Bundle reply) {
            boolean available = reply != null && reply.getBoolean("enabled", false);
            if (!available) { enabled = false; remove(); return; }
            enabled = true;
            String next = reply.getString("mode", "off");
            String nextGeneration = reply.getString("generation");
            String outcome = reply.getString("result", "");
            boolean changed = !next.equals(mode) || !Objects.equals(nextGeneration, generation);
            boolean newlyFinished = "off".equals(next) && (!outcome.equals(result)
                    || "active".equals(mode) || "single".equals(mode));
            mode = next; generation = nextGeneration; result = outcome;
            if (changed && button != null) updateArtwork();
            if (awaitingAction != null && ("stop".equals(awaitingAction)
                    ? "off".equals(mode) : "active".equals(mode) || "single".equals(mode))) {
                awaitingAction = null;
            } else if (awaitingAction != null && android.os.SystemClock.elapsedRealtime() >= actionDeadline) {
                awaitingAction = null;
                showHint(tr("Event unavailable", "האירוע אינו זמין", "Evento no disponible"));
            }
            onGlobalLayout();
            if (newlyFinished) showHint("tagged".equals(outcome) ? tr("Video tagged", "הסרטון תויג", "Vídeo marcado")
                    : "expired".equals(outcome) ? tr("No video tagged", "לא תויג סרטון", "Sin vídeo marcado")
                    : "stopped".equals(outcome) || outcome.isEmpty() ? tr("Event stopped", "האירוע כובה", "Evento detenido")
                    : tr("Event unavailable", "האירוע אינו זמין", "Evento no disponible"));
        }
        private String tr(String en, String he, String es) {
            String lang = Locale.getDefault().getLanguage();
            return lang.equals("he") || lang.equals("iw") ? he : lang.equals("es") ? es : en;
        }
        private String label() {
            return switch (mode) {
                case "active" -> tr("Event active", "אירוע פעיל", "Evento activo");
                case "busy" -> tr("Event active in BeatDrop", "אירוע פעיל בביטדרופ", "Evento activo en BeatDrop");
                case "single" -> tr("One video", "סרטון יחיד", "Un vídeo");
                case "pending" -> tr("Starting event", "מפעיל אירוע", "Iniciando evento");
                default -> tr("Event off", "אירוע כבוי", "Evento apagado");
            };
        }
        private void updateArtwork() {
            if (button == null) return;
            button.setContentDescription(label());
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xDC202124);
            bg.setCornerRadius(dp(24));
            bg.setStroke(dp(1), 0xAAFFFFFF);
            LayerDrawable artwork = new LayerDrawable(new Drawable[]{bg, new EventIcon(mode)});
            artwork.setLayerSize(1, dp(32), dp(32));
            artwork.setLayerGravity(1, Gravity.CENTER);
            button.setBackground(artwork);
        }
        private boolean gestureStillCurrent() {
            return gestureMode.equals(mode) && Objects.equals(gestureGeneration, generation);
        }
        private void singleTap() {
            if (!foreground() || !enabled) return;
            if (!gestureStillCurrent()) { showHint(label()); return; }
            if ("active".equals(mode) || "single".equals(mode)) request("stop");
            else showHint("off".equals(mode)
                    ? tr("Hold to start · Double-tap for one video", "לחיצה ארוכה להפעלה · כפולה לסרטון יחיד", "Mantén para iniciar · Doble toque para un vídeo")
                    : label());
        }
        private void doubleTap() {
            if (!foreground() || !enabled) return;
            if (gestureStillCurrent() && "off".equals(mode)) request("single");
            else showHint(label());
        }
        private void longTap() {
            if (!foreground() || !enabled) return;
            if (gestureStillCurrent() && "off".equals(mode)) request("start");
            else showHint(label());
        }
        private void request(String action) {
            if (commandInFlight || awaitingAction != null || !foreground() || !enabled) return;
            commandInFlight = true;
            String observed = generation;
            String observedMode = mode;
            Bundle extras = null;
            if ("stop".equals(action)) { extras = new Bundle(); extras.putString("generation", observed); }
            Bundle args = extras;
            CONTROL.execute(() -> {
                Bundle reply = null;
                try { reply = activity.getContentResolver().call(controlUri(), action, null, args); }
                catch (RuntimeException ignored) { /* fail closed */ }
                Bundle response = reply;
                decor.post(() -> {
                    commandInFlight = false;
                    if (!foreground() || !enabled || !observedMode.equals(mode)
                            || !Objects.equals(observed, generation)) return;
                    PendingIntent token = response == null ? null : response.getParcelable("token");
                    if (token == null) {
                        applyStatus(response);
                        showHint(tr("Event unavailable", "האירוע אינו זמין", "Evento no disponible"));
                        return;
                    }
                    try {
                        token.send(); // Platform decides FGS permission; no activity launch or fallback.
                        awaitingAction = action;
                        actionDeadline = android.os.SystemClock.elapsedRealtime() + 10_000;
                        showHint("stop".equals(action) ? tr("Stopping", "מכבה", "Deteniendo")
                                : tr("Starting", "מפעיל", "Iniciando"));
                        decor.removeCallbacks(pollTask);
                        decor.postDelayed(pollTask, 300);
                    } catch (PendingIntent.CanceledException | RuntimeException denied) {
                        showHint(tr("Event unavailable", "האירוע אינו זמין", "Evento no disponible"));
                        poll();
                    }
                });
            });
        }
        @android.annotation.SuppressLint("RtlHardcoded")
        private void showHint(String message) {
            if (button == null || !foreground()) return;
            if (hint != null) hint.dismiss();
            TextView bubble = new TextView(activity);
            bubble.setText(message);
            bubble.setTextColor(Color.WHITE);
            bubble.setTextSize(13);
            bubble.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xf0323336); bg.setCornerRadius(dp(12));
            bubble.setBackground(bg);
            PopupWindow current = new PopupWindow(bubble, -2, -2, false);
            current.setTouchable(false);
            current.setElevation(dp(6));
            hint = current;
            try { current.showAsDropDown(button, 0, -dp(6), Gravity.LEFT); }
            catch (RuntimeException unavailable) { return; }
            decor.postDelayed(() -> {
                if (hint == current) { current.dismiss(); hint = null; }
            }, 2000L);
        }
    }
}
