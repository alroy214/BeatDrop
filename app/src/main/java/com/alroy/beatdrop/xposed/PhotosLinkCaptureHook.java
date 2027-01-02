package com.alroy.beatdrop.xposed;

import android.util.Log;
import com.alroy.beatdrop.PhotosLinkCapture;
import com.alroy.beatdrop.PhotosLinkResolver;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Capture of the share link Photos itself produces (issue #93, slice 2
 * fallback). Driving the internal envelope/link-sharing tasks directly
 * is not provable from static analysis alone, so this hooks the
 * resolved receivers of Photos' link-share result and records only
 * that a valid link was captured. The link value is never logged and
 * is handed to BeatDrop (never logged); association with a
 * BeatDrop clip happens in slice 3 once a device-verified handoff
 * exists. Nothing throws into Photos and the share flow is never
 * blocked: the original receiver runs first.
 */
final class PhotosLinkCaptureHook {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "beatdrop-photos-link");
        t.setDaemon(true);
        return t;
    });

    private PhotosLinkCaptureHook() {}

    static void installResolved(XposedModule module, ClassLoader classLoader,
            PhotosLinkResolver.Resolved resolved) {
        int hooked = 0;
        for (PhotosLinkResolver.Receiver receiver : resolved.receivers()) {
            try {
                Class<?> owner = load(classLoader, receiver.ownerClass());
                Class<?>[] params = new Class<?>[receiver.paramTypes().size()];
                for (int i = 0; i < params.length; i++) {
                    params[i] = load(classLoader, receiver.paramTypes().get(i));
                }
                java.lang.reflect.Executable method = receiver.methodName().equals("<init>")
                        ? owner.getDeclaredConstructor(params)
                        : owner.getDeclaredMethod(receiver.methodName(), params);
                method.setAccessible(true);
                int argIndex = receiver.linkShareArgIndex();
                module.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    Object linkShare = chain.getArg(argIndex);
                    WORKER.execute(() -> capture(module, linkShare));
                    return result;
                });
                hooked++;
            } catch (Throwable failure) {
                module.log(Log.WARN, null,
                        "BeatDrop Photos link capture skipped a receiver: " + failure);
            }
        }
        if (hooked == 0) {
            module.log(Log.WARN, null,
                    "BeatDrop Photos link capture not installed: no receiver hookable");
            return;
        }
        module.log(Log.INFO, null, "BeatDrop Photos link capture ready ("
                + hooked + "/" + resolved.receivers().size() + " receivers)");
    }

    private static void capture(XposedModule module, Object linkShare) {
        try {
            if (linkShare == null) return;
            var parsed = PhotosLinkCapture.parseLinkShare(String.valueOf(linkShare));
            if (parsed.isEmpty() && !(linkShare instanceof String)) {
                for (Class<?> c = linkShare.getClass(); c != null && parsed.isEmpty(); c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        try { f.setAccessible(true); Object v = f.get(linkShare);
                            if (v != null) parsed = PhotosLinkCapture.parseLinkShare(String.valueOf(v));
                        } catch (Throwable ignored) { }
                        if (parsed.isPresent()) break;
                    }
                }
            }
            parsed.ifPresent(p2 -> { module.log(Log.INFO, null, p2.logLine());
                PhotosSignal.send(module, com.alroy.beatdrop.PhotosBackupProvider.METHOD_LINK_CAPTURED, null, p2.shortUrl()); });
        } catch (Throwable ignored) {
            // Capture diagnostics must never disturb Photos.
        }
    }

    private static Class<?> load(ClassLoader classLoader, String descriptor)
            throws ClassNotFoundException {
        switch (descriptor) {
            case "Z": return boolean.class;
            case "B": return byte.class;
            case "C": return char.class;
            case "S": return short.class;
            case "I": return int.class;
            case "J": return long.class;
            case "F": return float.class;
            case "D": return double.class;
            case "V": return void.class;
            default:
                String name = descriptor.startsWith("[")
                        ? descriptor.replace('/', '.')
                        : descriptor.substring(1, descriptor.length() - 1)
                                .replace('/', '.');
                return Class.forName(name, false, classLoader);
        }
    }
}
