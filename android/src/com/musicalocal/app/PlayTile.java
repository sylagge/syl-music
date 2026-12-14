package com.musicalocal.app;

import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick-settings button: play/pause without opening the app. */
public class PlayTile extends TileService {
    @Override public void onStartListening() { refresh(); }
    @Override public void onClick() {
        if (MainActivity.instance != null) { MainActivity.command("toggle"); PlaybackService.isPlaying = !PlaybackService.isPlaying; refresh(); }
        else {
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivityAndCollapse(i); } catch (Exception e) { startActivity(i); }
        }
    }
    void refresh() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean p = PlaybackService.isPlaying;
        t.setState(p ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(p ? "En pausa" : "Música");
        if (android.os.Build.VERSION.SDK_INT >= 29) t.setSubtitle(PlaybackService.curTitle == null || PlaybackService.curTitle.isEmpty() ? "Reproducir" : PlaybackService.curTitle);
        if (p) t.setLabel("Pausar");
        t.updateTile();
    }
    static void ping(android.content.Context c) {
        try { TileService.requestListeningState(c, new android.content.ComponentName(c, PlayTile.class)); } catch (Exception ignored) { }
    }
}
