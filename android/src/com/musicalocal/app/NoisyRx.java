package com.musicalocal.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Headphones unplugged / Bluetooth disconnected: tell the page before audio moves to the speaker. */
class NoisyRx extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) MainActivity.command("noisy");
    }
}
