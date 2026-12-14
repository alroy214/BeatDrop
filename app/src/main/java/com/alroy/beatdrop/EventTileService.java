package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** The tile opens the event controls; permission and start confirmation stay in the app. */
public final class EventTileService extends TileService {
    static final String OPEN_EVENT = "com.alroy.beatdrop.OPEN_EVENT";
    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = new EventStore(this).active();
        tile.setLabel(getString(R.string.event_tile));
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29)
            tile.setSubtitle(getString(active ? R.string.event_active : R.string.start_event));
        tile.updateTile();
    }
    @Override public void onClick() {
        super.onClick();
        unlockAndRun(() -> {
            Intent intent = new Intent(this, MainActivity.class).setAction(OPEN_EVENT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 42, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            } else openLegacy(intent);
        });
    }
    // The PendingIntent overload only exists on API 34+. Never call the legacy overload there.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @SuppressWarnings("deprecation")
    private void openLegacy(Intent intent) {
        if (Build.VERSION.SDK_INT < 34) startActivityAndCollapse(intent);
    }
    static void refresh(Context context) {
        requestListeningState(context, new ComponentName(context, EventTileService.class));
    }
}
