package com.musicalocal.app;

import android.media.session.MediaSession;

class SessionCb extends MediaSession.Callback {
    @Override public void onPlay() { MainActivity.command("play"); }
    @Override public void onPause() { MainActivity.command("pause"); }
    @Override public void onSkipToNext() { MainActivity.command("next"); }
    @Override public void onSkipToPrevious() { MainActivity.command("prev"); }
    @Override public void onSeekTo(long pos) { MainActivity.command("seek:" + pos); }
    @Override public void onStop() { MainActivity.command("pause"); }
}
