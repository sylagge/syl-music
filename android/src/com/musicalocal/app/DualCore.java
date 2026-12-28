package com.musicalocal.app;

/**
 * Dual output, the part that knows nothing about Android so it can be simulated.
 * One PCM stream (decoded once by the player) goes into a ring; two buses read it. Each output has its own clock and wakes up at its
 * own pace, so opening two tracks is not enough: this measures which sample each one is really playing and
 *  - keeps the leading bus fed from the ring at a constant distance (the producer's clock is a third one), and
 *  - keeps the delayed bus exactly "delay" behind it, by moving its read point at the start and later by tiny changes of speed (max 0.4 %).
 */
final class DualCore {
    interface Sink {
        /** frames accepted, or negative on error; may block */
        int write(short[] pcm, int frames);
        /** frames that already left the track */
        long head();
        void rate(int hz);
        void gain(float g);
    }

    static final class Bus {
        final String name;
        Sink sink;
        volatile boolean dsp = true, open;
        volatile float vol = 1f;
        long cur, written;
        int jump;            // pending move of the read point, cross-faded
        float g, peak;       // current gain (ramped) and level for the meter
        volatile float gate; // 0 while it is being aligned
        final short[] out;
        volatile Eq eq;      // correction of these headphones only
        Bus(String n, int chunk) { name = n; out = new short[chunk * 2]; }
        long pos() { return cur - (written - sink.head()); }
    }

    /** parametric correction (AutoEq profiles): peaks and shelves, one set per output */
    static final class Eq {
        final double pre; final double[][] c; final double[][] z;
        /** each row: type (0 peak, 1 low shelf, 2 high shelf), frequency, gain dB, Q */
        Eq(int sr, double preDb, double[][] f) {
            pre = Math.pow(10, Math.min(0, preDb) / 20); c = new double[f.length][]; z = new double[f.length][4];
            for (int i = 0; i < f.length; i++) {
                double A = Math.pow(10, f[i][2] / 40), w = 2 * Math.PI * Math.max(20, Math.min(sr * .45, f[i][1])) / sr, cs = Math.cos(w), al = Math.sin(w) / (2 * Math.max(.1, f[i][3])), b0, b1, b2, a0, a1, a2;
                if (f[i][0] == 0) { b0 = 1 + al * A; b1 = -2 * cs; b2 = 1 - al * A; a0 = 1 + al / A; a1 = -2 * cs; a2 = 1 - al / A; }
                else { double s = 2 * Math.sqrt(A) * al, k = f[i][0] == 1 ? 1 : -1; b0 = A * ((A + 1) - k * (A - 1) * cs + s); b1 = k * 2 * A * ((A - 1) - k * (A + 1) * cs); b2 = A * ((A + 1) - k * (A - 1) * cs - s); a0 = (A + 1) + k * (A - 1) * cs + s; a1 = -k * 2 * ((A - 1) + k * (A + 1) * cs); a2 = (A + 1) + k * (A - 1) * cs - s; }
                c[i] = new double[]{b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
            }
        }
        void run(short[] p, int n) {
            for (int i = 0; i < n * 2; i++) { int ch = (i & 1) * 2; double x = p[i] * pre; for (int j = 0; j < c.length; j++) { double[] k = c[j], s = z[j]; double y = k[0] * x + s[ch]; s[ch] = k[1] * x - k[3] * y + s[ch + 1]; s[ch + 1] = k[2] * x - k[4] * y; x = y; }
                p[i] = x > 32767 ? 32767 : x < -32768 ? -32768 : (short) Math.round(x); }
        }
    }

    final int sr, chunk, cap, mask;
    final short[] wet, dry;
    final Bus a, b;
    private Bus lead, lag;
    long w;                 // next frame to be written in the ring
    int target;             // distance kept between the producer and what the leading bus is playing
    private int delay;      // frames
    private double fill = -1, err;
    private int seen, calm, leadHz;
    private boolean locked, calib;
    private long clickAt;
    int starved;            // times the phone did not deliver on time

    DualCore(int sr, int targetMs) {
        this.sr = sr; chunk = sr / 100; cap = 1 << 17; mask = cap - 1;
        wet = new short[cap * 2]; dry = new short[cap * 2];
        a = new Bus("a", chunk); b = new Bus("b", chunk); lead = a; lag = b;
        target = sr * targetMs / 1000; leadHz = sr;
    }

    /** the bus that has to wait: the one that is not Bluetooth */
    synchronized void delayed(boolean busA) { lead = busA ? b : a; lag = busA ? a : b; reset(); }

    synchronized void reset() {
        long from = w; silence(target); // what was in the ring is old news
        lead.cur = from; lag.cur = from - delay; a.jump = b.jump = 0;
        a.written = a.sink == null ? 0 : a.sink.head(); b.written = b.sink == null ? 0 : b.sink.head();
        fill = -1; err = 0; seen = 0; calm = 0; locked = false; leadHz = sr; lag.gate = 0; lead.gate = 1;
        if (a.sink != null) a.sink.rate(sr); if (b.sink != null) b.sink.rate(sr);
    }

    /** the bus "x" is gone: the other keeps going without a gap */
    synchronized void drop(Bus x) { x.open = false; if (x == lead && other(x).open) { Bus o = other(x); lead = o; lag = x; o.gate = 1; fill = -1; } locked = false; }
    Bus other(Bus x) { return x == a ? b : a; }

    synchronized void push(short[] wt, short[] dr, int frames) {
        if (calib) return;
        for (int i = 0; i < frames; i++) { int k = (int) ((w + i) & mask) * 2;
            short[] p = wt != null ? wt : dr, q = dr != null ? dr : wt;
            wet[k] = p[i * 2]; wet[k + 1] = p[i * 2 + 1]; dry[k] = q[i * 2]; dry[k + 1] = q[i * 2 + 1]; }
        w += frames;
    }

    private void silence(int n) { for (int i = 0; i < n; i++) { int k = (int) ((w + i) & mask) * 2; short v = 0;
            if (calib) { long c = w + i - clickAt; if (c >= sr * 9L / 10) { clickAt += sr * 9L / 10; c = 0; }
                if (c >= 0 && c < sr / 60) v = (short) (24000 * Math.exp(-c * 260.0 / sr) * Math.sin(2 * Math.PI * 1700 * c / sr)); }
            wet[k] = wet[k + 1] = dry[k] = dry[k + 1] = v; }
        w += n; }

    synchronized void calibrate(boolean on) { if (calib == on) return; calib = on; if (on) clickAt = w + sr / 4; else { long f = w - lead.cur; if (f < target) silence((int) (target - f)); } fill = -1; }

    /** live change: the read point moves and the seam is cross-faded */
    synchronized void delay(int ms) { int d = sr * ms / 1000; if (lag.open) lag.jump -= d - delay; else lag.cur -= d - delay; delay = d; }

    /** writes 10 ms to one bus. Returns frames written or a negative error */
    int step(Bus x) {
        synchronized (this) {
            if (x == lead) {
                long f = w - x.cur + x.written - x.sink.head();
                if (w - x.cur < chunk) { silence(chunk); if (!calib) starved++; }
                else if (!calib && f > target + sr / 4) { int over = (int) (f - target); x.jump += over; if (lag.open) lag.jump += over; fill = -1; }
            }
            if (w - x.cur - x.jump < chunk) { if (x == lead) silence(chunk); else x.jump = (int) Math.min(x.jump, w - x.cur - chunk); }
            if (w - x.cur > cap - chunk * 2L) x.cur = w - target;
            read(x, x.cur, 0);
            if (x.jump != 0) { x.cur += x.jump; x.jump = 0; read(x, x.cur, 1); }
            x.cur += chunk;
        }
        Eq q = x.eq; if (q != null && x.dsp) q.run(x.out, chunk);
        int n = x.sink.write(x.out, chunk);
        if (n >= 0) synchronized (this) { x.written += chunk; }
        return n;
    }

    private void read(Bus x, long at, int fade) {
        short[] src = x.dsp ? wet : dry; float to = x.vol * x.gate, g = x.g, dg = (to - g) / chunk; float pk = 0;
        if (fade == 1) g = to;
        for (int i = 0; i < chunk; i++) {
            long p = at + i; float l = 0, r = 0; if (p >= 0 && p > w - cap) { int k = (int) (p & mask) * 2; l = src[k]; r = src[k + 1]; }
            if (fade == 0) { g += dg; l *= g; r *= g; } else { float m = (float) (i + 1) / chunk; l = x.out[i * 2] * (1 - m) + l * g * m; r = x.out[i * 2 + 1] * (1 - m) + r * g * m; }
            x.out[i * 2] = (short) l; x.out[i * 2 + 1] = (short) r; float q = Math.abs(l); if (q > pk) pk = q;
        }
        x.g = to; x.peak = Math.max(x.peak * .8f, pk / 32768f);
    }

    /** every 25 ms */
    synchronized void tick() {
        if (lead.sink == null || !lead.open) return;
        double f = w - lead.pos(); fill = fill < 0 ? f : fill + .012 * (f - fill);
        if (!calib) { double c = clamp((fill - target) / sr * .06, .003); int hz = (int) Math.round(sr * (1 + c)); if (hz != leadHz) { leadHz = hz; lead.sink.rate(hz); } }
        else if (leadHz != sr) { leadHz = sr; lead.sink.rate(sr); }
        if (!lag.open || lag.sink == null) return;
        if (lead.sink.head() == 0 || lag.sink.head() == 0) return; // still waking up
        double e = (lead.pos() + lead.jump) - (lag.pos() + lag.jump) - delay;
        seen++; err = seen == 1 ? e : err + (seen < 24 ? 1.0 / seen : .035) * (e - err);
        if (!locked) {
            if (seen >= 16) { if (Math.abs(err) > sr * .003) { move((int) Math.round(err)); calm = 0; } else if (++calm > 6) { locked = true; lag.gate = 1; } else return; if (!locked) { seen = 0; err = 0; } }
            return;
        }
        if (seen > 24 && Math.abs(err) > sr * .03) { move((int) Math.round(err)); seen = 0; err = 0; return; }
        lag.sink.rate((int) Math.round(leadHz * (1 + clamp(err / sr * .35, .004))));
    }
    private void move(int n) { lag.jump += n; }
    private static double clamp(double v, double m) { return v < -m ? -m : v > m ? m : v; }

    synchronized boolean locked() { return locked; }
    synchronized double errMs() { return err * 1000 / sr; }
    /** how far behind the player the sound is */
    synchronized int lagMs() { return lead.sink == null ? 0 : (int) ((w - lead.pos()) * 1000 / sr); }
}
