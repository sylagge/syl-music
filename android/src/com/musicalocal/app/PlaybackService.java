package com.musicalocal.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class PlaybackService extends Service {
    static final String ACTION_UPDATE = "update", CH = "playback";
    static final int NID = 1;
    MediaSession session;
    PowerManager.WakeLock wake;
    static volatile boolean sharing, isPlaying;
    static volatile String curTitle = "";
    static PlaybackService inst;

    /** Re-evaluates foreground state (sharing keeps the app awake even while paused). */
    static void refresh(android.content.Context c) {
        try { c.startService(new Intent(c, PlaybackService.class).setAction("refresh")); } catch (Exception ignored) { }
    }
    String title = "", artist = "", album = "", albumId = "", line = "";
    boolean playing;
    long dur, pos, posAt;
    Bitmap art;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Reproducción", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        session = new MediaSession(this, "MusicaLocal");
        session.setCallback(new SessionCb());
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        session.setSessionActivity(PendingIntent.getActivity(this, 9, open, PendingIntent.FLAG_IMMUTABLE));
        session.setActive(true);
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "musicalocal:play");
        wake.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if ("refresh".equals(a)) {
            if (!title.isEmpty()) update(); else if (!sharing) stopSelf();
        } else if ("line".equals(a)) {
            String l = nz(i.getStringExtra("line"));
            // lyric line on the lock screen: only while the screen is on, and at most every 2.5 s
            boolean on = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
            long now = android.os.SystemClock.elapsedRealtime();
            if (!l.equals(line)) { line = l; if (!title.isEmpty() && on && now - lastLine > 2500) { lastLine = now; lineOnly = true; update(); lineOnly = false; } }
        } else if (ACTION_UPDATE.equals(a)) {
            String nt = nz(i.getStringExtra("title"));
            if (!nt.equals(title)) line = "";
            title = nt;
            artist = nz(i.getStringExtra("artist"));
            album = nz(i.getStringExtra("album"));
            playing = i.getBooleanExtra("playing", false);
            dur = i.getLongExtra("dur", 0);
            pos = i.getLongExtra("pos", 0);
            posAt = android.os.SystemClock.elapsedRealtime();
            String aid = nz(i.getStringExtra("id"));
            if (!aid.equals(albumId)) {
                albumId = aid;
                art = null;
                MainActivity m = MainActivity.instance;
                if (!aid.isEmpty()) { try { art = small(m != null ? m.albumBitmap(Long.parseLong(aid)) : NativePlayer.art(this, Long.parseLong(aid))); } catch (Exception ignored) { } }
            }
            update();
        } else if ("native".equals(a)) {
            // Bluetooth connected while the app is closed: be a foreground service right away, then play
            needFg = true;
            if (title.isEmpty()) { title = "Musyl"; artist = "Conectando…"; }
            update();
            NativePlayer.begin(this, true);
        } else if ("wtoggle".equals(a) || "wnext".equals(a) || "wprev".equals(a)) {
            // widget buttons: control the app, or start playing from the widget with the app closed
            needFg = true;
            if (title.isEmpty()) { title = "Musyl"; artist = ""; }
            update();
            String cmd = a.substring(1);
            if (MainActivity.instance == null && !NativePlayer.active) {
                if ("toggle".equals(cmd)) NativePlayer.begin(this, false);
                else { needFg = false; update(); }
            } else MainActivity.command(cmd);
        } else if ("toggle".equals(a) || "next".equals(a) || "prev".equals(a)) {
            MainActivity.command(a);
        } else if ("close".equals(a)) {
            MainActivity.command("pause");
            if (NativePlayer.active) NativePlayer.stop();
            stopForeground(true);
            stopSelf();
        } else if (a == null && !playing) {
            // restarted by the system with nothing to play
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    long lastLine;
    boolean lineOnly;
    boolean needFg;
    final android.os.Handler wh = new android.os.Handler(android.os.Looper.getMainLooper());
    final Runnable wtick = new Runnable() {
        @Override public void run() {
            if (!playing) return;
            if (((PowerManager) getSystemService(POWER_SERVICE)).isInteractive()) Widgets.tick(PlaybackService.this);
            wh.postDelayed(this, 4000);
        }
    };
    // the lock screen and media controls re-process the artwork on every update: keep it small
    static Bitmap small(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), m = Math.max(w, h);
        if (m <= 512) return b;
        float k = 512f / m;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
    }

    static void stopIfIdle(android.content.Context c) {
        try { c.startService(new Intent(c, PlaybackService.class).setAction("close")); } catch (Exception ignored) { }
    }

    static String nz(String s) { return s == null ? "" : s; }

    PendingIntent act(String a, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void update() {
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, line.isEmpty() ? artist : line)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, line.isEmpty() ? artist : line)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, album);
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        if (dur > 0) md.putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
        session.setMetadata(md.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, playing ? 1f : 0f, posAt)
                .build());

        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        nb.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(!line.isEmpty() ? line : artist.isEmpty() ? album : artist)
                .setSubText(line.isEmpty() ? null : artist)
                .setLargeIcon(art)
                .setColor(0xFFFA2D48)
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 8, open, PendingIntent.FLAG_IMMUTABLE))
                .setDeleteIntent(act("close", 5))
                .addAction(new Notification.Action.Builder(R.drawable.ic_prev, "Anterior", act("prev", 1)).build())
                .addAction(new Notification.Action.Builder(playing ? R.drawable.ic_pause : R.drawable.ic_play, playing ? "Pausa" : "Reproducir", act("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(R.drawable.ic_next, "Siguiente", act("next", 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        Notification n = nb.build();
        if (!lineOnly) {
            WidgetProvider.push(this, title, artist, art, playing);
            Widgets.push(this, title, artist, art, playing, dur, pos);
        }
        wh.removeCallbacks(wtick);
        if (playing) wh.postDelayed(wtick, 4000);

        if (isPlaying != playing || !title.equals(curTitle)) { isPlaying = playing; curTitle = title; PlayTile.ping(this); }
        if (playing || sharing || needFg) {
            if (playing) needFg = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(NID, n);
            } catch (Exception e) {
                getSystemService(NotificationManager.class).notify(NID, n);
            }
            if (!wake.isHeld()) wake.acquire(6 * 60 * 60 * 1000L);
        } else {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH); else stopForeground(false);
            getSystemService(NotificationManager.class).notify(NID, n);
            if (wake.isHeld()) wake.release();
        }
    }

    @Override
    public void onDestroy() {
        if (wake != null && wake.isHeld()) wake.release();
        if (session != null) session.release();
        getSystemService(NotificationManager.class).cancel(NID);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
