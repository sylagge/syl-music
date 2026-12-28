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
                String h = u.getHost();
                if (!"https".equals(u.getProtocol()) || !(h.equals("lrclib.net") || h.equals("music.163.com") || h.equals("api.lyrics.ovh") || h.equals("itunes.apple.com") || h.equals("raw.githubusercontent.com") || h.equals("api-lyrics.simpmusic.org") || h.equals("api.lrcmux.dev") || h.equals("api.deezer.com") || h.equals("es.wikipedia.org"))) throw new Exception("host");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setRequestProperty("User-Agent", "SylMusic/" + a.updater.localVersion() + " (https://github.com/sylagge/syl-music)");
                if (h.equals("music.163.com")) c.setRequestProperty("Referer", "https://music.163.com/");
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
    /** Downloads a cover image (Apple's public image CDN only) as the album's custom cover. */
    @JavascriptInterface public void saveCover(final String albumId, final String url) {
        new Thread(() -> {
            boolean ok = false;
            try {
                java.net.URL u = new java.net.URL(url);
                if (!"https".equals(u.getProtocol()) || !u.getHost().endsWith(".mzstatic.com")) throw new Exception("host");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                if (c.getResponseCode() == 200) {
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0 && bo.size() < 6_000_000) bo.write(buf, 0, n);
                    in.close();
                    android.graphics.Bitmap bm = MainActivity.decodeScaled(bo.toByteArray(), 1000);
                    if (bm != null) {
                        java.io.File d = new java.io.File(a.getFilesDir(), "covers");
                        d.mkdirs();
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(new java.io.File(d, Long.parseLong(albumId) + ".jpg"));
                        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fo);
                        fo.close();
                        a.artCache.evictAll();
                        ok = true;
                    }
                }
            } catch (Exception e) { ok = false; }
            a.js("window.nativeCover&&nativeCover(" + org.json.JSONObject.quote(albumId) + "," + ok + ")");
        }).start();
    }
    @JavascriptInterface public void deleteCover(String albumId) {
        try { new java.io.File(new java.io.File(a.getFilesDir(), "covers"), Long.parseLong(albumId) + ".jpg").delete(); } catch (Exception ignored) { }
        a.artCache.evictAll();
        a.js("window.nativeCover&&nativeCover(" + org.json.JSONObject.quote(albumId) + ",true)");
    }
    @JavascriptInterface public void ready() { a.ota.ready(); a.ui.post(() -> a.extras.ready()); }
    // ---------- the DJ's voice (the phone's own speech engine) ----------
    android.speech.tts.TextToSpeech tts;
    boolean ttsOk;
    @JavascriptInterface public void speak(final String text) {
        a.ui.post(() -> {
            if (tts != null) { if (ttsOk) say(text); return; }
            tts = new android.speech.tts.TextToSpeech(a.getApplicationContext(), st -> {
                ttsOk = st == android.speech.tts.TextToSpeech.SUCCESS;
                if (!ttsOk) { a.js("window.nativeSpoke&&nativeSpoke(false)"); return; }
                int r = tts.setLanguage(new java.util.Locale("es", "MX"));
                if (r < 0) tts.setLanguage(new java.util.Locale("es"));
                tts.setSpeechRate(1.06f);
                tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                    @Override public void onStart(String id) { a.js("window.nativeSpoke&&nativeSpoke(1)"); }
                    @Override public void onDone(String id) { a.js("window.nativeSpoke&&nativeSpoke(0)"); }
                    @Override public void onError(String id) { a.js("window.nativeSpoke&&nativeSpoke(0)"); }
                });
                say(text);
            });
        });
    }
    void say(String t) { tts.speak(t, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "dj"); }

    @JavascriptInterface public String output() { return a.extras.output(); }
    // dual output (Bluetooth + USB / aux at the same time)
    @JavascriptInterface public String dualDevices() { return a.dual.devices(); }
    @JavascriptInterface public void dualStart(String json) { a.dual.start(json); }
    @JavascriptInterface public void dualSet(String json) { a.dual.set(json); }
    @JavascriptInterface public void dualPush(String wet, String dry) { a.dual.push(wet, dry); }
    @JavascriptInterface public void dualCalibrate(boolean on) { a.dual.calibrate(on); }
    @JavascriptInterface public void dualHold(boolean on) { a.dual.hold(on); }
    @JavascriptInterface public void dualStop() { a.dual.stop(); }
    @JavascriptInterface public void showOutputSwitcher() { a.ui.post(() -> a.extras.showSwitcher()); }
    @JavascriptInterface public String trackInfo(String id) {
        try { return a.extras.info(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id))); }
        catch (Exception e) { return "{}"; }
    }
    @JavascriptInterface public void saveBackup(String json, String name) { a.ui.post(() -> a.extras.save(json, name)); }
    @JavascriptInterface public void openBackup() { a.ui.post(() -> a.extras.open()); }
    @JavascriptInterface public void fileBegin(String name, String mime) throws Exception { a.extras.fileBegin(name, mime); }
    @JavascriptInterface public void fileChunk(String b64) throws Exception { a.extras.fileChunk(b64); }
    @JavascriptInterface public void fileEnd() throws Exception { a.extras.fileEnd(); }
    @JavascriptInterface public void shareFile(String uri, String mime) { a.ui.post(() -> a.extras.share(uri, mime)); }
    @JavascriptInterface public String crashLog() { return CrashHandler.read(a); }
    @JavascriptInterface public String deviceInfo() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("maker", android.os.Build.MANUFACTURER);
            o.put("model", android.os.Build.MODEL);
            o.put("android", android.os.Build.VERSION.RELEASE);
            o.put("sdk", android.os.Build.VERSION.SDK_INT);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo w = android.webkit.WebView.getCurrentWebViewPackage();
                if (w != null) o.put("webview", w.versionName);
            }
        } catch (Exception ignored) { }
        return o.toString();
    }
    @JavascriptInterface public void shareText(String text) {
        a.ui.post(() -> {
            try {
                android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text).putExtra(android.content.Intent.EXTRA_SUBJECT, "Reporte de Música");
                a.startActivity(android.content.Intent.createChooser(i, "Enviar reporte"));
            } catch (Exception ignored) { }
        });
    }
    /** Decodes part of a song off the UI thread; answers through window.nativePcm(id, json). */
    @JavascriptInterface public void pcm(final String id, final String mediaId, final double start, final double dur, final int rate) {
        Decoder.stop = false;
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST);
            String r;
            try { r = Decoder.decode(a, android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(mediaId)), start, dur, rate); }
            catch (Exception e) { r = "{\"error\":\"id\"}"; }
            a.js("window.nativePcm&&nativePcm(" + org.json.JSONObject.quote(id) + "," + r + ")");
        }).start();
    }
    /** What to play if the headphones connect while the app is closed: the upcoming queue and the second you are at. */
    @JavascriptInterface public void snap(String json) {
        a.getSharedPreferences("bt", android.content.Context.MODE_PRIVATE).edit().putString("snap", json == null ? "{}" : json).apply();
    }
    @JavascriptInterface public String takeover() { return NativePlayer.takeover(); }
    @JavascriptInterface public void btAuto(boolean on) {
        a.getSharedPreferences("bt", android.content.Context.MODE_PRIVATE).edit().putBoolean("auto", on).apply();
    }
    @JavascriptInterface public void anStop() { Decoder.stop = true; }
    @JavascriptInterface public void profile(final String id, final String mediaId) {
        Decoder.stop = false;
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST);
            String r;
            try { r = Decoder.profile(a, android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(mediaId))); }
            catch (Exception e) { r = "{\"error\":\"id\"}"; }
            a.js("window.nativePcm&&nativePcm(" + org.json.JSONObject.quote(id) + "," + r + ")");
        }).start();
    }
    /** Settings for "seguir al conectar" with the app closed: on/off, the song to show, devices turned off. */
    @JavascriptInterface public void btPrefs(boolean closed, String song, String offJson) {
        try {
            java.util.HashSet<String> off = new java.util.HashSet<>();
            org.json.JSONArray j = new org.json.JSONArray(offJson == null ? "[]" : offJson);
            for (int k = 0; k < j.length(); k++) off.add(j.getString(k));
            a.getSharedPreferences("bt", android.content.Context.MODE_PRIVATE).edit().putBoolean("closed", closed).putString("song", song == null ? "" : song).putStringSet("off", off).apply();
        } catch (Exception ignored) { }
    }
    /** Android 12+ needs permission to hear about Bluetooth connections. */
    @JavascriptInterface public boolean btPerm() {
        if (Build.VERSION.SDK_INT < 31) return true;
        if (a.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true;
        a.ui.post(() -> a.requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT}, 52));
        return false;
    }
    @JavascriptInterface public boolean btHas() {
        return Build.VERSION.SDK_INT < 31 || a.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    @JavascriptInterface public void appSettings() {
        a.ui.post(() -> { try { a.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", a.getPackageName(), null))); } catch (Exception ignored) { } });
    }
    /** Lyrics around the current line, for the widgets. Goes straight to them: no notification rebuild. */
    @JavascriptInterface public void lyric3(String prev, String now, String next) {
        a.ui.post(() -> Widgets.lines(a.getApplicationContext(), prev, now, next));
    }
    /** Saved lyrics of the next songs, so the widget can show them while the app is closed. */
    @JavascriptInterface public void lySnap(String json) {
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(a.getFilesDir(), "lysnap.json"))) { o.write(json.getBytes("UTF-8")); } catch (Exception ignored) { }
    }
    /** Lowers (never raises) the media volume to pct% of the maximum; used once when the app opens. */
    @JavascriptInterface public String startVolume(int pct) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) a.getSystemService(android.content.Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            int target = Math.max(1, Math.round(max * Math.max(1, Math.min(100, pct)) / 100f));
            if (cur > target) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0);
            return "{\"before\":" + cur + ",\"after\":" + am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) + ",\"max\":" + max + "}";
        } catch (Exception e) { return "{}"; }
    }
    /** Current lyric line for the notification / lock screen ("" = show the artist). */
    @JavascriptInterface public void lyricLine(String line) {
        try {
            Intent i = new Intent(a, PlaybackService.class).setAction("line").putExtra("line", line == null ? "" : line);
            a.startService(i);
        } catch (Exception ignored) { }
    }
    @JavascriptInterface public void saveFile(String text, String name, String mime, String kind) { a.ui.post(() -> a.extras.saveAs(text, name, mime, kind)); }
    @JavascriptInterface public void openFile(String kind) { a.ui.post(() -> a.extras.openAs(kind)); }
    @JavascriptInterface public void deleteSongs(String ids) { a.ui.post(() -> a.extras.delete(ids)); }
    // ---------- Escuchar juntos ----------
    @JavascriptInterface public String shareStart() {
        try {
            if (a.share == null) {
                String k = Long.toString(new java.security.SecureRandom().nextLong() & Long.MAX_VALUE, 36);
                a.share = new ShareServer(a, k);
                return a.share.start();
            }
            return "http://" + ShareServer.ip() + ":" + a.share.port + "/?k=" + a.share.key;
        } catch (Exception e) { a.share = null; return ""; }
    }
    @JavascriptInterface public void shareStop() { if (a.share != null) { a.share.stop(); a.share = null; } }
    @JavascriptInterface public void shareState(String json) { if (a.share != null) a.share.state = json; }
    @JavascriptInterface public String sharePin() { return a.share == null ? "" : a.share.pin; }
    @JavascriptInterface public String shareIps() {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InetAddress ad : java.util.Collections.list(ni.getInetAddresses()))
                    if (ad instanceof java.net.Inet4Address && ad.isSiteLocalAddress()) arr.put(ni.getName() + " " + ad.getHostAddress());
            }
        } catch (Exception ignored) { }
        return arr.toString();
    }
    @JavascriptInterface public int shareListeners() { return a.share == null ? 0 : a.share.listeners; }
    @JavascriptInterface public long now() { return System.currentTimeMillis(); }

    // ---------- voice ----------
    @JavascriptInterface public void voice() { a.ui.post(() -> a.extras.voice()); }

    // ---------- Roku ----------
    RokuCast roku;
    RokuCast roku() { if (roku == null) roku = new RokuCast(a); return roku; }
    @JavascriptInterface public void rokuScan() { roku().scan(); }
    @JavascriptInterface public void rokuProbe(String ip) { roku().probeOne(ip); }
    @JavascriptInterface public void rokuPlay(String ip, String url, String title, String artist, String fmt, String art) { roku().play(ip, url, title, artist, fmt, art); }
    @JavascriptInterface public void rokuKey(String ip, String k) { roku().key(ip, k); }
    @JavascriptInterface public void rokuState(String ip) { roku().state(ip); }

    @JavascriptInterface public long screenOffMs() { long t = MainActivity.screenOffAt; return t == 0 ? 0 : System.currentTimeMillis() - t; }
    /** Writes a file to Download/Música without asking (used for the weekly automatic backup). */
    @JavascriptInterface public boolean saveDownload(String name, String text) {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        try {
            android.content.ContentResolver cr = a.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, u = null;
            String rel = android.os.Environment.DIRECTORY_DOWNLOADS + "/Música/";
            try (android.database.Cursor c = cr.query(col, new String[]{android.provider.MediaStore.MediaColumns._ID}, android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + android.provider.MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{name, rel}, null)) {
                if (c != null && c.moveToFirst()) u = android.content.ContentUris.withAppendedId(col, c.getLong(0));
            }
            if (u == null) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json");
                v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, rel);
                u = cr.insert(col, v);
            }
            try (java.io.OutputStream o = cr.openOutputStream(u, "wt")) { o.write(text.getBytes("UTF-8")); }
            return true;
        } catch (Exception e) { return false; }
    }
    // ---------- DLNA library for TVs ----------
    @JavascriptInterface public String dlnaStart() { try { if (a.dlna == null) { a.dlna = new DlnaServer(a); a.dlna.start(); } return a.dlna.name; } catch (Exception e) { a.dlna = null; return ""; } }
    @JavascriptInterface public void dlnaStop() { if (a.dlna != null) { a.dlna.stop(); a.dlna = null; } }

    // ---------- album canvas (user-provided looping video) ----------
    @JavascriptInterface public void pickCanvas(String albumId) { a.ui.post(() -> a.extras.pickCanvas(albumId)); }
    @JavascriptInterface public void deleteCanvas(String albumId) { a.canvasFile(albumId).delete(); }
    @JavascriptInterface public void copy(String text) { a.ui.post(() -> { try { ((android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Música", text)); } catch (Exception ignored) { } }); }
    @JavascriptInterface public String clipText() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            android.content.ClipData c = cm.getPrimaryClip();
            if (c == null || c.getItemCount() == 0) return "";
            CharSequence t = c.getItemAt(0).coerceToText(a);
            return t == null ? "" : t.toString();
        } catch (Exception e) { return ""; }
    }
    /** Downloads a canvas video from a link the user pasted (https only, up to 120 MB, must be a video). */
    @JavascriptInterface public void canvasFromUrl(final String albumId, final String url) {
        new Thread(() -> {
            String err = "";
            java.io.File f = a.canvasFile(albumId), tmp = new java.io.File(f.getPath() + ".part");
            try {
                java.net.URL u = new java.net.URL(url);
                if (!"https".equals(u.getProtocol())) throw new Exception("https");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Musica");
                int code = c.getResponseCode();
                if (code >= 400) throw new Exception("HTTP " + code);
                String ct = String.valueOf(c.getContentType()).toLowerCase();
                if (ct.contains("mpegurl")) throw new Exception("hls");
                if (!ct.startsWith("video/") && !ct.contains("octet-stream") && !ct.contains("mp4")) throw new Exception("tipo");
                f.getParentFile().mkdirs();
                long n = 0;
                try (java.io.InputStream in = c.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                    byte[] b = new byte[65536]; int k;
                    while ((k = in.read(b)) > 0) { n += k; if (n > 120L * 1024 * 1024) throw new Exception("grande"); out.write(b, 0, k); }
                }
                if (n < 10000) throw new Exception("tipo");
                if (!tmp.renameTo(f)) throw new Exception("guardar");
            } catch (Exception e) { err = String.valueOf(e.getMessage()); tmp.delete(); }
            a.js("window.nativeCanvas&&nativeCanvas(" + org.json.JSONObject.quote(albumId) + "," + err.isEmpty() + "," + org.json.JSONObject.quote(err) + ")");
        }).start();
    }
    @JavascriptInterface public String canvasList() {
        org.json.JSONArray arr = new org.json.JSONArray();
        java.io.File[] fs = new java.io.File(a.getFilesDir(), "canvas").listFiles();
        if (fs != null) for (java.io.File f : fs) if (f.getName().endsWith(".mp4")) arr.put(f.getName().replace(".mp4", ""));
        return arr.toString();
    }

    /** TV mode: sideways, no system bars, screen always on. */
    @JavascriptInterface public void tvMode(final boolean on) {
        a.ui.post(() -> {
            android.view.Window w = a.getWindow();
            a.setRequestedOrientation(on ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            if (on) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c == null) return;
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (on) c.hide(android.view.WindowInsets.Type.systemBars()); else c.show(android.view.WindowInsets.Type.systemBars());
            } else w.getDecorView().setSystemUiVisibility(on ? android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN : 0);
        });
    }
    /** Opens the phone's own "cast / mirror screen" page. */
    @JavascriptInterface public boolean castSettings() {
        for (String act : new String[]{"android.settings.CAST_SETTINGS", "com.samsung.wfd.LAUNCH_WFD_PICKER_DLG", "android.settings.WIFI_DISPLAY_SETTINGS"}) {
            try { a.startActivity(new Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; } catch (Exception ignored) { }
        }
        return false;
    }

    @JavascriptInterface public String insets() { return a.insets; }
    @JavascriptInterface public void keepOn(boolean on) {
        a.ui.post(() -> { if (on) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
    }
    /** What the "recent" and "today" widgets show. */
    @JavascriptInterface public void widgetData(String json) {
        a.getSharedPreferences("wid", android.content.Context.MODE_PRIVATE).edit().putString("d", json).apply();
        Widgets.data(a);
    }
    @JavascriptInterface public String appVersion() { return a.updater.localVersion(); }
    @JavascriptInterface public void checkUpdate(boolean manual) { a.updater.check(manual); }
    @JavascriptInterface public void downloadUpdate(String url, String version) { a.ui.post(() -> a.updater.download(url, version)); }
    @JavascriptInterface public void nowPlaying(String title, String artist, String album, boolean playing, String id, double dur, double pos) {
        Intent i = new Intent(a, PlaybackService.class);
        i.setAction(PlaybackService.ACTION_UPDATE);
        i.putExtra("title", title);
        i.putExtra("artist", artist);
        i.putExtra("album", album);
        i.putExtra("playing", playing);
        i.putExtra("id", id);
        i.putExtra("dur", (long) dur);
        i.putExtra("pos", (long) pos);
        try {
            if (playing && Build.VERSION.SDK_INT >= 26) a.startForegroundService(i);
            else a.startService(i);
        } catch (Exception ignored) { }
    }

    // ---------- Dolby Atmos / audio espacial del teléfono ----------
    @JavascriptInterface public String soundFx() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            boolean dolby = false; String name = "";
            for (android.media.audiofx.AudioEffect.Descriptor d : android.media.audiofx.AudioEffect.queryEffects()) {
                String n = (d.name + " " + d.implementor).toLowerCase();
                if (n.contains("dolby") || n.contains("dap") && n.contains("atmos")) { dolby = true; name = d.name; break; }
            }
            if (!dolby) { try { a.getPackageManager().getPackageInfo("com.dolby.daxappui", 0); dolby = true; name = "Dolby Atmos"; } catch (Exception ignored) { } }
            if (!dolby) { try { a.getPackageManager().getPackageInfo("com.dolby.dax2appUI", 0); dolby = true; name = "Dolby Atmos"; } catch (Exception ignored) { } }
            o.put("dolby", dolby); o.put("name", name);
            String brand = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase();
            o.put("brand", brand);
            Intent fx = new Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
            o.put("panel", fx.resolveActivity(a.getPackageManager()) != null);
            if (Build.VERSION.SDK_INT >= 32) {
                android.media.Spatializer sp = ((android.media.AudioManager) a.getSystemService(android.content.Context.AUDIO_SERVICE)).getSpatializer();
                o.put("spatial", sp.getImmersiveAudioLevel() != android.media.Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE);
                o.put("spatialOn", sp.isEnabled() && sp.isAvailable());
            }
        } catch (Exception ignored) { }
        return o.toString();
    }
    @JavascriptInterface public String openSoundFx() {
        final String[] r = {"none"};
        try {
            Intent fx = new Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                    .putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, 0)
                    .putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, a.getPackageName())
                    .putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC);
            if (fx.resolveActivity(a.getPackageManager()) != null) { a.ui.post(() -> { try { a.startActivityForResult(fx, 41); } catch (Exception ignored) { } }); return "panel"; }
            for (String pkg : new String[]{"com.dolby.daxappui", "com.dolby.dax2appUI"}) {
                Intent l = a.getPackageManager().getLaunchIntentForPackage(pkg);
                if (l != null) { a.ui.post(() -> { try { a.startActivity(l); } catch (Exception ignored) { } }); return "app"; }
            }
            Intent st = new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS);
            a.ui.post(() -> { try { a.startActivity(st); } catch (Exception ignored) { } });
            r[0] = "settings";
        } catch (Exception ignored) { }
        return r[0];
    }
}
