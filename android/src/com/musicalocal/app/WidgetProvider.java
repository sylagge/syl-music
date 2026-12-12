package com.musicalocal.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.widget.RemoteViews;

/** Home-screen widget: cover, title, artist and previous / play-pause / next. */
public class WidgetProvider extends AppWidgetProvider {
    static String lastTitle = "Música", lastArtist = "Toca para abrir";
    static Bitmap lastArt;
    static boolean lastPlaying;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        m.updateAppWidget(ids, views(c));
    }

    static PendingIntent svc(Context c, String action, int code) {
        Intent i = new Intent(c, PlaybackService.class).setAction(action);
        return PendingIntent.getService(c, 100 + code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static RemoteViews views(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setTextViewText(R.id.w_title, lastTitle);
        v.setTextViewText(R.id.w_artist, lastArtist);
        if (lastArt != null) v.setImageViewBitmap(R.id.w_art, lastArt);
        else v.setImageViewResource(R.id.w_art, R.mipmap.ic_launcher);
        v.setImageViewResource(R.id.w_play, lastPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent po = PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_root, po);
        boolean alive = MainActivity.instance != null;
        v.setOnClickPendingIntent(R.id.w_prev, alive ? svc(c, "prev", 1) : po);
        v.setOnClickPendingIntent(R.id.w_play, alive ? svc(c, "toggle", 2) : po);
        v.setOnClickPendingIntent(R.id.w_next, alive ? svc(c, "next", 3) : po);
        return v;
    }

    static void push(Context c, String title, String artist, Bitmap art, boolean playing) {
        lastTitle = title == null || title.isEmpty() ? "Música" : title;
        lastArtist = artist == null ? "" : artist;
        lastArt = art == null ? null : Bitmap.createScaledBitmap(art, 200, 200, true);
        lastPlaying = playing;
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
            if (ids.length > 0) m.updateAppWidget(ids, views(c));
        } catch (Exception ignored) { }
    }
}
