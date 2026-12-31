package com.musicalocal.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    static MainActivity instance;
    WebView web;
    volatile String insets = "";
    Updater updater;
    Ota ota;
    Extras extras;
    final PcRemote pc = new PcRemote(this);
    final Handler ui = new Handler(Looper.getMainLooper());
    final ArtCache artCache = new ArtCache();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        instance = this;
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(this, Thread.getDefaultUncaughtExceptionHandler()));
        ota = new Ota(this);
        updater = new Updater(this);
        extras = new Extras(this);
        noisy = new NoisyRx();
        registerReceiver(noisy, new android.content.IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        screenRx = new ScreenRx();
        android.content.IntentFilter sf = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        sf.addAction(Intent.ACTION_SCREEN_ON); sf.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenRx, sf);
        Window w = getWindow();
        w.setStatusBarColor(0xFF000000);
        w.setNavigationBarColor(0xFF000000);

        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setTextZoom(100);
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(this), "AndroidBridge");
        web.setWebViewClient(new Client(this));
        if (Build.VERSION.SDK_INT >= 30) {
            // the page draws behind the status and navigation bars; it gets their height, and the keyboard pushes it up
            w.setStatusBarColor(0);
            w.setNavigationBarColor(0);
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
            w.setDecorFitsSystemWindows(false);
            final android.widget.FrameLayout box = new android.widget.FrameLayout(this);
            box.setBackgroundColor(0xFF000000);
            box.addView(web, new android.widget.FrameLayout.LayoutParams(-1, -1));
            box.setOnApplyWindowInsetsListener((v, in) -> {
                android.graphics.Insets bars = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                int ime = in.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                v.setPadding(bars.left, 0, bars.right, ime);
                float d = getResources().getDisplayMetrics().density;
                String n = Math.round(bars.top / d) + "," + (ime > 0 ? 0 : Math.round(bars.bottom / d));
                if (!n.equals(insets)) { insets = n; js("window.nativeInsets&&nativeInsets(" + n + ")"); }
                return android.view.WindowInsets.CONSUMED;
            });
            setContentView(box);
        } else setContentView(web);
        web.loadUrl("https://" + HOST + "/index.html");
        extras.handle(getIntent());
    }

    // ---------- local "server" ----------
    WebResourceResponse serve(Uri u, Map<String, String> h) throws IOException {
        String p = u.getPath() == null ? "/" : u.getPath();
        if (p.equals("/") || p.equals("/index.html")) {
            WebResourceResponse r = new WebResourceResponse("text/html", "utf-8", ota.open());
            Map<String, String> hd = new HashMap<>();
            hd.put("Cache-Control", "no-cache");
            r.setResponseHeaders(hd);
            return r;
        }
        if (p.startsWith("/media/")) return media(Long.parseLong(p.substring(7)), h);
        if (p.startsWith("/art/")) {
            int s = 0;
            try { s = Integer.parseInt(u.getQueryParameter("s")); } catch (Exception ignored) { }
            return art(Long.parseLong(p.substring(5)), s);
        }
        if (p.startsWith("/canvas/")) { java.io.File f = canvasFile(p.substring(8)); return f.exists() ? media(Uri.fromFile(f), h, "video/mp4") : status(404); }
        if (p.startsWith("/ext/")) { Uri eu = extras.ext.get(p.substring(5)); return eu == null ? status(404) : media(eu, h); }
        return status(404);
    }

    WebResourceResponse status(int code) {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(code, code == 404 ? "Not Found" : "Error");
        return r;
    }

    WebResourceResponse media(long id, Map<String, String> h) throws IOException {
        return media(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id), h);
    }

    java.io.File canvasFile(String albumId) { return new java.io.File(new java.io.File(getFilesDir(), "canvas"), albumId.replaceAll("[^A-Za-z0-9_-]", "_") + ".mp4"); }

    WebResourceResponse media(Uri uri, Map<String, String> h) throws IOException { return media(uri, h, null); }

    WebResourceResponse media(Uri uri, Map<String, String> h, String forceMime) throws IOException {
        ContentResolver cr = getContentResolver();
        String mime = forceMime != null ? forceMime : cr.getType(uri);
        if (mime == null) mime = "audio/mpeg";
        ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
        if (pfd == null) return status(404);
        long size = pfd.getStatSize();
        FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        long start = 0, end = size - 1;
        String range = null;
        if (h != null) for (Map.Entry<String, String> e : h.entrySet()) if (e.getKey().equalsIgnoreCase("Range")) range = e.getValue();
        boolean partial = false;
        if (range != null && range.startsWith("bytes=") && size > 0) {
            String[] se = range.substring(6).split(",")[0].split("-", -1);
            try {
                if (se[0].isEmpty()) { start = Math.max(0, size - Long.parseLong(se[1])); }
                else { start = Long.parseLong(se[0]); if (se.length > 1 && !se[1].isEmpty()) end = Math.min(size - 1, Long.parseLong(se[1])); }
                partial = true;
            } catch (NumberFormatException ignored) { start = 0; end = size - 1; }
        }
        long len = Math.max(0, end - start + 1);
        // WebView skips to `start` itself; give it the file from byte 0 up to `end`.
        InputStream body = new SeekStream(in, partial ? end + 1 : size);
        WebResourceResponse r = new WebResourceResponse(mime, null, body);
        Map<String, String> hd = new HashMap<>();
        hd.put("Accept-Ranges", "bytes");
        hd.put("Access-Control-Allow-Origin", "*");
        if (partial) {
            hd.put("Content-Range", "bytes " + start + "-" + end + "/" + size);
            r.setStatusCodeAndReasonPhrase(206, "Partial Content");
        } else {
            r.setStatusCodeAndReasonPhrase(200, "OK");
        }
        r.setResponseHeaders(hd);
        return r;
    }

    WebResourceResponse art(long mediaId, int size) {
        byte[] data = size > 0 ? thumbFor(mediaId, Math.max(16, Math.min(600, size))) : artFor(mediaId);
        if (data == null) return status(404);
        WebResourceResponse r = new WebResourceResponse("image/jpeg", null, new ByteArrayInputStream(data));
        Map<String, String> hd = new HashMap<>();
        hd.put("Cache-Control", "max-age=86400");
        r.setResponseHeaders(hd);
        return r;
    }

    final Map<Long, Long> albumOf = new java.util.concurrent.ConcurrentHashMap<>();

    /** A small copy for lists: decoding a 600 px cover for a 56 dp row is what made scrolling stutter. */
    byte[] thumbFor(long mediaId, int size) {
        byte[] full = artFor(mediaId);
        if (full == null) return null;
        Long al = albumOf.get(mediaId);
        String k = "t" + size + (al != null && al > 0 ? "a" + al : "m" + mediaId) + "." + full.length;
        byte[] c = artCache.get(k);
        if (c != null) return c;
        Bitmap b = decodeScaled(full, size);
        if (b == null) return full;
        int s = Math.min(b.getWidth(), b.getHeight());
        if (s > size) {
            float f = size / (float) s;
            b = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)), Math.max(1, Math.round(b.getHeight() * f)), true);
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 86, bo);
        c = bo.toByteArray();
        artCache.put(k, c);
        return c;
    }

    // Cover for a song: system thumbnail, then the picture embedded in the file, then the album's art.
    byte[] artFor(long mediaId) {
        Long album = albumOf.get(mediaId);
        if (album != null && album > 0) {
            java.io.File f = new java.io.File(new java.io.File(getFilesDir(), "covers"), album + ".jpg");
            if (f.exists()) {
                String ko = "o" + album;
                byte[] co = artCache.get(ko);
                if (co == null) {
                    try {
                        java.io.FileInputStream fi = new java.io.FileInputStream(f);
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = fi.read(buf)) > 0) bo.write(buf, 0, n);
                        fi.close();
                        co = bo.toByteArray();
                        artCache.put(ko, co);
                    } catch (Exception ignored) { }
                }
                if (co != null) return co;
            }
        }
        String k = album != null && album > 0 ? "a" + album : "m" + mediaId;
        byte[] c = artCache.get(k);
        if (c != null) return c.length == 0 ? null : c;
        Uri media = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId);
        Bitmap bm = null;
        if (Build.VERSION.SDK_INT >= 29) {
            try { bm = getContentResolver().loadThumbnail(media, new Size(600, 600), null); } catch (Exception ignored) { }
        }
        if (bm == null) {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(this, media);
                byte[] pic = r.getEmbeddedPicture();
                if (pic != null) bm = decodeScaled(pic, 600);
            } catch (Exception ignored) {
            } finally { try { r.release(); } catch (Exception ignored) { } }
        }
        if (bm == null && album != null && album > 0) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    bm = getContentResolver().loadThumbnail(ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, album), new Size(600, 600), null);
                } else {
                    Cursor cu = getContentResolver().query(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, new String[]{MediaStore.Audio.Albums.ALBUM_ART}, MediaStore.Audio.Albums._ID + "=?", new String[]{String.valueOf(album)}, null);
                    if (cu != null) { if (cu.moveToFirst() && cu.getString(0) != null) bm = BitmapFactory.decodeFile(cu.getString(0)); cu.close(); }
                }
            } catch (Exception ignored) { }
        }
        if (bm == null) { artCache.put("m" + mediaId, new byte[0]); return null; }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, 88, bo);
        byte[] out = bo.toByteArray();
        artCache.put(k, out);
        return out;
    }

    static Bitmap decodeScaled(byte[] d, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(d, 0, d.length, o);
        int s = 1;
        while (o.outWidth / (s * 2) >= max && o.outHeight / (s * 2) >= max) s *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = s;
        return BitmapFactory.decodeByteArray(d, 0, d.length, o2);
    }

    Bitmap albumBitmap(long mediaId) {
        byte[] d = artFor(mediaId);
        return d == null ? null : BitmapFactory.decodeByteArray(d, 0, d.length);
    }

    // ---------- library ----------
    static final int REQ = 7;

    boolean hasAudioPermission() {
        String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    void requestLibrary() {
        if (hasAudioPermission()) { scan(); return; }
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, REQ);
        else
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == 52) {
            boolean ok = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
            // refused for good: Android will not show its window again, only its settings screen can turn it on
            boolean ask = !ok && Build.VERSION.SDK_INT >= 31 && shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT);
            js("window.nativeBtPerm&&nativeBtPerm(" + ok + "," + ask + ")");
            return;
        }
        if (code != REQ) return;
        if (hasAudioPermission()) scan();
        else js("nativeError('Sin permiso para leer tu música. Actívalo en Ajustes > Apps > Musyl > Permisos.')");
    }

    void scan() {
        new Thread(() -> {
            JSONArray arr = new JSONArray();
            String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.MIME_TYPE, Build.VERSION.SDK_INT >= 29 ? "relative_path" : MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DISPLAY_NAME, "album_artist"};
            String sel = MediaStore.Audio.Media.IS_MUSIC + "!=0 AND " + MediaStore.Audio.Media.DURATION + ">=20000";
            Cursor c = null;
            try {
                try { c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, sel, null, null); }
                catch (Exception e) {
                    String[] cols2 = new String[cols.length - 1];
                    System.arraycopy(cols, 0, cols2, 0, cols2.length);
                    c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols2, sel, null, null);
                }
                if (c != null) {
                    int n = c.getColumnCount();
                    while (c.moveToNext()) {
                        JSONObject o = new JSONObject();
                        o.put("id", c.getLong(0));
                        o.put("title", c.getString(1));
                        o.put("artist", c.getString(2));
                        o.put("album", c.getString(3));
                        o.put("albumId", c.getLong(4));
                        albumOf.put(c.getLong(0), c.getLong(4));
                        o.put("track", c.getInt(5));
                        o.put("year", c.getInt(6));
                        o.put("duration", c.getLong(7));
                        o.put("mime", c.getString(8));
                        String fp = c.getString(9);
                        if (fp != null) {
                            if (Build.VERSION.SDK_INT < 29) { int s = fp.lastIndexOf('/'); fp = s > 0 ? fp.substring(0, s) : fp; String ext = android.os.Environment.getExternalStorageDirectory().getPath(); if (fp.startsWith(ext)) fp = fp.substring(ext.length()); }
                            fp = fp.replaceAll("^/+|/+$", "");
                            o.put("folder", fp);
                        }
                        o.put("added", c.getLong(10));
                        o.put("file", c.getString(11));
                        if (n > 12) o.put("albumArtist", c.getString(12));
                        arr.put(o);
                    }
                }
            } catch (Exception e) {
                js("nativeError('No pude leer la biblioteca de música')");
                return;
            } finally { if (c != null) c.close(); }
            final String json = arr.toString();
            lastLibrary = json;
            ui.post(() -> web.evaluateJavascript("window.nativeLibrary(" + json + ")", null));
            if (arr.length() == 0) js("nativeError('No encontré canciones en el teléfono')");
        }).start();
    }

    void js(final String code) { ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); }); }

    NoisyRx noisy;
    static volatile long screenOffAt = 0;
    android.content.BroadcastReceiver screenRx;
    ShareServer share;
    DlnaServer dlna;
    volatile String lastLibrary = "[]";

    static void command(String c) {
        if (NativePlayer.active) { NativePlayer.command(c); return; }
        MainActivity a = instance;
        if (a != null) a.js("window.nativeCommand&&nativeCommand('" + c + "')");
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) { return pc.key(e) || super.dispatchKeyEvent(e); }

    @Override
    public void onBackPressed() {
        if (pc.on()) { pc.close(); return; }
        web.evaluateJavascript("window.nativeBack?nativeBack():false", v -> {
            if (!"true".equals(v)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (extras != null) extras.handle(i);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (extras != null) extras.result(req, res, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (updater != null) updater.resume();
    }

    @Override
    protected void onDestroy() {
        try { if (noisy != null) unregisterReceiver(noisy); } catch (Exception ignored) { }
        try { if (screenRx != null) unregisterReceiver(screenRx); } catch (Exception ignored) { }
        pc.close();
        if (share != null) { share.stop(); share = null; }
        if (dlna != null) { dlna.stop(); dlna = null; }
        if (instance == this) instance = null;
        stopService(new Intent(this, PlaybackService.class));
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }

}
