package com.musicalocal.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Decodes a stretch of a song to mono 16-bit PCM with Android's own codecs (FLAC, MP3, AAC…) for tempo/key analysis. */
class Decoder {
    /** Set when music starts: any running analysis stops at once so it never competes with playback. */
    static volatile boolean stop = false;

    static String decode(Context c, Uri uri, double startSec, double durSec, int outRate) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        JSONObject o = new JSONObject();
        try {
            ex.setDataSource(c, uri, null);
            int tr = -1;
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat fi = ex.getTrackFormat(i);
                String m = fi.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { tr = i; f = fi; break; }
            }
            if (tr < 0) throw new Exception("sin pista de audio");
            ex.selectTrack(tr);
            double total = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) / 1e6 : 0;
            double start = Math.max(0, Math.min(startSec, total > 0 ? total - durSec - 1 : startSec));
            if (start > 0) ex.seekTo((long) (start * 1e6), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            int inRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), enc = AudioFormat.ENCODING_PCM_16BIT;
            short[] out = new short[(int) (durSec * outRate)];
            int n = 0;
            double acc = 0, phase = 0;
            int cnt = 0;
            long firstPts = -1;
            boolean inEos = false, outEos = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long t0 = System.currentTimeMillis();
            while (!outEos && !stop && n < out.length && System.currentTimeMillis() - t0 < 20000) {
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int sz = ex.readSampleData(ib, 0);
                        if (sz < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true; }
                        else { dec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                } else if (oi >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        if (firstPts < 0) firstPts = info.presentationTimeUs;
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer bb = ob.slice().order(ByteOrder.nativeOrder());
                        boolean flt = enc == AudioFormat.ENCODING_PCM_FLOAT;
                        int frames = info.size / ((flt ? 4 : 2) * ch);
                        for (int fr = 0; fr < frames && n < out.length; fr++) {
                            double s = 0;
                            for (int k = 0; k < ch; k++) s += flt ? bb.getFloat() : bb.getShort() / 32768.0;
                            acc += s / ch;
                            cnt++;
                            phase += outRate;
                            if (phase >= inRate) { phase -= inRate; out[n++] = (short) Math.max(-32768, Math.min(32767, acc / cnt * 32767)); acc = 0; cnt = 0; }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                }
            }
            if (stop) throw new Exception("stop");
            byte[] b = new byte[n * 2];
            for (int i = 0; i < n; i++) { b[2 * i] = (byte) out[i]; b[2 * i + 1] = (byte) (out[i] >> 8); }
            o.put("start", firstPts < 0 ? start : firstPts / 1e6);
            o.put("rate", outRate);
            o.put("total", total);
            o.put("pcm", Base64.encodeToString(b, Base64.NO_WRAP));
        } catch (Exception e) {
            try { o.put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) { }
            ex.release();
        }
        return o.toString();
    }

    /** Energy profile of the whole song: full-band and bass (<150 Hz) level every ~46 ms, 0-255 (-60..0 dB). Used by the Auto-DJ to find intro, drops and outro. */
    static String profile(Context c, Uri uri) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        JSONObject o = new JSONObject();
        try {
            ex.setDataSource(c, uri, null);
            int tr = -1; MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat fi = ex.getTrackFormat(i);
                String m = fi.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { tr = i; f = fi; break; }
            }
            if (tr < 0) throw new Exception("sin pista de audio");
            ex.selectTrack(tr);
            double total = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) / 1e6 : 0;
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            int inRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), enc = AudioFormat.ENCODING_PCM_16BIT;
            final double HOP = 0.0116;
            int cap = (int) Math.max(600, (total > 0 ? total : 900) / HOP + 50);
            byte[] e = new byte[cap], lo = new byte[cap];
            int n = 0, cnt = 0, hopN = (int) Math.round(HOP * inRate);
            double se = 0, sl = 0, lp = 0, lp2 = 0, al = 1 - Math.exp(-2 * Math.PI * 150.0 / inRate);
            boolean inEos = false, outEos = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long t0 = System.currentTimeMillis();
            while (!outEos && !stop && n < cap && System.currentTimeMillis() - t0 < 25000) {
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int sz = ex.readSampleData(ib, 0);
                        if (sz < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true; }
                        else { dec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    hopN = (int) Math.round(HOP * inRate);
                    al = 1 - Math.exp(-2 * Math.PI * 150.0 / inRate);
                } else if (oi >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer bb = ob.slice().order(ByteOrder.nativeOrder());
                        boolean flt = enc == AudioFormat.ENCODING_PCM_FLOAT;
                        int frames = info.size / ((flt ? 4 : 2) * ch);
                        for (int fr = 0; fr < frames && n < cap; fr++) {
                            double s = 0;
                            for (int k = 0; k < ch; k++) s += flt ? bb.getFloat() : bb.getShort() / 32768.0;
                            s /= ch;
                            lp += al * (s - lp); lp2 += al * (lp - lp2);
                            se += s * s; sl += lp2 * lp2;
                            if (++cnt >= hopN) {
                                e[n] = db(se / cnt); lo[n] = db(sl / cnt * 4);
                                n++; cnt = 0; se = 0; sl = 0;
                            }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                }
            }
            if (stop) throw new Exception("stop");
            o.put("total", total);
            o.put("hop", hopN / (double) inRate);
            o.put("e", Base64.encodeToString(java.util.Arrays.copyOf(e, n), Base64.NO_WRAP));
            o.put("lo", Base64.encodeToString(java.util.Arrays.copyOf(lo, n), Base64.NO_WRAP));
        } catch (Exception x) {
            try { o.put("error", String.valueOf(x.getMessage())); } catch (Exception ignored) { }
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
        }
        return o.toString();
    }
    static byte db(double ms) {
        double d = 10 * Math.log10(ms + 1e-10);
        return (byte) (int) Math.max(0, Math.min(255, (d + 60) / 60 * 255));
    }
}
