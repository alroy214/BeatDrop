package com.alroy.beatdrop;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.view.View;
import android.graphics.Rect;
import android.util.Log;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Native, scoped UI injection. Uses the installed Photos hierarchy, never replaces its APK. */
public final class PhotosEventButton {
    private static final String PHOTOS = "com.google.android.apps.photos";
    private static final String LABEL = "BeatDrop";
    private static final String DESCRIPTION = "BeatDrop event mode";
    private static final WeakHashMap<View, WeakReference<Binding>> BINDINGS = new WeakHashMap<>();
    private PhotosEventButton() {}

    public static void attach(Window window, String owner) {
        attach(window,owner,PHOTOS);
    }
    public static void attachCamera(Window window,String owner) {
        attach(window,owner,"com.google.android.GoogleCamera");
    }
    private static void attach(Window window,String owner,String targetPackage) {
        if (window == null || !PhotosSettingsAnchor.owner(owner)) return;
        View root = window.getDecorView();
        if (!targetPackage.equals(root.getContext().getPackageName())) return;
        WeakReference<Binding> previous = BINDINGS.get(root);
        if (previous != null && previous.get() != null) return;
        Binding binding = new Binding(root, owner, targetPackage);
        BINDINGS.put(root, new WeakReference<>(binding));
        root.addOnAttachStateChangeListener(binding);
        root.getViewTreeObserver().addOnGlobalLayoutListener(binding);
        root.post(binding::onGlobalLayout);
    }

    public static void detach(Window window) {
        if (window == null) return;
        WeakReference<Binding> ref = BINDINGS.get(window.getDecorView());
        if (ref != null && ref.get() != null) ref.get().close();
    }

    private static final class Binding implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        private final View root;
        private final String owner;
        private final CharSequence localizedSettings, localizedPhotosSettings;
        private Button button;
        private View anchor;
        private boolean closed, updating;
        private String lastDiagnostic = "";
        private void diagnostic(String state) {
            if (!state.equals(lastDiagnostic)) {
                lastDiagnostic = state;
                Log.i("BeatDropPhotosButton", state);
            }
        }
        Binding(View root, String owner, String targetPackage) {
            this.root = root; this.owner = owner;
            localizedSettings = string(root, "settings",targetPackage);
            localizedPhotosSettings = string(root, "photos_settings",targetPackage);
        }
        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) { close(); }
        void close() {
            if (closed) return;
            closed = true;
            BINDINGS.remove(root);
            root.removeOnAttachStateChangeListener(this);
            if (root.getViewTreeObserver().isAlive())
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            removeButton();
        }
        void removeButton() {
            if (button != null && button.getParent() instanceof ViewGroup group) group.removeView(button);
            button = null; anchor = null;
        }
        @Override public void onGlobalLayout() {
            if (closed || updating || !root.isAttachedToWindow() || !root.isShown()) return;
            updating = true;
            try {
                if (button != null && button.getParent() != null && anchor != null
                        && anchor.isShown() && anchor.getParent() == button.getParent()) return;
                removeButton();
                List<View> candidates = new ArrayList<>();
                collect(root, candidates);
                // A unique clickable settings row, not a gallery caption or title.
                if (candidates.size() != 1) {
                    diagnostic("ANCHOR_COUNT="+candidates.size());
                    return;
                }
                View target = candidates.get(0);
                // Settings controls are often wrapped in a FrameLayout or a
                // decorated menu row. Climb only through single-action wrappers.
                View slot = target;
                while (!(slot.getParent() instanceof LinearLayout)) {
                    if (!(slot.getParent() instanceof ViewGroup wrapper) || wrapper == root
                            || hasOtherAction(wrapper, slot)) {
                        diagnostic("UNSUPPORTED_PARENT="+(slot.getParent() == null ? "none" :
                                slot.getParent().getClass().getSimpleName()));
                        return;
                    }
                    slot = wrapper;
                }
                LinearLayout parent = (LinearLayout) slot.getParent();
                boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
                int min = Math.round(48 * target.getResources().getDisplayMetrics().density);
                int width = Math.round(92 * target.getResources().getDisplayMetrics().density);
                if (horizontal) {
                    int used = parent.getPaddingLeft() + parent.getPaddingRight();
                    for (int i=0; i<parent.getChildCount(); i++) {
                        View child = parent.getChildAt(i);
                        if (child.getVisibility() == View.GONE) continue;
                        used += child.getMeasuredWidth();
                        if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins)
                            used += margins.leftMargin + margins.rightMargin;
                    }
                    if (parent.getWidth() - used < width) {
                        diagnostic("NO_ADJACENT_SPACE"); return;
                    }
                }
                Button added = new Button(target.getContext());
                added.setText(LABEL);
                added.setAllCaps(false);
                added.setContentDescription(DESCRIPTION);
                added.setMinHeight(min);
                added.setMinimumWidth(min);
                added.setOnClickListener(v -> open(v.getContext(), owner));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        horizontal ? width : ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                parent.addView(added, parent.indexOfChild(slot) + 1, params);
                button = added; anchor = slot;
                diagnostic("INSERTED="+(horizontal ? "horizontal" : "vertical"));
            } catch (RuntimeException ignored) {
                // Provider hierarchy changes must not interfere with normal Photos use.
                removeButton();
                diagnostic("INSERTION_ERROR="+ignored.getClass().getSimpleName());
            } finally { updating = false; }
        }
        private boolean hasOtherAction(ViewGroup parent, View excluded) {
            if (parent.isClickable() || parent.isLongClickable()) return true;
            for (int i=0;i<parent.getChildCount();i++) {
                View child = parent.getChildAt(i);
                if (child == excluded || !child.isShown()) continue;
                if (child.isClickable() || child.isLongClickable()
                        || child instanceof ViewGroup group && hasOtherAction(group, null)) return true;
            }
            return false;
        }
        private void collect(View v, List<View> out) {
            if (!v.isShown() || v.getVisibility() != View.VISIBLE || v == button
                    || !v.getGlobalVisibleRect(new Rect())) return;
            CharSequence text = v instanceof TextView t ? t.getText() : null;
            if (PhotosSettingsAnchor.matches(resourceEntry(v), text, localizedSettings, localizedPhotosSettings)
                    || PhotosSettingsAnchor.matches("", v.getContentDescription(), localizedSettings, localizedPhotosSettings)) {
                for (View row = v; row != root; ) {
                    if (row.isClickable() && row.isEnabled()) {
                        if (!out.contains(row)) out.add(row);
                        break;
                    }
                    if (!(row.getParent() instanceof View parent)) break;
                    row = parent;
                }
            }
            if (v instanceof ViewGroup group)
                for (int i=0;i<group.getChildCount();i++) collect(group.getChildAt(i),out);
        }
    }

    private static String resourceEntry(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); }
        catch (Resources.NotFoundException ignored) { return ""; }
    }

    @android.annotation.SuppressLint("DiscouragedApi")
    private static CharSequence string(View v, String name,String targetPackage) {
        Resources r = v.getResources();
        int id = r.getIdentifier(name, "string", targetPackage);
        try { return id == 0 ? "" : r.getText(id); }
        catch (Resources.NotFoundException ignored) { return ""; }
    }

    private static void open(Context context, String owner) {
        // Explicit, user-initiated route to the exact installed module package.
        Intent intent = new Intent("com.alroy.beatdrop.OPEN_EVENT")
                .setClassName(owner, "com.alroy.beatdrop.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { context.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(context, "BeatDrop unavailable", Toast.LENGTH_SHORT).show();
        }
    }
}
