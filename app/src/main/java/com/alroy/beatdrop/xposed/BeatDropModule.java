package com.alroy.beatdrop.xposed;

import android.util.Log;
import android.app.Activity;
import android.app.Dialog;
import com.alroy.beatdrop.PhotosEventButton;
import com.alroy.beatdrop.CameraEventButton;
import com.alroy.beatdrop.CameraEventPolicy;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.view.MotionEvent;
import com.alroy.beatdrop.XposedProviderActions;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Exact package scope; no system_server hooks or background scanning. */
public final class BeatDropModule extends XposedModule {
    @Override public void onPackageReady(PackageReadyParam param) {
        String name = param.getPackageName();
        if (!param.isFirstPackage()) return;
        if (CameraEventPolicy.supportsModule(name, getModuleApplicationInfo().packageName)) {
            installCameraHooks();
            return;
        }
        if ("com.google.android.apps.photos".equals(name) || "com.whatsapp".equals(name)
                || "com.whatsapp.w4b".equals(name)) {
            boolean photos = "com.google.android.apps.photos".equals(name);
            installProviderHooks(photos);
            if (photos) {
                // Issue #93 slice 1: log-only backup-finished detection.
                // Fail-closed anchor resolution runs on a background thread.
                PhotosBackupHook.install(this, param.getClassLoader(),
                        param.getApplicationInfo());
            }
            return;
        }
        if (!("com.alroy.beatdrop".equals(name) || "com.alroy.beatdrop.preview".equals(name))) return;
        try {
            Class<?> owner = Class.forName("com.alroy.beatdrop.XposedStatus", false, param.getClassLoader());
            Method method = owner.getDeclaredMethod("isModuleLoaded");
            if (method.getReturnType() != boolean.class || !Modifier.isStatic(method.getModifiers())) return;
            hook(method).intercept(chain -> true);
            log(Log.INFO, null, "BeatDrop self-scope diagnostic ready");
        } catch (Throwable failure) {
            log(Log.WARN, null, "BeatDrop self-scope diagnostic unavailable");
        }
    }
    private void installCameraHooks() {
        try {
            hook(Activity.class.getDeclaredMethod("onResume")).intercept(chain -> {
                Object result = chain.proceed();
                try { CameraEventButton.attach((Activity)chain.getThisObject(), getModuleApplicationInfo().packageName); }
                catch (RuntimeException ignored) {}
                return result;
            });
            hook(Activity.class.getDeclaredMethod("onPause")).intercept(chain -> {
                try { CameraEventButton.detach((Activity)chain.getThisObject()); }
                catch (RuntimeException ignored) {}
                return chain.proceed();
            });
                        // Re-attach if decor was detached/rebuilt without a new onResume
            // (intermittent missing button); attach is idempotent, placement unchanged.
            hook(Activity.class.getDeclaredMethod("onWindowFocusChanged", boolean.class))
                    .intercept(chain -> { Object result = chain.proceed();
                        if (Boolean.TRUE.equals(chain.getArg(0))) try {
                            CameraEventButton.attach((Activity) chain.getThisObject(),
                                    getModuleApplicationInfo().packageName);
                        } catch (RuntimeException ignored) { } return result; });
            hook(Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class)).intercept(chain -> {
                try {
                    if (CameraEventButton.consumeTouch((Activity)chain.getThisObject(),
                            (MotionEvent)chain.getArg(0))) return true;
                } catch (RuntimeException ignored) {}
                return chain.proceed();
            });
            hook(Activity.class.getDeclaredMethod("onActivityResult",
                    int.class, int.class, android.content.Intent.class)).intercept(chain -> {
                try {
                    if (Integer.valueOf(44).equals(chain.getArg(0)))
                        CameraEventButton.onBrokerResult((Activity)chain.getThisObject(),
                                (android.content.Intent)chain.getArg(2));
                } catch (RuntimeException ignored) {}
                return chain.proceed();
            });
            log(Log.INFO, null, "BeatDrop camera button hooks ready");
        } catch (Throwable failure) { log(Log.WARN, null, "BeatDrop camera hook unavailable"); }
    }
    private void installProviderHooks(boolean photos) {
        try {
            hook(Activity.class.getDeclaredMethod("onResume")).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Activity a = (Activity)chain.getThisObject();
                    XposedProviderActions.resume(a);
                    if (photos) PhotosEventButton.attach(a.getWindow(), getModuleApplicationInfo().packageName);
                }
                catch (RuntimeException ignored) { /* Preserve original provider behavior. */ }
                return result;
            });
            hook(Activity.class.getDeclaredMethod("onPause")).intercept(chain -> {
                try {
                    Activity a = (Activity)chain.getThisObject();
                    XposedProviderActions.cancel(a);
                    if (photos) PhotosEventButton.detach(a.getWindow());
                } catch (RuntimeException ignored) {}
                return chain.proceed();
            });
            hook(Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class)).intercept(chain -> {
                try { XposedProviderActions.cancel((Activity)chain.getThisObject()); }
                catch (RuntimeException ignored) {}
                return chain.proceed();
            });
            if (photos) hook(Dialog.class.getDeclaredMethod("show")).intercept(chain -> {
                Object result = chain.proceed();
                try { PhotosEventButton.attach(((Dialog)chain.getThisObject()).getWindow(),
                        getModuleApplicationInfo().packageName); }
                catch (RuntimeException ignored) {}
                return result;
            });
            if (photos) hook(ClipboardManager.class.getDeclaredMethod("setPrimaryClip",ClipData.class)).intercept(chain -> {
                Object result = chain.proceed();
                try { XposedProviderActions.clipboard((ClipData)chain.getArg(0)); }
                catch (RuntimeException ignored) {}
                return result;
            });
        } catch (Throwable failure) { log(Log.WARN, null, "BeatDrop provider hook unavailable"); }
    }
}
