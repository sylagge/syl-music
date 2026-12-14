package com.musicalocal.app;

import android.media.session.MediaSession;

class SessionCb extends MediaSession.Callback {
    @Override public void onPlay() { MainActivity.command("play"); }
    @Override public void onPause() { MainActivity.command("pause"); }
    @Override public void onSkipToNext() { MainActivity.command("next"); }
    @Override public void onSkipToPrevious() { MainActivity.command("prev"); }
    @Override public void onSeekTo(long pos) { MainActivity.command("seek:" + pos); }
    @Override public void onPlayFromSearch(String q, android.os.Bundle b) { MainActivity a = MainActivity.instance; if (a != null && a.extras != null) a.extras.run("window.nativeAssistant&&nativeAssistant(" + org.json.JSONObject.quote(q == null ? "" : q) + ")"); }
    @Override public void onStop() { MainActivity.command("pause"); }
}
