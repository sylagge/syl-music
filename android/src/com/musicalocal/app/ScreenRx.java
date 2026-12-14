package com.musicalocal.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Remembers when the screen went off (for the sleep detector). */
class ScreenRx extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        MainActivity.screenOffAt = Intent.ACTION_SCREEN_OFF.equals(i.getAction()) ? System.currentTimeMillis() : 0;
        if (!Intent.ACTION_SCREEN_OFF.equals(i.getAction())) MainActivity.command("awake");
    }
}
