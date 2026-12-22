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

/** Reads update.json from the GitHub repo, downloads a newer APK and opens the system installer. */
class Updater {
    static final String REPO = "sylagge/syl-music";
    static final String RAW = "https://raw.githubusercontent.com/" + REPO + "/main/";
    static final String API = RAW + "update.json";
    static final String APK = "application/vnd.android.package-archive";

    final MainActivity a;
    String pendingUrl, pendingVersion;
    volatile boolean busy;

    Updater(MainActivity a) { this.a = a; }

    String localVersion() {
        String o = a.ota.version(), n = apkVersion();
        return o != null && newer(o, n) ? o : n;
    }

    String apkVersion() {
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
                    // a light update only changes the screens: no package to install
                    JSONObject w = j.optJSONObject("web");
                    if (w != null && tag.equals(w.optString("version")) && w.optInt("min", Integer.MAX_VALUE) <= a.ota.apkCode() && !a.ota.isBad(tag)) {
                        info.put("kind", "web");
                        info.put("size", w.optLong("size"));
                        a.ota.offer = w;
                    }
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
        if (a.ota.offer != null && version.equals(a.ota.offer.optString("version"))) { busy = true; a.ota.fetch(this); return; }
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
                .setTitle("Actualización de Musyl " + version)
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

    /**
     * Musyl installs its own update: from Android 12 the system lets an app replace itself without asking again.
     * If the phone still wants a confirmation, UpdateRx opens it; if sessions fail, the classic installer is used.
     */
    void install(final Uri apk) {
        lastApk = apk;
        self = this;
        a.js("window.nativeUpdateState&&nativeUpdateState('instalar')");
        new Thread(() -> {
            android.content.pm.PackageInstaller pi = a.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                android.content.pm.PackageInstaller.SessionParams p = new android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                p.setAppPackageName(a.getPackageName());
                if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                id = pi.createSession(p);
                try (android.content.pm.PackageInstaller.Session s = pi.openSession(id)) {
                    try (InputStream in = a.getContentResolver().openInputStream(apk); java.io.OutputStream out = s.openWrite("musyl.apk", 0, -1)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        s.fsync(out);
                    }
                    Intent i = new Intent(a, UpdateRx.class).setAction(UpdateRx.STATUS);
                    int f = android.app.PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? android.app.PendingIntent.FLAG_MUTABLE : 0);
                    s.commit(android.app.PendingIntent.getBroadcast(a, id, i, f).getIntentSender());
                }
            } catch (Exception e) {
                if (id >= 0) try { pi.abandonSession(id); } catch (Exception ignored) { }
                a.ui.post(() -> openInstaller(apk));
            }
        }).start();
    }

    static Updater self;
    Uri lastApk;

    void openInstaller(Uri apk) {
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
