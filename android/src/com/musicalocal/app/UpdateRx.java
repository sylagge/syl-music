package com.musicalocal.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

/** Result of installing an update, and the "ready" notice once the new version is in place. */
public class UpdateRx extends BroadcastReceiver {
    static final String STATUS = "com.musicalocal.app.UPDATE_STATUS";

    @Override public void onReceive(Context c, Intent in) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(in.getAction())) { ready(c); return; }
        if (!STATUS.equals(in.getAction())) return;
        int st = in.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Updater u = Updater.self;
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent ask = in.getParcelableExtra(Intent.EXTRA_INTENT);
            if (ask != null) try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (Exception ignored) { }
        } else if (st == PackageInstaller.STATUS_SUCCESS) return;
        if (u == null) return;
        if (st == PackageInstaller.STATUS_FAILURE_ABORTED) u.a.js("window.nativeUpdateError&&nativeUpdateError('Cancelaste la instalación. Puedes intentarlo cuando quieras.')");
        else if (st == PackageInstaller.STATUS_FAILURE_STORAGE) u.a.js("window.nativeUpdateError&&nativeUpdateError('No hay espacio para instalar la actualización.')");
        else if (u.lastApk != null) u.openInstaller(u.lastApk);
    }

    static void ready(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("update", "Actualizaciones", NotificationManager.IMPORTANCE_DEFAULT));
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "update") : new Notification.Builder(c);
            Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            nm.notify(77, b.setSmallIcon(R.drawable.ic_stat).setContentTitle("Musyl se actualizó").setContentText("Toca para abrir la nueva versión")
                    .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, 98, open, PendingIntent.FLAG_IMMUTABLE)).build());
        } catch (Exception ignored) { }
    }
}
