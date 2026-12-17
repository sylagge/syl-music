package com.musicalocal.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/** Car or headphones connected over Bluetooth while the app is closed: offer to continue the music with one tap. */
public class BtRx extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction())) return;
        if (MainActivity.instance != null) return; // the open app resumes by itself
        SharedPreferences p = c.getSharedPreferences("bt", Context.MODE_PRIVATE);
        boolean auto = p.getBoolean("auto", false);
        if (!p.getBoolean("closed", false) && !auto) return;
        String song = p.getString("song", "");
        if (song.isEmpty()) return;
        String name = "";
        try {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d != null) {
                BluetoothClass bc = d.getBluetoothClass();
                if (bc != null && bc.getMajorDeviceClass() != BluetoothClass.Device.Major.AUDIO_VIDEO) return; // watches, phones, keyboards…
                name = String.valueOf(d.getName());
            }
        } catch (SecurityException ignored) { }
        if (name.equals("null")) name = "";
        if (!name.isEmpty() && p.getStringSet("off", new java.util.HashSet<>()).contains(name)) return;
        if (auto) {
            // play right away: Android allows a music service to start from a Bluetooth connection
            try {
                Intent sv = new Intent(c, PlaybackService.class).setAction("native");
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(sv); else c.startService(sv);
                return;
            } catch (Exception ignored) { } // not allowed on this phone: fall back to the tap-to-play notice
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("bt", "Seguir al conectar", NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(c, MainActivity.class).setAction("com.musicalocal.app.RESUME").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 77, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "bt") : new Notification.Builder(c);
        nb.setSmallIcon(R.drawable.ic_play)
          .setContentTitle(name.isEmpty() ? "Conectado" : "Conectado a " + name)
          .setContentText("Toca para seguir con " + song)
          .setContentIntent(pi).setAutoCancel(true).setTimeoutAfter(10 * 60 * 1000L)
          .setCategory(Notification.CATEGORY_RECOMMENDATION);
        try { nm.notify(77, nb.build()); } catch (Exception ignored) { }
    }
}
