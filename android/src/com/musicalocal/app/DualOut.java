package com.musicalocal.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Dual output: two AudioTracks, each one pinned to its own device, fed by {@link DualCore}. Never throws into the player. */
final class DualOut {
    private final MainActivity a;
    private final AudioManager am;
    private DualCore core;
    private Out oa, ob;
    private volatile boolean run, hold;
    private Thread brain;
    private int gen;
    private String qa = "", qb = "";

    DualOut(MainActivity a) { this.a = a; am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE); }

    /** one AudioTrack and the thread that feeds it */
    private final class Out implements DualCore.Sink, Runnable {
        final DualCore.Bus bus; final AudioDeviceInfo dev; final int min, size; AudioTrack t; Thread th; volatile boolean live = true; volatile String fail;
        long base; int last; long lastHead, movedAt = SystemClock.elapsedRealtime(), openedAt = movedAt;

        Out(DualCore.Bus bus, AudioDeviceInfo dev, int sr, int mult) throws Exception {
            this.bus = bus; this.dev = dev;
            min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new Exception("formato");
            AudioAttributes.Builder at = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC);
            // our own DSP already did the work: no system spatializer on top
            if (Build.VERSION.SDK_INT >= 32) at.setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).setIsContentSpatialized(false);
            t = new AudioTrack(at.build(), new AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                    min * mult, AudioTrack.MODE_STREAM, am.generateAudioSessionId());
            if (t.getState() != AudioTrack.STATE_INITIALIZED) { t.release(); throw new Exception("no abre"); }
            size = t.getBufferSizeInFrames();
            if (!t.setPreferredDevice(dev)) { t.release(); throw new Exception("no acepta el dispositivo"); }
            // equalizer apps that hook sessions are told that this one is closed to them
            try { a.sendBroadcast(new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, t.getAudioSessionId()).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, a.getPackageName())); } catch (Exception ignored) { }
        }
        void start() { bus.sink = this; bus.open = true; t.play(); th = new Thread(this, "dual-" + bus.name); th.start(); }

        @Override public int write(short[] pcm, int frames) {
            int off = 0, n = frames * 2;
            while (off < n && live) { int k = t.write(pcm, off, n - off, AudioTrack.WRITE_BLOCKING); if (k < 0) return k; if (k == 0) { if (hold || !live) return 0; SystemClock.sleep(4); } off += k; }
            return frames;
        }
        @Override public synchronized long head() { int h; try { h = t.getPlaybackHeadPosition(); } catch (Exception e) { return base + (last & 0xffffffffL); } base += (h - last) & 0xffffffffL; last = h; return base; }
        @Override public void rate(int hz) { try { t.setPlaybackRate(hz); } catch (Exception ignored) { } }
        @Override public void gain(float g) { }

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            try { while (live && run) { if (hold) { SystemClock.sleep(20); continue; } int n = core.step(bus); if (n < 0 && live) { fail = "la salida dejó de responder (" + n + ")"; break; } } }
            catch (Throwable e) { if (live) fail = String.valueOf(e.getMessage()); }
        }
        /** null while everything is right */
        String check(Out o) {
            if (fail != null) return fail;
            long now = SystemClock.elapsedRealtime(), h = head();
            if (h != lastHead || hold) { lastHead = h; movedAt = now; } else if (now - movedAt > 2500) return "no arranca";
            if (now - openedAt > 900 && !hold) { AudioDeviceInfo r = t.getRoutedDevice(); if (r != null && r.getId() != dev.getId() && !same(r, dev)) return "Android mandó el sonido a otro lado"; }
            return null;
        }
        void close() { live = false; bus.open = false; try { t.pause(); t.flush(); } catch (Exception ignored) { } final AudioTrack x = t; final Thread h = th;
            new Thread(() -> { try { if (h != null) h.join(500); } catch (InterruptedException ignored) { } try { x.release(); } catch (Exception ignored) { } }).start(); }
    }
    private static boolean same(AudioDeviceInfo x, AudioDeviceInfo y) { return kind(x).equals(kind(y)) && name(x).equals(name(y)); }

    // ---------- devices ----------
    static String kind(AudioDeviceInfo d) {
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case 26: case 27: case 30: case AudioDeviceInfo.TYPE_HEARING_AID: return "bt";
            case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "usb";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET: case AudioDeviceInfo.TYPE_LINE_ANALOG: case AudioDeviceInfo.TYPE_AUX_LINE: return "wired";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "speaker";
            default: return "";
        }
    }
    static String name(AudioDeviceInfo d) {
        String k = kind(d), n = d.getProductName() == null ? "" : d.getProductName().toString().trim();
        if (k.equals("speaker")) return "Bocina del teléfono";
        if (k.equals("wired")) return "Audífonos con cable";
        if (k.equals("usb")) { n = n.replaceFirst("(?i)^USB-Audio\\s*-\\s*", ""); return n.isEmpty() || n.equals(Build.MODEL) ? "USB-C" : n; }
        return n.isEmpty() ? "Bluetooth" : n;
    }
    /** the name the rest of the app knows it by: headphone corrections are stored under it */
    static String key(AudioDeviceInfo d) {
        String k = kind(d), n = k.equals("speaker") ? "" : String.valueOf(d.getProductName());
        return !n.isEmpty() && !n.equals("null") ? n : k.equals("bt") ? "Bluetooth" : k.equals("wired") ? "Audífonos con cable" : k.equals("usb") ? "Audio USB" : "Este teléfono";
    }
    String devices() {
        JSONArray r = new JSONArray(); java.util.HashSet<String> seen = new java.util.HashSet<>();
        try { for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) { String k = kind(d); if (k.isEmpty() || !seen.add(k + name(d))) continue; r.put(new JSONObject().put("id", d.getId()).put("name", name(d)).put("key", key(d)).put("type", k)); } } catch (Exception ignored) { }
        return r.toString();
    }
    private AudioDeviceInfo find(int id) { for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (d.getId() == id) return d; return null; }

    // ---------- life ----------
    synchronized void start(String json) {
        stop();
        final int g = ++gen;
        try {
            JSONObject o = new JSONObject(json); int sr = o.getInt("sr"), mult = o.optBoolean("safe") ? 3 : 2;
            AudioDeviceInfo da = find(o.getInt("a")), db = find(o.getInt("b"));
            if (da == null) { event("fail", "a", "ya no está conectado"); return; }
            core = new DualCore(sr, 380); qa = qb = ""; run = true; hold = false; set(json);
            try { oa = new Out(core.a, da, sr, mult); } catch (Exception e) { run = false; oa = null; event("fail", "a", e.getMessage()); return; }
            String why = null;
            if (db == null) why = "ya no está conectado";
            else try { ob = new Out(core.b, db, sr, mult); } catch (Exception e) { ob = null; why = e.getMessage(); }
            core.target = Math.max(sr * 380 / 1000, oa.size + sr * 220 / 1000);
            core.a.sink = oa; core.b.sink = ob; core.delayed(o.optString("wait", "b").equals("a"));
            oa.start(); if (ob != null) ob.start(); else event("fail", "b", why);
            brain = new Thread(() -> watch(g), "dual-brain"); brain.start();
        } catch (Exception e) { stop(); event("fail", "a", String.valueOf(e.getMessage())); }
    }
    /** volumes, delay and DSP can change at any time */
    void set(String json) {
        DualCore c = core; if (c == null) return;
        try { JSONObject o = new JSONObject(json); c.a.vol = (float) o.optDouble("va", 1); c.b.vol = (float) o.optDouble("vb", 1); c.a.dsp = o.optBoolean("da", true); c.b.dsp = o.optBoolean("db", true); 
            String x = o.optString("ea"), y = o.optString("eb"); if (!x.equals(qa)) { qa = x; c.a.eq = eq(x, c.sr); } if (!y.equals(qb)) { qb = y; c.b.eq = eq(y, c.sr); }
            c.delay(Math.max(0, Math.min(300, o.optInt("ms", 160)))); } catch (Exception ignored) { }
    }
    /** "pre;type,freq,gain,q;..." */
    private static DualCore.Eq eq(String s, int sr) {
        if (s.isEmpty()) return null;
        try { String[] p = s.split(";"); double[][] f = new double[p.length - 1][4]; for (int i = 1; i < p.length; i++) { String[] v = p[i].split(","); for (int j = 0; j < 4; j++) f[i - 1][j] = Double.parseDouble(v[j]); } return new DualCore.Eq(sr, Double.parseDouble(p[0]), f); } catch (Exception e) { return null; }
    }
    void push(String wet, String dry) {
        DualCore c = core; if (c == null || !run || hold) return;
        short[] w = pcm(wet), d = pcm(dry); if (w == null && d == null) return;
        int n = Math.min(w == null ? Integer.MAX_VALUE : w.length, d == null ? Integer.MAX_VALUE : d.length) / 2; c.push(w, d, n);
    }
    private static short[] pcm(String s) { if (s == null || s.isEmpty()) return null; byte[] b = Base64.decode(s, Base64.NO_WRAP); short[] r = new short[b.length / 2]; ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(r); return r; }
    void calibrate(boolean on) { DualCore c = core; if (c != null) { if (hold) hold(false); c.calibrate(on); } }
    /** long pauses: both tracks sleep, and are lined up again when the music comes back */
    synchronized void hold(boolean on) {
        if (!run || hold == on || core == null) return;
        if (on) { hold = true; for (Out o : new Out[]{oa, ob}) if (o != null) try { o.t.pause(); } catch (Exception ignored) { } }
        else { SystemClock.sleep(25); for (Out o : new Out[]{oa, ob}) if (o != null) { o.movedAt = SystemClock.elapsedRealtime(); try { o.t.flush(); synchronized (o) { o.last = o.t.getPlaybackHeadPosition(); } o.t.play(); } catch (Exception ignored) { } } core.reset(); hold = false; }
    }
    synchronized void stop() {
        gen++; run = false; if (oa != null) oa.close(); if (ob != null) ob.close(); oa = ob = null; core = null;
    }

    private void watch(int g) {
        boolean said = false; int n = 0; int ua = 0, ub = 0;
        while (run && g == gen) {
            SystemClock.sleep(25);
            DualCore c; Out x, y; synchronized (this) { if (g != gen) return; c = core; x = oa; y = ob; }
            if (c == null || x == null) return;
            if (hold) continue;
            c.tick();
            if (++n % 10 != 0) continue;
            if (y != null) { String w = y.check(x); if (w != null) { synchronized (this) { if (g != gen) return; ob = null; c.drop(c.b); y.close(); } event("fail", "b", w); y = null; } }
            String w = x.check(y); if (w != null) { synchronized (this) { if (g != gen) return; stop(); } event("fail", "a", w); return; }
            if (Build.VERSION.SDK_INT >= 24) { ua = x.t.getUnderrunCount(); if (y != null) ub = y.t.getUnderrunCount(); }
            boolean ready = x.head() > 0;
            if (ready && !said) { said = true; event("ready", "a", null); }
            try { a.js("window.nativeDual&&nativeDual(" + new JSONObject().put("ev", "st").put("ready", ready).put("lock", c.locked()).put("err", Math.round(c.errMs() * 10) / 10.0).put("lag", c.lagMs())
                    .put("pa", Math.round(c.a.peak * 100)).put("pb", Math.round(c.b.peak * 100)).put("b", y != null).put("cuts", ua + ub).put("late", c.starved) + ")"); } catch (Exception ignored) { }
        }
    }
    private void event(String ev, String bus, String why) { try { a.js("window.nativeDual&&nativeDual(" + new JSONObject().put("ev", ev).put("bus", bus).put("why", why == null ? "" : why) + ")"); } catch (Exception ignored) { } }
}
