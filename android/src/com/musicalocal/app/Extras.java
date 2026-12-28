package com.musicalocal.app;

import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Output device, quality info, "open with", backups and library watching. */
class Extras {
    final MainActivity a;
    final AudioManager am;
    final Map<String, Uri> ext = new HashMap<>();
    final List<String> pendingJs = new ArrayList<>();
    boolean ready;
    int extN = 0;
    String pendingBackup;
    static final int REQ_SAVE = 31, REQ_OPEN = 32, REQ_DELETE = 33, REQ_VOICE = 34, REQ_CANVAS = 35;
    String pendingCanvas;
    String pendingMime = "application/json", pendingKind = "backup", openKind = "backup", pendingDelete;

    Extras(MainActivity a) {
        this.a = a;
        am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        am.registerAudioDeviceCallback(new OutCb(this), new Handler(Looper.getMainLooper()));
        a.getContentResolver().registerContentObserver(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, new LibObserver(this));
    }

    // ---------- output device ----------
    static int rank(int t) {
        switch (t) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return 10;
            case 26: case 27: return 9;          // BLE headset / speaker (API 31)
            case AudioDeviceInfo.TYPE_HEARING_AID: return 8;
            case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_DEVICE: return 7;
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET: return 6;
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return 1;
            default: return 0;
        }
    }

    String output() {
        AudioDeviceInfo best = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (best == null || rank(d.getType()) > rank(best.getType())) best = d;
        JSONObject o = new JSONObject();
        try {
            int t = best == null ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : best.getType();
            String type = t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 || t == 27 || t == AudioDeviceInfo.TYPE_HEARING_AID ? "bt"
                    : t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_DEVICE ? "usb"
                    : t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_WIRED_HEADSET ? "wired" : "speaker";
            String name = best == null || type.equals("speaker") ? "" : String.valueOf(best.getProductName());
            if (name.isEmpty() || name.equals("null")) name = type.equals("bt") ? "Bluetooth" : type.equals("wired") ? "Audífonos con cable" : type.equals("usb") ? "Audio USB" : "Este teléfono";
            o.put("type", type);
            o.put("name", name);
        } catch (Exception ignored) { }
        return o.toString();
    }

    void pushOutput() { a.js("window.nativeOutput&&nativeOutput(" + output() + ");window.nativeDualDevices&&nativeDualDevices()"); }

    void showSwitcher() {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                if (android.media.MediaRouter2.getInstance(a).showSystemOutputSwitcher()) return;
            } else if (Build.VERSION.SDK_INT >= 30) {
                Intent i = new Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui").putExtra("package_name", a.getPackageName());
                a.sendBroadcast(i);
                return;
            }
        } catch (Exception ignored) { }
        try { a.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ignored) { }
    }

    // ---------- quality ----------
    String info(Uri u) {
        JSONObject o = new JSONObject();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(a, u);
            put(o, "bitrate", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE));
            put(o, "mime", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE));
            if (Build.VERSION.SDK_INT >= 31) {
                put(o, "rate", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE));
                put(o, "bits", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE));
            }
            put(o, "title", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            put(o, "artist", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            put(o, "album", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
        } catch (Exception ignored) {
        } finally { try { r.release(); } catch (Exception ignored) { } }
        return o.toString();
    }

    static void put(JSONObject o, String k, String v) { try { if (v != null) o.put(k, v); } catch (Exception ignored) { } }

    // ---------- open with / share ----------
    void handle(Intent i) {
        if (i == null) return;
        if ("com.musicalocal.app.RESUME".equals(i.getAction())) {
            try { ((android.app.NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(77); } catch (Exception ignored) { }
            run("window.nativeResume&&nativeResume()");
            return;
        }
        if ("com.musicalocal.app.GO".equals(i.getAction()) && i.getData() != null) {
            List<String> g = i.getData().getPathSegments();
            if (g.size() > 1) run("window.nativeGo&&nativeGo(" + JSONObject.quote(g.get(0)) + "," + JSONObject.quote(g.get(1)) + ")");
            i.setAction(null);
            return;
        }
        if ("android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(i.getAction())) {
            String q = i.getStringExtra(android.app.SearchManager.QUERY);
            run("window.nativeAssistant&&nativeAssistant(" + JSONObject.quote(q == null ? "" : q) + ")");
            return;
        }
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) u = i.getData();
        else if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return;
        List<String> seg = u.getPathSegments();
        if ("media".equals(u.getAuthority()) && seg.size() >= 4 && "audio".equals(seg.get(seg.size() - 3))) {
            run("window.nativeOpenId&&nativeOpenId(" + JSONObject.quote(seg.get(seg.size() - 1)) + ")");
            return;
        }
        String id = "x" + (++extN);
        ext.put(id, u);
        String name = "";
        try (Cursor c = a.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) { }
        try {
            JSONObject o = new JSONObject(info(u));
            o.put("id", id);
            o.put("name", name == null ? "" : name);
            run("window.nativeOpenExt&&nativeOpenExt(" + o + ")");
        } catch (Exception ignored) { }
    }

    void run(String code) { if (ready) a.js(code); else pendingJs.add(code); }

    void ready() {
        ready = true;
        for (String c : pendingJs) a.js(c);
        pendingJs.clear();
        pushOutput();
    }

    // ---------- backups (Storage Access Framework) ----------
    void save(String json, String name) { saveAs(json, name, "application/json", "backup"); }

    void saveAs(String text, String name, String mime, String kind) {
        pendingBackup = text;
        pendingMime = mime;
        pendingKind = kind;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name);
        a.startActivityForResult(i, REQ_SAVE);
    }

    void open() { openAs("backup"); }

    void openAs(String kind) {
        openKind = kind;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        a.startActivityForResult(i, REQ_OPEN);
    }

    void result(int req, int res, Intent data) {
        Uri u = data == null ? null : data.getData();
        if (req == REQ_SAVE) {
            boolean ok = false;
            if (res == android.app.Activity.RESULT_OK && u != null && pendingBackup != null) {
                try (OutputStream os = a.getContentResolver().openOutputStream(u, "wt")) { os.write(pendingBackup.getBytes("UTF-8")); ok = true; } catch (Exception ignored) { }
            }
            pendingBackup = null;
            if ("backup".equals(pendingKind)) a.js("window.nativeBackupSaved&&nativeBackupSaved(" + ok + ")");
            else a.js("window.nativeFileSaved&&nativeFileSaved(" + JSONObject.quote(pendingKind) + "," + ok + ")");
        } else if (req == REQ_OPEN && res == android.app.Activity.RESULT_OK && u != null) {
            try (InputStream in = a.getContentResolver().openInputStream(u)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 20_000_000) bo.write(buf, 0, n);
                if ("backup".equals(openKind)) a.js("window.nativeRestore&&nativeRestore(" + JSONObject.quote(bo.toString("UTF-8")) + ")");
                else a.js("window.nativeFileOpened&&nativeFileOpened(" + JSONObject.quote(openKind) + "," + JSONObject.quote(bo.toString("UTF-8")) + "," + JSONObject.quote(displayName(u)) + ")");
            } catch (Exception e) { a.js("window.nativeError&&nativeError('No se pudo leer el archivo')"); }
        } else if (req == REQ_CANVAS) {
            final String id = pendingCanvas; pendingCanvas = null;
            final Uri cu = res == android.app.Activity.RESULT_OK && data != null ? data.getData() : null;
            if (id == null) return;
            if (cu == null) { a.js("window.nativeCanvas&&nativeCanvas(" + JSONObject.quote(id) + ",false,'cancel')"); return; }
            new Thread(() -> {
                String err = "";
                try {
                    java.io.File f = a.canvasFile(id), tmp = new java.io.File(f.getPath() + ".part");
                    f.getParentFile().mkdirs();
                    long n = 0;
                    try (InputStream in = a.getContentResolver().openInputStream(cu); java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                        byte[] b = new byte[65536]; int k;
                        while ((k = in.read(b)) > 0) { n += k; if (n > 120L * 1024 * 1024) throw new Exception("grande"); out.write(b, 0, k); }
                    }
                    if (!tmp.renameTo(f)) throw new Exception("guardar");
                } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                a.js("window.nativeCanvas&&nativeCanvas(" + JSONObject.quote(id) + "," + err.isEmpty() + "," + JSONObject.quote(err) + ")");
            }).start();
        } else if (req == REQ_VOICE) {
            org.json.JSONArray arr = new org.json.JSONArray();
            if (res == android.app.Activity.RESULT_OK && data != null) {
                java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (r != null) for (String s : r) arr.put(s);
            }
            a.js("window.nativeVoice&&nativeVoice(" + arr + ")");
        } else if (req == REQ_DELETE) {
            boolean ok = res == android.app.Activity.RESULT_OK;
            a.js("window.nativeDeleted&&nativeDeleted(" + ok + "," + JSONObject.quote(pendingDelete == null ? "" : pendingDelete) + ")");
            pendingDelete = null;
        }
    }

    /** Android's own speech recognizer (it handles the microphone, the app needs no permission). */
    void voice() {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "es-MX")
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "¿Qué quieres escuchar?")
                .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra("android.speech.extra.PREFER_OFFLINE", true);
        try { a.startActivityForResult(i, REQ_VOICE); }
        catch (Exception e) { a.js("window.nativeVoice&&nativeVoice(null)"); }
    }

    /** Lets the user pick a short video to loop behind the player for an album ("canvas"). */
    void pickCanvas(String albumId) {
        pendingCanvas = albumId;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*");
        try { a.startActivityForResult(i, REQ_CANVAS); } catch (Exception e) { a.js("window.nativeCanvas&&nativeCanvas(" + JSONObject.quote(albumId) + ",false,'')"); }
    }

    String displayName(Uri u) {
        try (android.database.Cursor c = a.getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return "";
    }

    /** Deletes songs from the phone; Android 11+ asks the user in its own dialog. */
    void delete(String ids) {
        java.util.ArrayList<Uri> us = new java.util.ArrayList<>();
        for (String s : ids.split(",")) { try { us.add(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(s.trim()))); } catch (Exception ignored) { } }
        if (us.isEmpty()) return;
        pendingDelete = ids;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.app.PendingIntent pi = android.provider.MediaStore.createDeleteRequest(a.getContentResolver(), us);
                a.startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE, null, 0, 0, 0);
            } else {
                int n = 0;
                for (Uri u : us) { try { n += a.getContentResolver().delete(u, null, null); } catch (Exception ignored) { } }
                a.js("window.nativeDeleted&&nativeDeleted(" + (n > 0) + "," + JSONObject.quote(ids) + ")");
                pendingDelete = null;
            }
        } catch (Exception e) {
            a.js("window.nativeDeleted&&nativeDeleted(false," + JSONObject.quote(ids) + ")");
            pendingDelete = null;
        }
    }

    // ---------- saving clips to the gallery ----------
    OutputStream clipOut;
    Uri clipUri;
    String clipMime;

    void fileBegin(String name, String mime) throws Exception {
        clipMime = mime;
        if (Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
            boolean img = mime.startsWith("image/");
            v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, img ? "Pictures/Música" : "Movies/Música");
            v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            clipUri = a.getContentResolver().insert(img ? android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI : android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            clipOut = a.getContentResolver().openOutputStream(clipUri);
        } else {
            java.io.File f = new java.io.File(a.getExternalFilesDir(mime.startsWith("image/") ? android.os.Environment.DIRECTORY_PICTURES : android.os.Environment.DIRECTORY_MOVIES), name);
            clipUri = Uri.fromFile(f);
            clipOut = new java.io.FileOutputStream(f);
        }
    }

    void fileChunk(String b64) throws Exception { clipOut.write(android.util.Base64.decode(b64, android.util.Base64.DEFAULT)); }

    void fileEnd() throws Exception {
        clipOut.close();
        clipOut = null;
        if (Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
            a.getContentResolver().update(clipUri, v, null, null);
        }
        a.js("window.nativeFileSaved&&nativeFileSaved(" + JSONObject.quote(clipUri.toString()) + "," + JSONObject.quote(clipMime) + ")");
    }

    void share(String uri, String mime) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "Compartir clip"));
        } catch (Exception e) { a.js("window.nativeError&&nativeError('No se pudo compartir el clip')"); }
    }

    // ---------- library watching ----------
    final Runnable rescan = new Rescan(this);
    void libraryChanged() { a.ui.removeCallbacks(rescan); a.ui.postDelayed(rescan, 4000); }
}

class OutCb extends AudioDeviceCallback {
    final Extras x;
    OutCb(Extras x) { this.x = x; }
    @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { x.pushOutput(); }
    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { x.pushOutput(); }
}

class LibObserver extends ContentObserver {
    final Extras x;
    LibObserver(Extras x) { super(new Handler(Looper.getMainLooper())); this.x = x; }
    @Override public void onChange(boolean self) { x.libraryChanged(); }
}

class Rescan implements Runnable {
    final Extras x;
    Rescan(Extras x) { this.x = x; }
    @Override public void run() { if (x.a.hasAudioPermission()) x.a.scan(); }
}
