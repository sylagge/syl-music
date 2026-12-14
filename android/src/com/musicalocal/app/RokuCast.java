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

    static class HttpErr extends Exception { final int code; HttpErr(int c) { super("HTTP " + c); code = c; } }

    static String http(String method, String url, int timeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeout); c.setReadTimeout(timeout * 3); c.setRequestMethod(method);
        if ("POST".equals(method)) { c.setDoOutput(true); c.setFixedLengthStreamingMode(0); c.getOutputStream().close(); }
        int code = c.getResponseCode();
        if (code >= 400) throw new HttpErr(code);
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

    static JSONObject probe(String ip, int timeout) {
        try {
            String x = http("GET", "http://" + ip + ":8060/query/device-info", timeout);
            JSONObject o = new JSONObject();
            String name = tag(x, "user-device-name");
            if (name.isEmpty()) name = tag(x, "friendly-device-name");
            if (name.isEmpty()) name = tag(x, "model-name");
            o.put("ip", ip); o.put("name", name.isEmpty() ? "Roku" : name); o.put("model", tag(x, "model-name"));
            return o;
        } catch (HttpErr e) {
            // the Roku is there but refuses commands: "Control by mobile apps" is off
            try { JSONObject o = new JSONObject(); o.put("ip", ip); o.put("name", "Roku"); o.put("model", ""); o.put("blocked", true); return o; } catch (Exception ignored) { return null; }
        } catch (Exception e) { return null; }
    }

    /** SSDP: Rokus answer "roku:ecp" searches with their address. */
    static java.util.Set<String> ssdp() {
        java.util.Set<String> ips = new java.util.HashSet<>();
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) {
            s.setSoTimeout(400);
            byte[] q = ("M-SEARCH * HTTP/1.1\r\nHost: 239.255.255.250:1900\r\nMan: \"ssdp:discover\"\r\nMX: 2\r\nST: roku:ecp\r\n\r\n").getBytes("US-ASCII");
            java.net.InetAddress g = java.net.InetAddress.getByName("239.255.255.250");
            for (int i = 0; i < 3; i++) s.send(new java.net.DatagramPacket(q, q.length, g, 1900));
            long end = System.currentTimeMillis() + 2500;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                try {
                    java.net.DatagramPacket p = new java.net.DatagramPacket(buf, buf.length);
                    s.receive(p);
                    Matcher m = Pattern.compile("(?i)location:\\s*http://([0-9.]+):8060").matcher(new String(p.getData(), 0, p.getLength(), "US-ASCII"));
                    if (m.find()) ips.add(m.group(1));
                } catch (java.net.SocketTimeoutException ignored) { }
            }
        } catch (Exception ignored) { }
        return ips;
    }

    void probeOne(String ip) {
        new Thread(() -> { JSONObject o = probe(ip, 2500); cb("probe", o == null ? "{\"ip\":" + JSONObject.quote(ip) + ",\"none\":true}" : o.toString()); }).start();
    }

    void scan() {
        new Thread(() -> {
            JSONArray out = new JSONArray();
            java.util.Set<String> done = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
            try {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) a.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
                android.net.wifi.WifiManager.MulticastLock ml = wm.createMulticastLock("musicalocal:roku");
                ml.acquire();
                java.util.Set<String> found;
                try { found = ssdp(); } finally { ml.release(); }
                for (String ip : found) { JSONObject o = probe(ip, 2500); if (o != null) { out.put(o); done.add(ip); } }
            } catch (Exception ignored) { }
            try {
                String me = ShareServer.ip();
                if (me.startsWith("0.")) { cb("scan", "[]"); return; }
                String base = me.substring(0, me.lastIndexOf('.') + 1);
                ExecutorService ex = Executors.newFixedThreadPool(48);
                for (int i = 1; i < 255; i++) {
                    final String ip = base + i;
                    if (ip.equals(me) || done.contains(ip)) continue;
                    ex.execute(() -> { JSONObject o = probe(ip, 1200); if (o != null && done.add(ip)) synchronized (out) { out.put(o); } });
                }
                ex.shutdown();
                ex.awaitTermination(20, TimeUnit.SECONDS);
            } catch (Exception ignored) { }
            cb("scan", out.toString());
        }).start();
    }

    /** Plays a song through Roku's "Play on Roku" app (15985): launch it with the song, and if it isn't up, send it again. */
    void play(String ip, String url, String title, String artist, String fmt, String art) {
        new Thread(() -> {
            String q = "t=a&u=" + enc(url) + "&songName=" + enc(title) + "&artistName=" + enc(artist) + "&songFormat=" + enc(fmt) + (art == null || art.isEmpty() ? "" : "&albumArtUrl=" + enc(art));
            JSONObject o = new JSONObject();
            try {
                o.put("launch", code("POST", "http://" + ip + ":8060/launch/15985?" + q));
                Thread.sleep(2500);
                String app = activeApp(ip);
                o.put("app", app);
                if (!"15985".equals(app)) { o.put("input", code("POST", "http://" + ip + ":8060/input/15985?" + q)); Thread.sleep(1500); o.put("app2", activeApp(ip)); }
                try {
                    String x = http("GET", "http://" + ip + ":8060/query/media-player", 2500);
                    Matcher m = Pattern.compile("<player[^>]*state=\"([^\"]*)\"").matcher(x);
                    o.put("state", m.find() ? m.group(1) : "");
                    o.put("error", x.contains("error=\"true\""));
                } catch (Exception e) { o.put("state", "?"); }
                int lc = o.optInt("launch"), ic = o.optInt("input", 200);
                o.put("ok", lc < 400 || ic < 400);
            } catch (Exception e) { try { o.put("ok", false); o.put("err", String.valueOf(e.getMessage())); } catch (Exception ignored) { } }
            cb("play", o.toString());
        }).start();
    }
    static int code(String method, String url) {
        try { http(method, url, 4000); return 200; } catch (HttpErr e) { return e.code; } catch (Exception e) { return 0; }
    }
    static String activeApp(String ip) {
        try { Matcher m = Pattern.compile("<app[^>]*id=\"([^\"]*)\"").matcher(http("GET", "http://" + ip + ":8060/query/active-app", 2500)); return m.find() ? m.group(1) : "home"; }
        catch (Exception e) { return "?"; }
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
