package com.musicalocal.app;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Plays your queue when headphones or the car connect while the app is closed (Android won't let an app open
 * itself in the background, but a music service may start on a Bluetooth connection). When you open the app
 * it takes over from the same song and second.
 */
final class NativePlayer {
    static volatile boolean active;
    static MediaPlayer mp;
    static long[] ids = new long[0];
    static int idx;
    static boolean playing;
    static Context ctx;
    static final Handler h = new Handler(Looper.getMainLooper());
    static AudioFocusRequest focus;

    static Uri uri(long id) { return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id); }

    /** Started by the Bluetooth receiver: wait until audio really goes to the headphones, then play. */
    static void begin(Context c, boolean waitForHeadphones) {
        ctx = c.getApplicationContext();
        if (MainActivity.instance != null || active) return;
        SharedPreferences p = ctx.getSharedPreferences("bt", Context.MODE_PRIVATE);
        double pos = 0;
        try {
            JSONObject s = new JSONObject(p.getString("snap", "{}"));
            JSONArray a = s.optJSONArray("ids");
            if (a == null || a.length() == 0) { PlaybackService.stopIfIdle(ctx); return; }
            ids = new long[a.length()];
            for (int i = 0; i < a.length(); i++) ids[i] = a.optLong(i);
            idx = 0;
            pos = s.optDouble("pos", 0);
        } catch (Exception e) { PlaybackService.stopIfIdle(ctx); return; }
        active = true;
        loadLyrics();
        listenNoisy(true);
        final double startAt = pos;
        final long t0 = System.currentTimeMillis();
        h.post(new Runnable() {
            @Override public void run() {
                if (!active) return;
                if (!waitForHeadphones || routedToHeadphones() || System.currentTimeMillis() - t0 > 8000) play(idx, startAt);
                else h.postDelayed(this, 300);
            }
        });
    }

    static boolean routedToHeadphones() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || t == AudioDeviceInfo.TYPE_USB_HEADSET || (android.os.Build.VERSION.SDK_INT >= 31 && (t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLE_SPEAKER))) return true;
        }
        return false;
    }

    static void play(int i, double pos) {
        if (i < 0 || i >= ids.length) { stop(); return; }
        idx = i;
        release();
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            // ask for audio focus once: asking again per song made the old request report a loss and pause the new song
            if (android.os.Build.VERSION.SDK_INT >= 26 && focus == null) {
                focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(aa)
                        .setOnAudioFocusChangeListener(f -> {
                            if (f == AudioManager.AUDIOFOCUS_LOSS) { back = false; pause(); }
                            else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { back = playing; pause(); }
                            else if (f == AudioManager.AUDIOFOCUS_GAIN && back) { back = false; resume(); }
                        }).build();
                am.requestAudioFocus(focus);
            }
            mp = new MediaPlayer();
            mp.setWakeMode(ctx, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            mp.setAudioAttributes(aa);
            mp.setDataSource(ctx, uri(ids[i]));
            mp.setOnPreparedListener(m -> {
                if (pos > 1) m.seekTo((int) (pos * 1000));
                m.setVolume(0, 0);
                m.start();
                playing = true;
                fadeIn(m);
                publish();
                h.removeCallbacks(lyTick);
                h.post(lyTick);
            });
            mp.setOnCompletionListener(m -> play(idx + 1, 0));
            mp.setOnErrorListener((m, w, x) -> { h.post(() -> play(idx + 1, 0)); return true; });
            mp.prepareAsync();
        } catch (Exception e) { h.post(() -> play(idx + 1, 0)); }
    }

    static void fadeIn(MediaPlayer m) {
        final int[] k = {0};
        h.post(new Runnable() {
            @Override public void run() {
                if (mp != m) return;
                float v = Math.min(1f, ++k[0] / 15f);
                try { m.setVolume(v, v); } catch (Exception ignored) { }
                if (v < 1f) h.postDelayed(this, 80);
            }
        });
    }

    static void pause() { if (mp != null && playing) { try { mp.pause(); } catch (Exception ignored) { } playing = false; publish(); } }
    static void resume() { if (mp != null && !playing) { try { mp.start(); } catch (Exception ignored) { } playing = true; publish(); h.removeCallbacks(lyTick); h.post(lyTick); } }

    /** Commands from the notification, lock screen, headphones and car buttons. */
    static void command(String c) {
        if ("toggle".equals(c)) { if (playing) pause(); else resume(); }
        else if ("play".equals(c)) resume();
        else if ("pause".equals(c)) pause();
        else if ("next".equals(c)) play(idx + 1, 0);
        else if ("prev".equals(c)) { if (mp != null && mp.getCurrentPosition() > 4000) { mp.seekTo(0); publish(); } else play(Math.max(0, idx - 1), 0); }
        else if (c != null && c.startsWith("seek:")) { try { mp.seekTo(Integer.parseInt(c.substring(5))); publish(); } catch (Exception ignored) { } }
    }

    /** The app opened: hand over where we are and go quiet. */
    static String takeover() {
        if (!active) return "{}";
        JSONObject o = new JSONObject();
        try {
            o.put("nid", idx < ids.length ? ids[idx] : 0);
            o.put("i", idx);
            o.put("pos", mp != null ? mp.getCurrentPosition() / 1000.0 : 0);
            o.put("playing", playing);
            JSONArray a = new JSONArray();
            for (long id : ids) a.put(id);
            o.put("ids", a);
        } catch (Exception ignored) { }
        h.removeCallbacksAndMessages(null);
        listenNoisy(false);
        active = false;
        release();
        playing = false;
        return o.toString();
    }

    static void stop() {
        h.removeCallbacksAndMessages(null);
        listenNoisy(false);
        active = false;
        release();
        playing = false;
        publish();
    }

    static boolean back;
    static JSONObject lyr;
    static android.content.BroadcastReceiver noisy;
    /** Unplugging the headphones pauses instead of moving the music to the speaker. */
    static void listenNoisy(boolean on) {
        try {
            if (on && noisy == null) {
                noisy = new android.content.BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { pause(); } };
                ctx.registerReceiver(noisy, new android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            } else if (!on && noisy != null) { ctx.unregisterReceiver(noisy); noisy = null; }
        } catch (Exception ignored) { }
    }
    static void loadLyrics() {
        lyr = null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(new java.io.File(ctx.getFilesDir(), "lysnap.json"))) {
            byte[] b = new byte[in.available()];
            int n = 0, k;
            while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
            lyr = new JSONObject(new String(b, 0, n, "UTF-8"));
        } catch (Exception ignored) { }
    }
    static final Runnable lyTick = new Runnable() {
        @Override public void run() {
            if (!active) return;
            JSONArray l = lyr == null || idx >= ids.length ? null : lyr.optJSONArray(String.valueOf(ids[idx]));
            int at = -1;
            if (l != null && mp != null) {
                double p = 0;
                try { p = mp.getCurrentPosition() / 1000.0 + .2; } catch (Exception ignored) { }
                for (int i = 0; i < l.length() && l.optJSONArray(i).optDouble(0) <= p; i++) at = i;
            }
            Widgets.lines(ctx, txt(l, at - 1), txt(l, at), txt(l, at + 1));
            if (l != null && playing) h.postDelayed(this, 400);
        }
    };
    static String txt(JSONArray l, int i) { return l == null || i < 0 || i >= l.length() ? "" : l.optJSONArray(i).optString(1); }

    static void release() {
        if (mp != null) { try { mp.stop(); } catch (Exception ignored) { } try { mp.release(); } catch (Exception ignored) { } mp = null; }
        if (!active && focus != null && android.os.Build.VERSION.SDK_INT >= 26) {
            try { ((AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocusRequest(focus); } catch (Exception ignored) { }
            focus = null;
        }
    }

    /** Same notification / lock screen as the app uses. */
    static void publish() {
        if (ctx == null) return;
        String title = "", artist = "", album = "";
        long id = idx < ids.length ? ids[idx] : 0;
        try (Cursor c = ctx.getContentResolver().query(uri(id), new String[]{MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM}, null, null, null)) {
            if (c != null && c.moveToFirst()) { title = c.getString(0); artist = c.getString(1); album = c.getString(2); }
        } catch (Exception ignored) { }
        if (artist != null && artist.equals("<unknown>")) artist = "";
        Intent i = new Intent(ctx, PlaybackService.class).setAction(PlaybackService.ACTION_UPDATE);
        i.putExtra("title", title == null ? "" : title).putExtra("artist", artist == null ? "" : artist).putExtra("album", album == null ? "" : album)
         .putExtra("playing", playing).putExtra("id", String.valueOf(id))
         .putExtra("dur", (long) (mp != null ? mp.getDuration() : 0)).putExtra("pos", (long) (mp != null ? mp.getCurrentPosition() : 0));
        try { ctx.startService(i); } catch (Exception ignored) { }
    }

    static Bitmap art(Context c, long mediaId) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, uri(mediaId));
            byte[] d = r.getEmbeddedPicture();
            return d == null ? null : BitmapFactory.decodeByteArray(d, 0, d.length);
        } catch (Exception e) { return null; }
        finally { try { r.release(); } catch (Exception ignored) { } }
    }
}
