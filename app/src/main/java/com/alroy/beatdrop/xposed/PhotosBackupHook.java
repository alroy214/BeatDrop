package com.alroy.beatdrop.xposed;

import android.content.pm.ApplicationInfo;
import android.util.Log;
import com.alroy.beatdrop.PhotosBackupEvent;
import com.alroy.beatdrop.PhotosBackupResolver;
import com.alroy.beatdrop.PhotosLinkResolver;
import io.github.libxposed.api.XposedModule;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Google Photos backup-finished hook (issue #93): logs and signals BeatDrop.
 *
 * <p>Installed only from the Xposed module path inside the Photos
 * process; the store build never runs this. Resolution happens on a
 * background thread by scanning the Photos APK dex files for stable
 * string anchors (see {@link PhotosBackupResolver}); if anything does
 * not resolve uniquely, nothing is hooked and one warning is logged.
 *
 * <p>On each broadcast the original listener runs first, then extraction
 * is handed to a single background thread. Nothing here throws into
 * Photos, blocks its backup thread, creates links, or sends anything.
 * The media key value is never read, only whether the field is present.
 */
final class PhotosBackupHook {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "beatdrop-photos-backup");
        t.setDaemon(true);
        return t;
    });

    private PhotosBackupHook() {}

    static void install(XposedModule module, ClassLoader classLoader,
            ApplicationInfo photosInfo) {
        WORKER.execute(() -> {
            try {
                List<File> apks = new ArrayList<>();
                if (photosInfo.sourceDir != null) apks.add(new File(photosInfo.sourceDir));
                if (photosInfo.splitSourceDirs != null) {
                    for (String split : photosInfo.splitSourceDirs) apks.add(new File(split));
                }
                List<PhotosBackupResolver.DexClass> classes =
                        PhotosDexScanner.scanApks(apks);
                Optional<PhotosBackupResolver.Resolved> resolved =
                        PhotosBackupResolver.resolve(classes);
                if (resolved.isEmpty()) {
                    module.log(Log.WARN, null,
                            "BeatDrop Photos backup hook not installed: anchors unresolved");
                } else {
                    installResolved(module, classLoader, resolved.get());
                }
                // Slice 2 fallback: capture the link Photos itself
                // produces, resolved from the same scan, fail closed.
                Optional<PhotosLinkResolver.Resolved> linkResolved =
                        PhotosLinkResolver.resolve(classes);
                if (linkResolved.isEmpty()) {
                    module.log(Log.WARN, null,
                            "BeatDrop Photos link capture not installed: anchors unresolved");
                } else {
                    PhotosLinkCaptureHook.installResolved(
                            module, classLoader, linkResolved.get());
                }
            } catch (Throwable failure) {
                module.log(Log.WARN, null,
                        "BeatDrop Photos backup hook not installed: " + failure);
            }
        });
    }

    private static void installResolved(XposedModule module, ClassLoader classLoader,
            PhotosBackupResolver.Resolved resolved) throws Exception {
        Class<?> resultClass = load(classLoader, resolved.resultClass());
        Class<?> uploadClass = load(classLoader, resolved.uploadResultType());
        Class<?> mediaKeyClass = load(classLoader, resolved.mediaKeyType());
        int hooked = 0;
        for (String implementer : resolved.implementerClasses()) {
            try {
                Class<?> owner = load(classLoader, implementer);
                Method method = owner.getDeclaredMethod(resolved.listenerMethod(), resultClass);
                method.setAccessible(true);
                module.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    Object event = chain.getArg(0);
                    WORKER.execute(() -> logEvent(module, event, uploadClass, mediaKeyClass));
                    return result;
                });
                hooked++;
            } catch (Throwable failure) {
                // One unhookable implementer must not lose the others, but a
                // partial install is reported honestly in the ready line.
                module.log(Log.WARN, null,
                        "BeatDrop Photos backup hook skipped an implementer: " + failure);
            }
        }
        if (hooked == 0) {
            module.log(Log.WARN, null,
                    "BeatDrop Photos backup hook not installed: no implementer hookable");
            return;
        }
        module.log(Log.INFO, null, "BeatDrop Photos backup-finished hook ready ("
                + hooked + "/" + resolved.implementerClasses().size() + " listeners)");
    }

    private static void logEvent(XposedModule module, Object event,
            Class<?> uploadClass, Class<?> mediaKeyClass) {
        try {
            if (event == null) return;
            Object upload = fieldOfType(event, uploadClass);
            String contentUri = null;
            boolean mediaKeyPresent = false;
            if (upload != null) {
                Object uri = fieldOfType(upload, android.net.Uri.class);
                if (uri != null) contentUri = uri.toString();
                mediaKeyPresent = fieldOfType(upload, mediaKeyClass) != null;
            }
            PhotosBackupEvent.parse(String.valueOf(event), contentUri, mediaKeyPresent)
                    .ifPresent(parsed -> { module.log(Log.INFO, null, parsed.logLine()); PhotosSignal.send(module, com.alroy.beatdrop.PhotosBackupProvider.METHOD_BACKUP_FINISHED, parsed.contentUri(), null); });
        } catch (Throwable ignored) {
            // Log-only diagnostics must never disturb Photos.
        }
    }

    /** First declared field assignable to {@code type}, or null. */
    private static Object fieldOfType(Object owner, Class<?> type) throws Exception {
        for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (type.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    return field.get(owner);
                }
            }
        }
        return null;
    }

    private static Class<?> load(ClassLoader classLoader, String descriptor)
            throws ClassNotFoundException {
        String name = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        return Class.forName(name, false, classLoader);
    }
}
