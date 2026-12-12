package com.musicalocal.app;

import android.content.Intent;
import android.os.Build;
import android.webkit.JavascriptInterface;

public class Bridge {
    final MainActivity a;
    Bridge(MainActivity a) { this.a = a; }
    @JavascriptInterface public void requestLibrary() { a.ui.post(a::requestLibrary); }
    @JavascriptInterface public void setBackHandler(boolean on) { }
    /** GET for the lyrics service only; answers through window.nativeHttp(id, status, body). */
    @JavascriptInterface public void httpGet(final String id, final String url) {
        new Thread(() -> {
            int code = 0;
            String body = "";
            try {
                java.net.URL u = new java.net.URL(url);
                if (!"https".equals(u.getProtocol()) || !"lrclib.net".equals(u.getHost())) throw new Exception("host");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setRequestProperty("User-Agent", "SylMusic/" + a.updater.localVersion() + " (https://github.com/sylagge/syl-music)");
                c.setConnectTimeout(10000);
                c.setReadTimeout(12000);
                code = c.getResponseCode();
                java.io.InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
                if (in != null) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0 && bo.size() < 2_000_000) bo.write(buf, 0, n);
                    in.close();
                    body = bo.toString("UTF-8");
                }
            } catch (Exception e) { code = 0; }
            a.js("window.nativeHttp&&nativeHttp(" + org.json.JSONObject.quote(id) + "," + code + "," + org.json.JSONObject.quote(body) + ")");
        }).start();
    }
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
