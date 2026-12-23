package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Quick Settings tile for the normal tier: prepares the event service
 * without opening the app. The tile API has no long-press callback
 * (long-press opens app info), so taps cycle off -> one video ->
 * persistent event -> off, and the subtitle always names the current
 * mode and what the next tap does.
 */
public final class EventTileService extends TileService {
    static final String OPEN_EVENT = "com.alroy.beatdrop.OPEN_EVENT";

    @Override public void onStartListening() {
        super.onStartListening();
        show(new EventStore(this).mode());
    }

    @Override public void onClick() {
        super.onClick();
        unlockAndRun(() -> {
            EventMode target = CapabilityTier.tileNext(new EventStore(this).mode());
            if (EventControl.apply(this, target)) {
                show(target);
                // The service persists the mode after reading its baseline;
                // re-read shortly so the tile never claims a mode that the
                // service could not start.
                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> show(new EventStore(this).mode()), 2_000);
            } else {
                openEventScreen();
            }
        });
    }

    private void show(EventMode mode) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(getString(R.string.event_tile));
        tile.setState(mode == EventMode.OFF ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(getString(switch (mode) {
                case OFF -> R.string.tile_subtitle_off;
                case ONE -> R.string.tile_subtitle_one;
                case PERSISTENT -> R.string.tile_subtitle_persistent;
            }));
            tile.setContentDescription(getString(R.string.tile_description,
                    getString(switch (mode) {
                        case OFF -> R.string.widget_state_off;
                        case ONE -> R.string.widget_state_one;
                        case PERSISTENT -> R.string.widget_state_persistent;
                    })));
        }
        tile.updateTile();
    }

    private void openEventScreen() {
        Intent intent = new Intent(this, MainActivity.class).setAction(OPEN_EVENT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 42, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } else openLegacy(intent);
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
