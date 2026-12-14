package com.alroy.beatdrop.xposed;

import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Self-scope diagnostic only. No hooks in system_server or other apps. */
public final class BeatDropModule extends XposedModule {
    @Override public void onPackageReady(PackageReadyParam param) {
        String name = param.getPackageName();
        if (!param.isFirstPackage() || !("com.alroy.beatdrop".equals(name)
                || "com.alroy.beatdrop.preview".equals(name))) return;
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
}
