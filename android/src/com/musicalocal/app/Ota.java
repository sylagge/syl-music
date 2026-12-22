package com.musicalocal.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * Light updates: the screens of Musyl (one HTML file) can be replaced without installing a package.
 * The file is only accepted if it is signed with the same key as the installed app, is newer than what is there, and
 * comes from the project's own repository. If a new version fails to start twice, the one inside the app comes back.
 */
class Ota {
    final MainActivity a;
    final File dir, file;
    final SharedPreferences p;
    volatile JSONObject offer;

    Ota(MainActivity a) {
        this.a = a;
        dir = new File(a.getFilesDir(), "ota");
        file = new File(dir, "index.html");
        p = a.getSharedPreferences("ota", Context.MODE_PRIVATE);
    }

    int apkCode() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
    }

    boolean isBad(String v) { return v.equals(p.getString("bad", "")); }

    /** Version of the light update in use, or null when the app runs with what it was installed with. */
    String version() {
        String v = p.getString("v", null);
        if (v == null || !file.exists()) return null;
        return Updater.newer(v, a.updater.apkVersion()) ? v : null;
    }

    /** The page to show. Counts starts that never reach ready(), to go back on its own. */
    InputStream open() throws java.io.IOException {
        if (version() != null) {
            int tries = p.getInt("tries", 0);
            if (tries < 2) {
                p.edit().putInt("tries", tries + 1).commit();
                return new FileInputStream(file);
            }
            p.edit().putString("bad", p.getString("v", "")).remove("v").putInt("tries", 0).commit();
            file.delete();
        }
        return a.getAssets().open("index.html");
    }

    void ready() { if (p.getInt("tries", 0) != 0) p.edit().putInt("tries", 0).apply(); }

    void fetch(final Updater u) {
        final JSONObject w = offer;
        new Thread(() -> {
            try {
                String url = w.getString("url"), v = w.getString("version"), sha = w.getString("sha256");
                int min = w.getInt("min");
                if (!url.startsWith("http")) url = Updater.RAW + url;
                if (!url.startsWith(Updater.RAW)) throw new Exception("origen");
                HttpURLConnection c = (HttpURLConnection) new URL(url + "?t=" + System.currentTimeMillis()).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                long total = w.optLong("size", 0);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[32768];
                    int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        bo.write(buf, 0, n);
                        if (bo.size() > 8_000_000) throw new Exception("tamaño");
                        int pc = total > 0 ? (int) Math.min(100, bo.size() * 100L / total) : 0;
                        if (pc != last) { last = pc; a.js("window.nativeUpdateProgress&&nativeUpdateProgress(" + pc + ")"); }
                    }
                }
                byte[] d = bo.toByteArray();
                StringBuilder h = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(d)) h.append(String.format("%02x", b));
                if (!h.toString().equals(sha)) throw new Exception("archivo incompleto");
                if (!signed("musyl-web\n" + v + "\n" + min + "\n" + sha, Base64.decode(w.getString("sig"), Base64.DEFAULT))) throw new Exception("firma");
                if (min > apkCode() || !Updater.newer(v, u.localVersion())) throw new Exception("versión");
                dir.mkdirs();
                File t = new File(dir, "new.html");
                try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); o.getFD().sync(); }
                if (!t.renameTo(file)) throw new Exception("guardar");
                p.edit().putString("v", v).putInt("tries", 0).commit();
                offer = null;
                a.js("window.nativeUpdateState&&nativeUpdateState('web')");
                a.ui.postDelayed(() -> a.web.reload(), 900);
            } catch (Exception e) {
                a.js("window.nativeUpdateError&&nativeUpdateError(" + JSONObject.quote("No se pudo actualizar (" + e.getMessage() + "). Inténtalo de nuevo.") + ")");
            } finally { u.busy = false; }
        }).start();
    }

    /** True only when the text was signed with the key this very app is signed with. */
    boolean signed(String text, byte[] sig) throws Exception {
        PackageManager pm = a.getPackageManager();
        Signature[] ss;
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo i = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            ss = i.signingInfo.getApkContentsSigners();
        } else ss = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
        for (Signature s : ss) {
            X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(s.toByteArray()));
            java.security.Signature v = java.security.Signature.getInstance("SHA256withRSA");
            v.initVerify(c.getPublicKey());
            v.update(text.getBytes(StandardCharsets.UTF_8));
            if (v.verify(sig)) return true;
        }
        return false;
    }
}
