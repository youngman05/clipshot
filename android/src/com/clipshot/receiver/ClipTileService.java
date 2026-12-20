package com.clipshot.receiver;

import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class ClipTileService extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.updateTile();
        }
    }

    @Override
    public void onClick() {
        Intent i = new Intent(getApplicationContext(), ClipSyncService.class);
        i.setAction(ClipSyncService.ACTION_PULL);
        getApplicationContext().startForegroundService(i);
    }
}
