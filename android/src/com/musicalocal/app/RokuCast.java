package com.musicalocal.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Roku TVs on the local network, through Roku's External Control Protocol (port 8060). */
class RokuCast {
    final MainActivity a;
    RokuCast(MainActivity a) { this.a = a; }

    static String http(String method, String url, int timeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeout); c.setReadTimeout(timeout * 3); c.setRequestMethod(method);
        if ("POST".equals(method)) { c.setDoOutput(true); c.setFixedLengthStreamingMode(0); c.getOutputStream().close(); }
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = c.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }
    static String tag(String xml, String t) { Matcher m = Pattern.compile("<" + t + "[^>]*>([^<]*)</" + t + ">").matcher(xml); return m.find() ? m.group(1).trim() : ""; }
    static String enc(String s) { try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Exception e) { return ""; } }
    void cb(String kind, String json) { a.js("window.nativeRoku&&nativeRoku(" + JSONObject.quote(kind) + "," + json + ")"); }

    void scan() {
        new Thread(() -> {
            JSONArray out = new JSONArray();
            try {
                String me = ShareServer.ip();
                if (me.startsWith("0.")) { cb("scan", "[]"); return; }
                String base = me.substring(0, me.lastIndexOf('.') + 1);
                ExecutorService ex = Executors.newFixedThreadPool(48);
                for (int i = 1; i < 255; i++) {
                    final String ip = base + i;
                    if (ip.equals(me)) continue;
                    ex.execute(() -> {
                        try {
                            String x = http("GET", "http://" + ip + ":8060/query/device-info", 700);
                            JSONObject o = new JSONObject();
                            String name = tag(x, "user-device-name");
                            if (name.isEmpty()) name = tag(x, "friendly-device-name");
                            if (name.isEmpty()) name = tag(x, "model-name");
                            o.put("ip", ip); o.put("name", name.isEmpty() ? "Roku" : name); o.put("model", tag(x, "model-name"));
                            o.put("tv", "true".equals(tag(x, "is-tv")));
                            synchronized (out) { out.put(o); }
                        } catch (Exception ignored) { }
                    });
                }
                ex.shutdown();
                ex.awaitTermination(20, TimeUnit.SECONDS);
            } catch (Exception ignored) { }
            cb("scan", out.toString());
        }).start();
    }

    /** Plays a song URL through Roku's "Play on Roku" channel (15985). */
    void play(String ip, String url, String title, String artist, String fmt, String art) {
        new Thread(() -> {
            String q = "t=a&u=" + enc(url) + "&songName=" + enc(title) + "&artistName=" + enc(artist) + "&songFormat=" + enc(fmt) + (art == null || art.isEmpty() ? "" : "&albumArtUrl=" + enc(art));
            String r = "{\"ok\":true}";
            try { http("POST", "http://" + ip + ":8060/input/15985?" + q, 4000); }
            catch (Exception e) { r = "{\"ok\":false,\"err\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}"; }
            cb("play", r);
        }).start();
    }

    void key(String ip, String k) {
        new Thread(() -> {
            String r = "{\"ok\":true}";
            try { http("POST", "http://" + ip + ":8060/keypress/" + enc(k), 3000); }
            catch (Exception e) { r = "{\"ok\":false,\"err\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}"; }
            cb("key", r);
        }).start();
    }

    void state(String ip) {
        new Thread(() -> {
            JSONObject o = new JSONObject();
            try {
                String x = http("GET", "http://" + ip + ":8060/query/media-player", 2500);
                Matcher m = Pattern.compile("<player[^>]*state=\"([^\"]*)\"").matcher(x);
                o.put("state", m.find() ? m.group(1) : "");
                o.put("error", x.contains("error=\"true\""));
                o.put("pos", parseMs(tag(x, "position")));
                o.put("dur", parseMs(tag(x, "duration")));
                Matcher pl = Pattern.compile("<plugin[^>]*id=\"(\\d+)\"").matcher(x);
                o.put("app", pl.find() ? pl.group(1) : "");
            } catch (Exception e) { try { o.put("state", "offline"); } catch (Exception ignored) { } }
            cb("state", o.toString());
        }).start();
    }
    static long parseMs(String s) { try { return Long.parseLong(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; } }
}
