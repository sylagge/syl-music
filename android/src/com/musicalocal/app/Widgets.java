package com.musicalocal.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

/**
 * Home-screen widgets: a record in the colours of the cover that really spins (two copies of the picture swapped every
 * turn, each entering with a one-turn rotation, so the launcher animates it smoothly) and lyrics that roll line by line.
 */
final class Widgets {
    static String title = "Musyl", artist = "Toca para abrir", key = "";
    static String[] ly = {"", "", ""};
    static Bitmap disc, bg, sleeve, big;
    static boolean playing;
    static long dur, pos, posAt;
    static int page;
    static final Class<?>[] KINDS = {WidgetS.class, WidgetM.class, WidgetV.class, WidgetX.class, WidgetY.class, WidgetO.class, WidgetC.class,
        WidgetG.class, WidgetK.class, WidgetR.class, WidgetA.class, WidgetT.class, WidgetD.class};
    static final int[] LAYOUTS = {R.layout.widget_s, R.layout.widget_m, R.layout.widget_v, R.layout.widget_x, R.layout.widget_y, R.layout.widget_o, R.layout.widget_c,
        R.layout.widget_g, R.layout.widget_k, R.layout.widget_r, R.layout.widget_a, R.layout.widget_t, R.layout.widget_d};

    static int[] ids(Context c, int kind) {
        try { return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, KINDS[kind])); } catch (Exception e) { return new int[0]; }
    }

    static void push(Context c, String t, String a, Bitmap cover, boolean pl, long d, long p) {
        String k = t + "\u0001" + a + (cover != null) + pl;
        boolean same = k.equals(key);
        boolean song = !same && !(t == null ? "" : t).equals(title);
        key = k;
        title = t == null || t.isEmpty() ? "Musyl" : t;
        artist = a == null ? "" : a;
        playing = pl; dur = d; pos = p;
        posAt = SystemClock.elapsedRealtime();
        if (song) ly = new String[]{"", "", ""};
        if (same) return;
        boolean any = false;
        for (int i = 0; i < KINDS.length; i++) any |= ids(c, i).length > 0;
        if (!any) { disc = null; return; }
        paint(cover);
        for (int i = 0; i < 9; i++) { // the others don't depend on the song
            int[] w = ids(c, i);
            if (w.length > 0) try { AppWidgetManager.getInstance(c).updateAppWidget(w, views(c, i)); } catch (Exception ignored) { }
        }
    }

    static void paint(Bitmap cover) {
        int[] col = colors(cover);
        disc = record(cover, col, 220, title.hashCode());
        bg = background(cover, col);
        sleeve = sleeve(cover, col);
        big = cover == null ? sleeve : square(cover, 360);
    }

    /** A new lyric line: written on the hidden page, which then rolls in. */
    static void lines(Context c, String p, String n, String x) {
        String[] l = {p == null ? "" : p, n == null ? "" : n, x == null ? "" : x};
        if (java.util.Arrays.equals(l, ly)) return;
        ly = l;
        if (!((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isInteractive()) { stale = true; return; }
        page ^= 1;
        for (int i = 2; i < 7; i++) {
            int[] w = ids(c, i);
            if (i == 5 || w.length == 0) continue;
            RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
            lyrics(v, i);
            v.setDisplayedChild(R.id.w_ly, page);
            try { AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(w, v); } catch (Exception ignored) { }
        }
        stale = false;
    }
    static boolean stale;

    static void lyrics(RemoteViews v, int kind) {
        boolean none = ly[0].isEmpty() && ly[1].isEmpty() && ly[2].isEmpty();
        v.setTextViewText(page == 0 ? R.id.w_c0 : R.id.w_c1, none ? title : ly[1].isEmpty() ? "♪" : ly[1]);
        if (kind >= 3) v.setTextViewText(page == 0 ? R.id.w_n0 : R.id.w_n1, none ? artist : ly[2].isEmpty() ? title : ly[2]);
    }

    static RemoteViews views(Context c, int kind) {
        if (kind > 6) return more(c, kind);
        if (disc == null) paint(null);
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[kind]);
        if (kind < 5) v.setImageViewBitmap(R.id.w_bg, bg);
        if (kind == 6) v.setImageViewBitmap(R.id.w_sleeve, big);
        else if (kind == 3 || kind == 4) {
            v.setImageViewBitmap(R.id.w_sleeve, sleeve);
            if (kind == 4) v.setOnClickPendingIntent(R.id.w_next, svc(c, "wnext", 3));
            else v.setOnClickPendingIntent(R.id.w_box, svc(c, "wtoggle", 2));
        } else if (kind == 1) {
            v.setImageViewBitmap(R.id.w_sleeve, sleeve);
            v.setOnClickPendingIntent(R.id.w_prev, svc(c, "wprev", 1));
            v.setOnClickPendingIntent(R.id.w_next, svc(c, "wnext", 3));
        } else {
            v.setImageViewBitmap(R.id.w_d0, disc);
            v.setImageViewBitmap(R.id.w_d1, disc);
            v.setImageViewBitmap(R.id.w_still, disc);
            v.setViewVisibility(R.id.w_spin, playing ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.w_still, playing ? View.GONE : View.VISIBLE);
            v.setOnClickPendingIntent(R.id.w_box, svc(c, "wtoggle", 2)); // tap the record to play or pause
        }
        if (kind == 0) {
            v.setTextViewText(R.id.w_title, title);
            v.setTextViewText(R.id.w_artist, artist);
        }
        if (kind >= 2 && kind != 5) { lyrics(v, kind); v.setDisplayedChild(R.id.w_ly, page); }
        v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        if (kind == 1 || kind == 4 || kind == 6) {
            v.setInt(R.id.w_play, "setColorFilter", 0xFF111114);
            v.setOnClickPendingIntent(R.id.w_play, svc(c, "wtoggle", 2));
        }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    // ---------- 3.1: glass bar, clock, recent songs, shortcuts, today and the DJ ----------
    static final int[] R_IDS = {R.id.w_r0, R.id.w_r1, R.id.w_r2, R.id.w_r3};

    static RemoteViews more(Context c, int kind) {
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[kind]);
        if (kind == 7 || kind == 8) {
            if (sleeve == null) paint(null);
            v.setImageViewBitmap(R.id.w_sleeve, sleeve);
            v.setTextViewText(R.id.w_title, title);
            v.setTextViewText(R.id.w_artist, artist);
            v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);
            v.setOnClickPendingIntent(R.id.w_play, svc(c, "wtoggle", 2));
            if (kind == 7) v.setOnClickPendingIntent(R.id.w_next, svc(c, "wnext", 3));
            else v.setImageViewBitmap(R.id.w_bg, bg);
            v.setOnClickPendingIntent(R.id.w_root, open(c));
            return v;
        }
        org.json.JSONObject j;
        try { j = new org.json.JSONObject(c.getSharedPreferences("wid", Context.MODE_PRIVATE).getString("d", "{}")); } catch (Exception e) { j = new org.json.JSONObject(); }
        if (kind == 9) {
            org.json.JSONArray r = j.optJSONArray("r");
            for (int i = 0; i < 4; i++) {
                long id = r == null || i >= r.length() ? 0 : r.optLong(i);
                Bitmap b = null;
                if (id > 0) try { b = NativePlayer.art(c, id); } catch (Exception ignored) { }
                v.setImageViewBitmap(R_IDS[i], tile(b, id));
                v.setOnClickPendingIntent(R_IDS[i], id > 0 ? go(c, "play", String.valueOf(id), 310 + i) : open(c));
            }
        } else if (kind == 10) {
            v.setOnClickPendingIntent(R.id.w_a0, go(c, "dj", "0", 301));
            v.setOnClickPendingIntent(R.id.w_a1, go(c, "mix", "0", 302));
            v.setOnClickPendingIntent(R.id.w_a2, go(c, "fav", "0", 303));
            v.setOnClickPendingIntent(R.id.w_a3, go(c, "find", "0", 304));
        } else if (kind == 11) {
            int m = j.optInt("min"), n = j.optInt("n");
            v.setTextViewText(R.id.w_title, m >= 60 ? m / 60 + " h " + m % 60 + " min" : m + " min");
            v.setTextViewText(R.id.w_artist, n == 0 ? "de música hoy" : "hoy · " + n + (n == 1 ? " canción" : " canciones"));
            v.setOnClickPendingIntent(R.id.w_root, go(c, "stats", "0", 305));
        } else v.setOnClickPendingIntent(R.id.w_root, go(c, "dj", "0", 301));
        return v;
    }

    /** New listening data: only the two widgets that show it are redrawn. */
    static void data(Context c) {
        for (int i : new int[]{9, 11}) {
            int[] w = ids(c, i);
            if (w.length > 0) try { AppWidgetManager.getInstance(c).updateAppWidget(w, views(c, i)); } catch (Exception ignored) { }
        }
    }

    static Bitmap tile(Bitmap b, long seed) {
        int s = 150;
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (b != null) p.setShader(new BitmapShader(square(b, s), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        else p.setColor(0x33FFFFFF);
        new Canvas(out).drawRoundRect(new RectF(0, 0, s, s), 44, 44, p);
        return out;
    }

    static PendingIntent open(Context c) {
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_IMMUTABLE);
    }

    static PendingIntent go(Context c, String what, String id, int code) {
        Intent i = new Intent("com.musicalocal.app.GO", android.net.Uri.parse("musyl://go/" + what + "/" + id), c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent svc(Context c, String action, int code) {
        Intent i = new Intent(c, PlaybackService.class).setAction(action);
        int f = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        // a widget tap may start the music service even with the app closed
        return Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(c, 200 + code, i, f) : PendingIntent.getService(c, 200 + code, i, f);
    }

    // ---------- pictures ----------
    static Bitmap square(Bitmap b, int size) {
        int s = Math.min(b.getWidth(), b.getHeight());
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s), size, size, true);
    }

    static int mix(int a, int b, float t) {
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t), (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t), (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** The liveliest colour of the cover and a second one that contrasts with it. */
    static int[] colors(Bitmap cover) {
        if (cover == null) return new int[]{0xFF7C5CFF, 0xFFFF9F0A};
        Bitmap s = square(cover, 20);
        float[] h = new float[3];
        float best = -1;
        int a = 0xFF888888, b = 0;
        for (int y = 0; y < 20; y++) for (int x = 0; x < 20; x++) {
            int p = s.getPixel(x, y);
            Color.colorToHSV(p, h);
            float k = h[1] * .8f + h[2] * .4f;
            if (h[2] > .25f && k > best) { best = k; a = p; }
        }
        best = -1;
        for (int y = 0; y < 20; y++) for (int x = 0; x < 20; x++) {
            int p = s.getPixel(x, y);
            float d = Math.abs(Color.red(p) - Color.red(a)) + Math.abs(Color.green(p) - Color.green(a)) + Math.abs(Color.blue(p) - Color.blue(a));
            if (d > best) { best = d; b = p; }
        }
        Color.colorToHSV(b, h);
        if (b == 0 || h[1] < .18f && h[2] > .35f) b = mix(a, 0xFF07070C, .8f); // greys and whites look dull: use a deep shade instead
        return new int[]{a, b};
    }

    /** A black record with fine grooves, two soft reflections and the cover as a large label. */
    static Bitmap record(Bitmap cover, int[] col, int size, int seed) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float r = size / 2f, R = r - 1;
        p.setColor(0xFF0C0C0E);
        cv.drawCircle(r, r, R, p);
        int g = 0x00FFFFFF, hi = 0x5CFFFFFF;
        p.setShader(new SweepGradient(r, r, new int[]{g, hi, g, g, hi, g, g}, new float[]{0f, .1f, .22f, .5f, .6f, .72f, 1f}));
        cv.drawCircle(r, r, R, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(size * .006f);
        for (float k = .68f; k < .97f; k += .055f) { p.setColor(0x66000000); cv.drawCircle(r, r, R * k, p); }
        p.setColor(0x59FFFFFF);
        p.setStrokeWidth(size * .008f);
        cv.drawCircle(r, r, R - size * .004f, p);
        p.setStyle(Paint.Style.FILL);
        float L = R * .62f;
        p.setColor(0xFFFFFFFF);
        if (cover != null) {
            Bitmap s = square(cover, Math.round(L * 2));
            BitmapShader sh = new BitmapShader(s, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setTranslate(r - L, r - L);
            sh.setLocalMatrix(m);
            p.setShader(sh);
        } else p.setColor(col[0]);
        cv.drawCircle(r, r, L, p);
        p.setShader(null);
        return out;
    }

    static float lum(int c) { return Color.red(c) * .3f + Color.green(c) * .59f + Color.blue(c) * .11f; }

    /** The cover's colours, deep enough for white text. */
    static Bitmap background(Bitmap cover, int[] col) {
        int W = 240, H = 100;
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int a = tone(col[0], .46f), b = tone(col[1], .26f);
        p.setShader(new LinearGradient(0, 0, W, H, a, b, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(W * .12f, H * .1f, W * .6f, tone(col[0], .62f), a & 0xFFFFFF, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, p);
        return out;
    }

    static int tone(int c, float v) {
        float[] h = new float[3];
        Color.colorToHSV(c, h);
        h[1] = Math.min(1f, h[1] * 1.05f);
        h[2] = Math.min(h[2], v);
        return Color.HSVToColor(h);
    }

    static Bitmap sleeve(Bitmap cover, int[] col) {
        int s = 200;
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (cover != null) p.setShader(new BitmapShader(square(cover, s), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        else p.setColor(mix(col[0], Color.BLACK, .5f));
        RectF f = new RectF(1, 1, s - 1, s - 1);
        cv.drawRoundRect(f, 54, 54, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x50FFFFFF);
        cv.drawRoundRect(f, 54, 54, p);
        return out;
    }
}
