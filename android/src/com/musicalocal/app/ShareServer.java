package com.musicalocal.app;

import android.content.ContentUris;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** "Escuchar juntos": a tiny web server on the local network. Browsers that open the link
 *  play the same song, kept in sync with the phone. Every request needs the secret key. */
class ShareServer {
    final MainActivity a;
    final String key;
    volatile String state = "{}";
    volatile boolean running;
    ServerSocket ss;
    int port;
    final ExecutorService pool = Executors.newCachedThreadPool();
    volatile int listeners;
    final java.util.Map<String, Long> seen = new java.util.concurrent.ConcurrentHashMap<>();

    final String pin = String.format(java.util.Locale.US, "%06d", new java.security.SecureRandom().nextInt(1000000));
    final java.util.Map<String, long[]> bad = new java.util.concurrent.ConcurrentHashMap<>();
    android.net.wifi.WifiManager.WifiLock wifiLock;
    android.os.PowerManager.WakeLock wake;

    ShareServer(MainActivity a, String key) { this.a = a; this.key = key; }

    /** Keep the CPU and Wi-Fi awake while sharing, so the phone keeps answering with the screen off. */
    void locks(boolean on) {
        try {
            if (on) {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) a.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
                wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "musicalocal:share");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
                wake = ((android.os.PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE)).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "musicalocal:share");
                wake.setReferenceCounted(false);
                wake.acquire(4 * 60 * 60 * 1000L);
            } else {
                if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
                if (wake != null && wake.isHeld()) wake.release();
            }
        } catch (Exception ignored) { }
    }

    String start() throws Exception {
        for (int p : new int[]{8765, 8766, 8767, 0}) {
            try { ss = new ServerSocket(p); break; } catch (Exception ignored) { }
        }
        port = ss.getLocalPort();
        running = true;
        locks(true);
        PlaybackService.sharing = true;
        PlaybackService.refresh(a);
        Thread t = new Thread(() -> {
            while (running) {
                try { final Socket s = ss.accept(); pool.execute(() -> handle(s)); } catch (Exception e) { if (!running) break; }
            }
        });
        t.setDaemon(true);
        t.start();
        return "http://" + ip() + ":" + port + "/?k=" + key;
    }

    void stop() {
        running = false;
        locks(false);
        PlaybackService.sharing = false;
        PlaybackService.refresh(a);
        try { ss.close(); } catch (Exception ignored) { }
        pool.shutdownNow();
    }

    static String ip() {
        String best = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress ad : Collections.list(ni.getInetAddresses())) {
                    if (!(ad instanceof Inet4Address) || !ad.isSiteLocalAddress()) continue;
                    String n = ni.getName();
                    if (n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("eth")) return ad.getHostAddress();
                    if (best == null) best = ad.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return best == null ? "0.0.0.0" : best;
    }

    void handle(Socket s) {
        try {
            s.setSoTimeout(15000);
            s.setTcpNoDelay(true);
            InputStream in = s.getInputStream();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.ISO_8859_1));
            String line = r.readLine();
            if (line == null) { s.close(); return; }
            String[] p = line.split(" ");
            String path = p.length > 1 ? p[1] : "/";
            long rs = -1, re = -1;
            String h;
            while ((h = r.readLine()) != null && !h.isEmpty()) {
                String hl = h.toLowerCase();
                if (hl.startsWith("range:") && hl.contains("bytes=")) {
                    String v = hl.substring(hl.indexOf("bytes=") + 6).trim();
                    String[] b = v.split("-", -1);
                    try { rs = Long.parseLong(b[0]); } catch (Exception ignored) { rs = 0; }
                    try { if (b.length > 1 && !b[1].isEmpty()) re = Long.parseLong(b[1]); } catch (Exception ignored) { }
                }
            }
            String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
            String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            String k = param(q, "k"), id = param(q, "c");
            OutputStream o = s.getOutputStream();
            String who = s.getInetAddress().getHostAddress();
            if (route.equals("/ping")) {
                send(o, 200, "application/json; charset=utf-8", ("{\"app\":\"Musica\",\"name\":" + org.json.JSONObject.quote(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL) + ",\"port\":" + port + "}").getBytes(StandardCharsets.UTF_8));
                s.close(); return;
            }
            if (route.equals("/tv")) { // only the empty page; what is playing still needs the code
                send(o, 200, "text/html; charset=utf-8", readAll(a.getAssets().open("tv.html")));
                s.close(); return;
            }
            long[] b = bad.get(who);
            if (b != null && b[0] >= 8 && System.currentTimeMillis() < b[1]) { send(o, 429, "text/plain", "Demasiados intentos".getBytes(StandardCharsets.UTF_8)); s.close(); return; }
            if (!key.equals(k) && !pin.equals(k)) {
                if (b == null) b = new long[2];
                b[0]++; b[1] = System.currentTimeMillis() + 60000; bad.put(who, b);
                send(o, 403, "text/plain", "Enlace no válido".getBytes(StandardCharsets.UTF_8)); s.close(); return;
            }
            bad.remove(who);
            if (!id.isEmpty()) { seen.put(id, System.currentTimeMillis()); }
            if (route.equals("/")) {
                InputStream as = a.getAssets().open("listen.html");
                send(o, 200, "text/html; charset=utf-8", readAll(as));
            } else if (route.equals("/time")) {
                send(o, 200, "application/json", ("{\"t\":" + System.currentTimeMillis() + "}").getBytes(StandardCharsets.UTF_8));
            } else if (route.equals("/state")) {
                long now = System.currentTimeMillis();
                int n = 0;
                for (Long v : seen.values()) if (now - v < 6000) n++;
                listeners = n;
                send(o, 200, "application/json; charset=utf-8", state.getBytes(StandardCharsets.UTF_8));
            } else if (route.startsWith("/art/")) {
                byte[] d = a.artFor(Long.parseLong(route.substring(5)));
                if (d == null) send(o, 404, "text/plain", new byte[0]); else send(o, 200, "image/jpeg", d);
            } else if (route.startsWith("/audio/")) {
                audio(o, Long.parseLong(route.substring(7)), rs, re, null);
            } else if (route.equals("/library")) {
                send(o, 200, "application/json; charset=utf-8", a.lastLibrary.getBytes(StandardCharsets.UTF_8));
            } else if (route.startsWith("/file/")) {
                audio(o, Long.parseLong(route.substring(6)), rs, re, "attachment");
            } else send(o, 404, "text/plain", new byte[0]);
            o.flush();
            s.close();
        } catch (Exception e) {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    void audio(OutputStream o, long mediaId, long rs, long re, String disp) throws Exception {
        android.net.Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId);
        String mime = a.getContentResolver().getType(u);
        try (ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(u, "r")) {
            long size = pfd.getStatSize();
            FileInputStream fi = new FileInputStream(pfd.getFileDescriptor());
            long start = rs < 0 ? 0 : Math.min(rs, Math.max(0, size - 1)), end = re < 0 || re >= size ? size - 1 : re;
            fi.getChannel().position(start);
            String hd = (rs < 0 ? "HTTP/1.1 200 OK\r\n" : "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + start + "-" + end + "/" + size + "\r\n")
                    + "Content-Type: " + (mime == null ? "audio/mpeg" : mime) + "\r\nAccept-Ranges: bytes\r\nContent-Length: " + (end - start + 1)
                    + (disp == null ? "" : "\r\nContent-Disposition: attachment")
                    + "\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
            o.write(hd.getBytes(StandardCharsets.ISO_8859_1));
            byte[] buf = new byte[65536];
            long left = end - start + 1;
            int n;
            while (left > 0 && (n = fi.read(buf, 0, (int) Math.min(buf.length, left))) > 0) { o.write(buf, 0, n); left -= n; }
        }
    }

    static String param(String q, String name) {
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(name)) return kv.substring(i + 1);
        }
        return "";
    }

    static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static void send(OutputStream o, int code, String type, byte[] body) throws Exception {
        String st = code == 200 ? "OK" : code == 403 ? "Forbidden" : code == 429 ? "Too Many Requests" : "Not Found";
        o.write(("HTTP/1.1 " + code + " " + st + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        o.write(body);
    }
}
