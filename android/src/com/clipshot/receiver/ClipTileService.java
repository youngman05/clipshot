package com.clipshot.receiver;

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
        new Thread(() -> ClipFetcher.fetchAndCopy(
                getApplicationContext(),
                Prefs.getServer(getApplicationContext()),
                true,
                true
        )).start();
    }
}
