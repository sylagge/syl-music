package com.musicalocal.app;

import android.content.Intent;
import android.os.Build;
import android.webkit.JavascriptInterface;

public class Bridge {
    final MainActivity a;
    Bridge(MainActivity a) { this.a = a; }
    @JavascriptInterface public void requestLibrary() { a.ui.post(a::requestLibrary); }
    @JavascriptInterface public void setBackHandler(boolean on) { }
    @JavascriptInterface public String appVersion() { return a.updater.localVersion(); }
    @JavascriptInterface public void checkUpdate(boolean manual) { a.updater.check(manual); }
    @JavascriptInterface public void downloadUpdate(String url, String version) { a.ui.post(() -> a.updater.download(url, version)); }
    @JavascriptInterface public void nowPlaying(String title, String artist, String album, boolean playing, String id) {
        Intent i = new Intent(a, PlaybackService.class);
        i.setAction(PlaybackService.ACTION_UPDATE);
        i.putExtra("title", title);
        i.putExtra("artist", artist);
        i.putExtra("album", album);
        i.putExtra("playing", playing);
        i.putExtra("id", id);
        try {
            if (playing && Build.VERSION.SDK_INT >= 26) a.startForegroundService(i);
            else a.startService(i);
        } catch (Exception ignored) { }
    }
}
