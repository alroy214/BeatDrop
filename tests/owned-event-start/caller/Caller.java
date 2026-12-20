package com.alroy.eventproof.caller;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.Button;

public final class Caller extends Activity {
    private IBinder broker;
    private boolean bound;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) { broker = service; }
        @Override public void onServiceDisconnected(ComponentName name) { broker = null; }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Button button = new Button(this);
        button.setText("Start synthetic event");
        button.setOnClickListener(v -> {
            if (broker == null || !hasWindowFocus()) return;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken("com.alroy.eventproof.TOKEN");
                if (!broker.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)) return;
                reply.readException();
                PendingIntent start = reply.readTypedObject(PendingIntent.CREATOR);
                if (hasWindowFocus() && start != null) start.send();
            } catch (RemoteException | PendingIntent.CanceledException | RuntimeException rejected) {
                button.setText("Synthetic start rejected");
            } finally { data.recycle(); reply.recycle(); }
        });
        setContentView(button);
    }
    @Override protected void onStart() {
        super.onStart();
        try {
            bound = bindService(new Intent().setClassName("com.alroy.eventproof.publisher",
                    "com.alroy.eventproof.publisher.Broker"), connection, BIND_AUTO_CREATE);
        } catch (SecurityException rejected) { bound = false; }
    }
    @Override protected void onStop() {
        broker = null;
        if (bound) { unbindService(connection); bound = false; }
        super.onStop();
    }
}
