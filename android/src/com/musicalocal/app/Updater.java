package com.musicalocal.app;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks GitHub Releases for a newer APK, downloads it and opens the system installer. */
class Updater {
    static final String REPO = "sylagge/syl-music";
    static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    static final String APK = "application/vnd.android.package-archive";

    final MainActivity a;
    String pendingUrl, pendingVersion;
    volatile boolean busy;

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
                HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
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
                String tag = j.optString("tag_name", "").replaceFirst("^[vV]", "");
                String url = null;
                long size = 0;
                JSONArray as = j.optJSONArray("assets");
                if (as != null) for (int i = 0; i < as.length(); i++) {
                    JSONObject o = as.getJSONObject(i);
                    if (o.optString("name").toLowerCase().endsWith(".apk")) { url = o.optString("browser_download_url"); size = o.optLong("size"); break; }
                }
                if (url != null && newer(tag, localVersion())) {
                    JSONObject info = new JSONObject();
                    info.put("version", tag);
                    info.put("current", localVersion());
                    info.put("notes", j.optString("body", ""));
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

    void download(String url, String version) {
        if (busy) return;
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            pendingUrl = url;
            pendingVersion = version;
            a.js("window.nativeUpdateState&&nativeUpdateState('permiso')");
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            } catch (Exception e) { a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); }
            return;
        }
        busy = true;
        final DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
        File dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null) {
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) if (f.getName().endsWith(".apk")) f.delete();
        }
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url))
                .setTitle("Actualización de Música " + version)
                .setMimeType(APK)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(a, Environment.DIRECTORY_DOWNLOADS, "musica-" + version + ".apk");
        final long id;
        try { id = dm.enqueue(r); }
        catch (Exception e) { busy = false; a.js("window.nativeUpdateError&&nativeUpdateError('No se pudo iniciar la descarga.')"); return; }
        a.js("window.nativeUpdateProgress&&nativeUpdateProgress(0)");
        new Thread(() -> {
            try {
                while (true) {
                    Thread.sleep(400);
                    Cursor c = dm.query(new DownloadManager.Query().setFilterById(id));
                    if (c == null || !c.moveToFirst()) { if (c != null) c.close(); throw new Exception("cancelada"); }
                    int st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    long got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                    long tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    c.close();
                    if (tot > 0) a.js("window.nativeUpdateProgress&&nativeUpdateProgress(" + (int) (got * 100 / tot) + ")");
                    if (st == DownloadManager.STATUS_SUCCESSFUL) break;
                    if (st == DownloadManager.STATUS_FAILED) throw new Exception("fallo");
                }
                final Uri apk = dm.getUriForDownloadedFile(id);
                a.ui.post(() -> install(apk));
            } catch (Exception e) {
                a.js("window.nativeUpdateError&&nativeUpdateError('La descarga falló. Inténtalo de nuevo.')");
            } finally { busy = false; }
        }).start();
    }

    void install(Uri apk) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(apk, APK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            a.js("window.nativeUpdateState&&nativeUpdateState('instalar')");
        } catch (Exception e) {
            a.js("window.nativeUpdateError&&nativeUpdateError('No se pudo abrir el instalador.')");
        }
    }

    /** Called when the user comes back from the "install unknown apps" settings screen. */
    void resume() {
        if (pendingUrl == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) return;
        String u = pendingUrl, v = pendingVersion;
        pendingUrl = null;
        download(u, v);
    }
}
