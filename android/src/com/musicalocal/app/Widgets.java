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
    static Bitmap disc, bg, sleeve;
    static boolean playing;
    static long dur, pos, posAt;
    static int page;
    static final Class<?>[] KINDS = {WidgetS.class, WidgetM.class, WidgetL.class, WidgetV.class};
    static final int[] LAYOUTS = {R.layout.widget_s, R.layout.widget_m, R.layout.widget_l, R.layout.widget_v};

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
        if (same) { tick(c); return; }
        boolean any = false;
        for (int i = 0; i < KINDS.length; i++) any |= ids(c, i).length > 0;
        if (!any) { disc = null; return; }
        paint(cover);
        for (int i = 0; i < KINDS.length; i++) {
            int[] w = ids(c, i);
            if (w.length > 0) try { AppWidgetManager.getInstance(c).updateAppWidget(w, views(c, i)); } catch (Exception ignored) { }
        }
    }

    static void paint(Bitmap cover) {
        int[] col = colors(cover);
        disc = record(cover, col, 300, title.hashCode());
        bg = background(cover, col);
        sleeve = sleeve(cover, col);
    }

    /** Moves the progress bar without re-sending pictures. */
    static void tick(Context c) {
        for (int i = 1; i <= 2; i++) {
            int[] w = ids(c, i);
            if (w.length == 0) continue;
            RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
            progress(v);
            try { AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(w, v); } catch (Exception ignored) { }
        }
    }

    /** A new lyric line: written on the hidden page, which then rolls in. */
    static void lines(Context c, String p, String n, String x) {
        String[] l = {p == null ? "" : p, n == null ? "" : n, x == null ? "" : x};
        if (java.util.Arrays.equals(l, ly)) return;
        ly = l;
        if (!((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isInteractive()) { stale = true; return; }
        page ^= 1;
        for (int i = 2; i < KINDS.length; i++) {
            int[] w = ids(c, i);
            if (w.length == 0) continue;
            RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
            lyrics(v);
            v.setDisplayedChild(R.id.w_ly, page);
            try { AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(w, v); } catch (Exception ignored) { }
        }
        stale = false;
    }
    static boolean stale;

    static void lyrics(RemoteViews v) {
        boolean none = ly[0].isEmpty() && ly[1].isEmpty() && ly[2].isEmpty();
        v.setTextViewText(page == 0 ? R.id.w_p0 : R.id.w_p1, ly[0]);
        v.setTextViewText(page == 0 ? R.id.w_c0 : R.id.w_c1, none ? title : ly[1].isEmpty() ? "♪" : ly[1]);
        v.setTextViewText(page == 0 ? R.id.w_n0 : R.id.w_n1, none ? artist : ly[2]);
    }

    static void progress(RemoteViews v) {
        long p = pos + (playing ? SystemClock.elapsedRealtime() - posAt : 0);
        v.setProgressBar(R.id.w_prog, 1000, dur > 0 ? (int) Math.max(0, Math.min(1000, p * 1000 / dur)) : 0, false);
    }

    static RemoteViews views(Context c, int kind) {
        if (disc == null) paint(null);
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[kind]);
        v.setImageViewBitmap(R.id.w_bg, bg);
        v.setImageViewBitmap(R.id.w_d0, disc);
        v.setImageViewBitmap(R.id.w_d1, disc);
        v.setImageViewBitmap(R.id.w_still, disc);
        v.setViewVisibility(R.id.w_spin, playing ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.w_still, playing ? View.GONE : View.VISIBLE);
        if (kind != 3) {
            v.setTextViewText(R.id.w_title, title);
            v.setTextViewText(R.id.w_artist, artist);
            v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);
            v.setInt(R.id.w_play, "setColorFilter", 0xFF111114);
            v.setOnClickPendingIntent(R.id.w_play, svc(c, "wtoggle", 2));
        } else {
            v.setImageViewBitmap(R.id.w_sleeve, sleeve);
            v.setOnClickPendingIntent(R.id.w_box, svc(c, "wtoggle", 2)); // tap the record to play or pause
        }
        if (kind == 1) v.setImageViewResource(R.id.w_arm, playing ? R.drawable.w_arm_on : R.drawable.w_arm_off);
        if (kind == 1 || kind == 2) {
            progress(v);
            v.setOnClickPendingIntent(R.id.w_prev, svc(c, "wprev", 1));
            v.setOnClickPendingIntent(R.id.w_next, svc(c, "wnext", 3));
        }
        if (kind >= 2) { lyrics(v); v.setDisplayedChild(R.id.w_ly, page); }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_IMMUTABLE));
        return v;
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

    static Bitmap record(Bitmap cover, int[] col, int size, int seed) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float r = size / 2f, R = r - 2;
        int base = mix(col[0], Color.WHITE, .38f), drop = mix(col[1], lum(base) > 120 ? Color.BLACK : Color.WHITE, .45f);
        p.setShader(new RadialGradient(r, r, R, new int[]{mix(base, Color.WHITE, .25f), base, mix(base, Color.BLACK, .22f)}, new float[]{.3f, .75f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(r, r, R, p);
        p.setShader(null);
        // splatter: thin drops thrown outwards from the centre
        cv.save();
        Path clip = new Path();
        clip.addCircle(r, r, R - 1, Path.Direction.CW);
        cv.clipPath(clip);
        java.util.Random rnd = new java.util.Random(seed);
        for (int i = 0; i < 150; i++) {
            double an = rnd.nextDouble() * Math.PI * 2;
            float d0 = R * (.36f + rnd.nextFloat() * .6f), len = R * (.02f + rnd.nextFloat() * rnd.nextFloat() * .3f), w = size * (.003f + rnd.nextFloat() * .009f);
            p.setColor(i % 5 == 0 ? Color.WHITE : drop);
            p.setAlpha(150 + rnd.nextInt(105));
            cv.save();
            cv.rotate((float) Math.toDegrees(an), r, r);
            cv.drawOval(new RectF(r + d0, r - w, r + d0 + len, r + w), p);
            cv.restore();
        }
        cv.restore();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(size * .0022f);
        for (float g = .5f; g < .98f; g += .055f) { p.setColor(Color.BLACK); p.setAlpha(26); cv.drawCircle(r, r, R * g, p); }
        p.setColor(Color.WHITE); p.setAlpha(70); p.setStrokeWidth(size * .005f);
        cv.drawCircle(r, r, R - size * .003f, p);
        p.setStyle(Paint.Style.FILL);
        // label: the cover
        float L = R * .43f;
        p.setAlpha(255);
        if (cover != null) {
            Bitmap s = square(cover, Math.round(L * 2));
            BitmapShader sh = new BitmapShader(s, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setTranslate(r - L, r - L);
            sh.setLocalMatrix(m);
            p.setShader(sh);
        } else p.setColor(mix(col[0], Color.BLACK, .35f));
        cv.drawCircle(r, r, L, p);
        p.setShader(null);
        p.setColor(0xFF0B0B0D);
        cv.drawCircle(r, r, size * .016f, p);
        return out;
    }

    static float lum(int c) { return Color.red(c) * .3f + Color.green(c) * .59f + Color.blue(c) * .11f; }

    /** Colour glow from the cover: deep, so white text always reads. */
    static Bitmap background(Bitmap cover, int[] col) {
        int W = 200;
        Bitmap out = Bitmap.createBitmap(W, W, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        cv.drawColor(mix(col[0], Color.BLACK, .74f));
        p.setShader(new RadialGradient(W * .85f, W * .15f, W * .95f, mix(col[0], Color.BLACK, .18f), 0, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, W, p);
        int second = mix(col[1], Color.BLACK, lum(col[1]) > 120 ? .55f : .3f);
        p.setShader(new RadialGradient(W * .05f, W * .95f, W * .8f, second, second & 0xFFFFFF, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, W, p);
        return out;
    }

    static Bitmap sleeve(Bitmap cover, int[] col) {
        int s = 240;
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (cover != null) p.setShader(new BitmapShader(square(cover, s), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        else p.setColor(mix(col[0], Color.BLACK, .5f));
        RectF f = new RectF(1, 1, s - 1, s - 1);
        cv.drawRoundRect(f, 26, 26, p);
        p.setShader(null);
        p.setColor(0x73000000);
        cv.drawRoundRect(f, 26, 26, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x50FFFFFF);
        cv.drawRoundRect(f, 26, 26, p);
        return out;
    }
}
