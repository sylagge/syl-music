package com.musicalocal.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Reads update.json from the GitHub repo, and hands a newer APK to the browser. */
class Updater {
    static final String REPO = "sylagge/syl-music";
    static final String RAW = "https://raw.githubusercontent.com/" + REPO + "/main/";
    static final String API = RAW + "update.json";

    final MainActivity a;

    Updater(MainActivity a) { this.a = a; }

    String localVersion() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    static boolean newer(String remote, String local) {
        String[] r = remote.split("\\."), l = local.split("\\.");
        for (int i = 0; i < Math.max(r.length, l.length); i++) {
            int x = i < r.length ? num(r[i]) : 0, y = i < l.length ? num(l[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    static int num(String s) {
        String d = s.replaceAll("[^0-9]", "");
        try { return d.isEmpty() ? 0 : Integer.parseInt(d); } catch (Exception e) { return 0; }
    }

    void check(final boolean manual) {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API + "?t=" + System.currentTimeMillis()).openConnection();
                c.setUseCaches(false);
                c.setRequestProperty("User-Agent", "SylMusic-Android");
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                int code = c.getResponseCode();
                if (code == 404) { if (manual) a.js("window.nativeUpdate&&nativeUpdate(null,true)"); return; }
                if (code != 200) throw new Exception("HTTP " + code);
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
                JSONObject j = new JSONObject(bo.toString("UTF-8"));
                String tag = j.optString("version", "").replaceFirst("^[vV]", "");
                String url = j.optString("apk", "");
                if (!url.startsWith("http")) url = url.isEmpty() ? null : RAW + url;
                long size = j.optLong("size", 0);
                if (url != null && newer(tag, localVersion())) {
                    JSONObject info = new JSONObject();
                    info.put("version", tag);
                    info.put("current", localVersion());
                    info.put("notes", j.optString("notes", ""));
                    info.put("url", url);
                    info.put("size", size);
                    a.js("window.nativeUpdate&&nativeUpdate(" + info + "," + manual + ")");
                } else if (manual) {
                    a.js("window.nativeUpdate&&nativeUpdate(null,true)");
                }
            } catch (Exception e) {
                if (manual) a.js("window.nativeUpdateError&&nativeUpdateError('No pude revisar si hay actualizaciones. Revisa tu conexión.')");
            }
        }).start();
    }

    /**
     * The browser downloads the APK and Android installs it. Musyl never installs packages itself: apps from outside the
     * Play Store that can do so are treated as suspicious by Play Protect.
     */
    void download(String url, String version) {
        if (url == null || !url.startsWith(RAW)) { a.js("window.nativeUpdateError&&nativeUpdateError('Enlace de descarga no válido.')"); return; }
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
            a.js("window.nativeUpdateState&&nativeUpdateState('navegador')");
        } catch (Exception e) { a.js("window.nativeUpdateError&&nativeUpdateError('No encontré un navegador para descargar.')"); }
    }

    /** Removes APKs left behind by older versions, which downloaded updates inside the app. */
    void clean() {
        new Thread(() -> {
            File dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            File[] old = dir == null ? null : dir.listFiles();
            if (old != null) for (File f : old) if (f.getName().endsWith(".apk")) f.delete();
        }).start();
    }
}
