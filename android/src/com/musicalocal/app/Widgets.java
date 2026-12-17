package com.musicalocal.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.widget.RemoteViews;

/** The three home-screen widgets (small, medium, large with lyrics): blurred cover background, cover crossfade, progress. */
final class Widgets {
    static String title = "Música", artist = "Toca para abrir", line = "", key = "";
    static Bitmap art, bg;
    static boolean playing;
    static long dur, pos, posAt;
    static int flip = 0, partials = 0;
    static final Class<?>[] KINDS = {WidgetS.class, WidgetM.class, WidgetL.class};
    static final int[] LAYOUTS = {R.layout.widget_s, R.layout.widget_m, R.layout.widget_l};

    static void push(Context c, String t, String a, Bitmap cover, boolean pl, String ln, long d, long p) {
        String k = t + "\u0001" + a;
        boolean changed = !k.equals(key);
        if (changed || (cover != null && art == null)) {
            key = k;
            art = cover == null ? null : rounded(square(cover, 256), 34);
            bg = cover == null ? null : blur(cover);
            if (changed) flip ^= 1;
        }
        title = t == null || t.isEmpty() ? "Música" : t;
        artist = a == null ? "" : a;
        playing = pl;
        line = ln == null ? "" : ln;
        dur = d;
        pos = p;
        posAt = SystemClock.elapsedRealtime();
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int i = 0; i < KINDS.length; i++) {
            int[] ids;
            try { ids = m.getAppWidgetIds(new ComponentName(c, KINDS[i])); } catch (Exception e) { continue; }
            if (ids.length == 0) continue;
            try {
                if (changed && partials < 8) {
                    // new song: crossfade the cover (a partial update keeps the flipper alive so its animation runs)
                    RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
                    fill(c, v, i, true);
                    m.partiallyUpdateAppWidget(ids, v);
                } else {
                    m.updateAppWidget(ids, views(c, i));
                }
            } catch (Exception ignored) { }
        }
        if (changed) partials = partials < 8 ? partials + 1 : 0;
    }

    /** Moves the progress bar (and the lyric line) without re-sending the pictures. */
    static void tick(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int i = 1; i < KINDS.length; i++) {
            try {
                int[] ids = m.getAppWidgetIds(new ComponentName(c, KINDS[i]));
                if (ids.length == 0) continue;
                RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
                long p = pos + (playing ? SystemClock.elapsedRealtime() - posAt : 0);
                v.setProgressBar(R.id.w_prog, 1000, dur > 0 ? (int) Math.min(1000, p * 1000 / dur) : 0, false);
                if (i == 2) v.setTextViewText(R.id.w_line, line.isEmpty() ? (playing ? "♪" : "") : line);
                m.partiallyUpdateAppWidget(ids, v);
            } catch (Exception ignored) { }
        }
    }

    static RemoteViews views(Context c, int kind) {
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[kind]);
        fill(c, v, kind, false);
        v.setDisplayedChild(R.id.w_flip, flip);
        return v;
    }

    static void fill(Context c, RemoteViews v, int kind, boolean animateCover) {
        int target = flip == 0 ? R.id.w_art0 : R.id.w_art1;
        if (art != null) v.setImageViewBitmap(target, art); else v.setImageViewResource(target, R.mipmap.ic_launcher);
        if (animateCover) v.showNext(R.id.w_flip);
        if (bg != null && kind > 0) v.setImageViewBitmap(R.id.w_bg, bg);
        v.setTextViewText(R.id.w_title, title);
        v.setTextViewText(R.id.w_artist, artist);
        v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        v.setInt(R.id.w_play, "setColorFilter", 0xFF111114);
        if (kind > 0) {
            long p = pos + (playing ? SystemClock.elapsedRealtime() - posAt : 0);
            v.setProgressBar(R.id.w_prog, 1000, dur > 0 ? (int) Math.min(1000, p * 1000 / dur) : 0, false);
            v.setOnClickPendingIntent(R.id.w_prev, svc(c, "wprev", 1));
            v.setOnClickPendingIntent(R.id.w_next, svc(c, "wnext", 3));
        }
        if (kind == 2) v.setTextViewText(R.id.w_line, line.isEmpty() ? (playing ? "♪" : "") : line);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.w_play, svc(c, "wtoggle", 2));
    }

    static PendingIntent svc(Context c, String action, int code) {
        Intent i = new Intent(c, PlaybackService.class).setAction(action);
        int f = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        // a widget tap may start the music service even with the app closed
        return Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(c, 200 + code, i, f) : PendingIntent.getService(c, 200 + code, i, f);
    }

    static Bitmap square(Bitmap b, int size) {
        int s = Math.min(b.getWidth(), b.getHeight());
        Bitmap sq = Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s);
        return Bitmap.createScaledBitmap(sq, size, size, true);
    }

    static Bitmap rounded(Bitmap b, float r) {
        Bitmap out = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        cv.drawRoundRect(new RectF(0, 0, b.getWidth(), b.getHeight()), r, r, p);
        return out;
    }

    /** Soft blur by shrinking and growing in steps (no RenderScript needed). */
    static Bitmap blur(Bitmap b) {
        Bitmap s = square(b, 64);
        Bitmap t = Bitmap.createScaledBitmap(s, 12, 12, true);
        t = Bitmap.createScaledBitmap(t, 48, 48, true);
        t = Bitmap.createScaledBitmap(t, 160, 160, true);
        return Bitmap.createScaledBitmap(t, 150, 150, true).copy(Bitmap.Config.RGB_565, false);
    }
}
