package com.alroy.beatdrop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.IBinder;
import android.util.Log;
import java.io.IOException;

/**
 * Broker between the camera button and the event service. Package
 * visibility hides BeatDrop's provider and bound service from the camera
 * apps, and broadcast sender identity is not exposed, so the button
 * connects to this abstract local socket instead. The peer UID from the
 * socket credentials identifies the camera; only a trusted camera (sole
 * UID owner, platform-installed Pixel Camera or Google-signed Camera Go,
 * module loaded, device unlocked) starts the event. This service runs in
 * the foreground from when the owner opens BeatDrop until the event
 * starts, which is also what lets it start the event foreground service.
 * No media or session data crosses the socket.
 */
public final class CameraEventStartService extends Service {
    static final String SOCKET_NAME = "beatdrop-camera-event";
    private static final String CHANNEL = "camera_broker";
    private static final int NOTIFICATION = 44;
    private volatile boolean running;
    private LocalServerSocket server;

    static void start(Context context) {
        try {
            context.startForegroundService(new Intent(context, CameraEventStartService.class));
        } catch (RuntimeException e) {
            Log.i("BeatDropCamera", "BROKER_START_FAILED=" + e.getClass().getSimpleName()
                    + " msg=" + e.getMessage());
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i("BeatDropCamera", "BROKER_SERVICE_STARTED");
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "Camera event start", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle("BeatDrop")
                .setContentText("Ready to start an event from the camera")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build());
        if (!running) {
            running = true;
            new Thread(this::listen, "beatdrop-camera-broker").start();
        }
        return START_STICKY;
    }

    private void listen() {
        try {
            server = new LocalServerSocket(SOCKET_NAME);
            Log.i("BeatDropCamera", "BROKER_SOCKET_LISTENING");
            while (running) {
                try (LocalSocket peer = server.accept()) {
                    int uid = peer.getPeerCredentials().getUid();
                    String[] packages = getPackageManager().getPackagesForUid(uid);
                    String caller = packages != null && packages.length == 1 ? packages[0] : null;
                    Log.i("BeatDropCamera", "BROKER_SOCKET caller=" + caller + " uid=" + uid);
                    boolean started = false;
                    if (CameraBroker.trustedCaller(this, caller, uid)
                            && CameraBroker.unlocked(this)) {
                        PendingIntent start = EventStartCapability
                                .issueForLocalStartRequest(this);
                        if (start != null) {
                            try {
                                start.send();
                                started = true;
                            } catch (PendingIntent.CanceledException e) {
                                Log.i("BeatDropCamera", "BROKER_SEND_CANCELLED");
                            }
                        }
                    }
                    Log.i("BeatDropCamera", started ? "BROKER_ISSUED" : "BROKER_REJECTED");
                    peer.getOutputStream().write(started ? 1 : 0);
                    peer.getOutputStream().flush();
                    if (started) {
                        stopSelf();
                        return;
                    }
                } catch (IOException e) {
                    if (running) Log.i("BeatDropCamera", "BROKER_SOCKET_ERROR");
                }
            }
        } catch (IOException e) {
            Log.i("BeatDropCamera", "BROKER_SOCKET_UNAVAILABLE msg=" + e.getMessage());
            stopSelf();
        }
    }

    @Override public void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {}
        super.onDestroy();
    }
}
