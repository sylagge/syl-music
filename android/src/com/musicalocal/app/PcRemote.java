package com.musicalocal.app;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** The remote control of Musyl for the computer, inside the app: finds the computer on the Wi-Fi and shows its page
 *  on top. That page comes from the network, so its WebView has no access to the app (no AndroidBridge). */
class PcRemote {
    static final int[] PORTS = {47400, 47401, 47402, 47403};
    final MainActivity a;
    FrameLayout box;
    WebView w;
    String host = "";
    volatile boolean finding;

    PcRemote(MainActivity a) { this.a = a; }

    static boolean home(String ip) { return ip != null && ip.matches("(192\\.168|10\\.\\d{1,3}|172\\.(1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}"); }

    static boolean is(String ip, int port, int ms) {
        try (Socket s = new Socket()) { s.connect(new InetSocketAddress(ip, port), ms); } catch (Exception e) { return false; }
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + ip + ":" + port + "/").openConnection();
            c.setConnectTimeout(1500); c.setReadTimeout(2500); c.setInstanceFollowRedirects(false);
            if (c.getResponseCode() != 200) return false;
            byte[] b = new byte[400]; int n = 0, r;
            InputStream in = c.getInputStream();
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            return new String(b, 0, n, "UTF-8").contains("<title>Musyl");
        } catch (Exception e) { return false; } finally { if (c != null) c.disconnect(); }
    }

    /** The last computer first (instant); if it is not there, everyone on the same Wi-Fi. */
    void find(final String last) {
        if (finding) return;
        finding = true;
        new Thread(() -> {
            final Set<String> found = Collections.synchronizedSet(new LinkedHashSet<String>());
            boolean net = false;
            try {
                if (last != null && last.matches("[0-9.]+:\\d+")) {
                    String[] p = last.split(":");
                    if (home(p[0]) && is(p[0], Integer.parseInt(p[1]), 900)) found.add(last);
                }
                if (found.isEmpty()) {
                    Set<String> base = new LinkedHashSet<>(), mine = new LinkedHashSet<>();
                    for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                        if (!ni.isUp() || ni.isLoopback() || ni.getName().matches("(rmnet|ccmni|pdp|tun|ppp|dummy).*")) continue;
                        for (InetAddress ad : Collections.list(ni.getInetAddresses())) {
                            String ip = ad.getHostAddress();
                            if (ad instanceof Inet4Address && home(ip)) { mine.add(ip); base.add(ip.substring(0, ip.lastIndexOf('.') + 1)); }
                        }
                    }
                    net = !base.isEmpty();
                    for (int round = 0; round < 2 && found.isEmpty() && net; round++) {
                        ExecutorService ex = Executors.newFixedThreadPool(64);
                        for (String b : base) for (int i = 1; i < 255; i++) {
                            final String ip = b + i;
                            if (mine.contains(ip)) continue;
                            final int from = round == 0 ? 0 : 1, to = round == 0 ? 1 : PORTS.length;
                            ex.execute(() -> { for (int k = from; k < to; k++) if (is(ip, PORTS[k], 650)) found.add(ip + ":" + PORTS[k]); });
                        }
                        ex.shutdown();
                        ex.awaitTermination(14, TimeUnit.SECONDS);
                        ex.shutdownNow();
                    }
                } else net = true;
            } catch (Exception ignored) { } finally { finding = false; }
            JSONArray r = new JSONArray();
            synchronized (found) { for (String f : found) r.put(f); }
            a.js("window.nativePcs&&nativePcs(" + r + "," + net + ")");
        }).start();
    }

    boolean on() { return box != null; }

    @SuppressLint("SetJavaScriptEnabled")
    void open(final String at) {
        if (!at.matches("[0-9.]+:\\d{2,5}") || !home(at.split(":")[0])) return;
        close();
        host = at;
        box = new FrameLayout(a);
        box.setBackgroundColor(0xFF0B0A0D);
        box.setClickable(true);
        w = new WebView(a);
        w.setBackgroundColor(0xFF0B0A0D);
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        w.setVerticalScrollBarEnabled(false);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setSupportZoom(false); s.setTextZoom(100);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("musyl".equals(u.getScheme())) { a.ui.post(() -> close()); return true; }
                return !host.equals(u.getAuthority());
            }
            @Override public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript("(()=>{const b=document.querySelector('#bar');if(!b||document.querySelector('#xq'))return;"
                    + "const x=document.createElement('button');x.id='xq';x.setAttribute('aria-label','Volver a Musyl');"
                    + "x.style.cssText='width:44px;height:44px;display:grid;place-items:center;margin-left:-14px;flex:none;color:#fff;position:relative;z-index:9';"
                    + "x.innerHTML='<svg><use href=\"#i-back\"/></svg>';x.onclick=()=>{location.href='musyl://close'};b.prepend(x);"
                    + "const p=document.querySelector('#pair');if(p){const y=x.cloneNode(true);y.id='';y.onclick=x.onclick;y.style.position='absolute';y.style.top='8px';y.style.left='26px';p.append(y)}})()", null);
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) { a.ui.post(() -> close()); a.js("window.nativePcFail&&nativePcFail()"); }
            }
        });
        box.addView(w, new FrameLayout.LayoutParams(-1, -1));
        if (android.os.Build.VERSION.SDK_INT >= 30) box.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int ime = in.getInsets(WindowInsets.Type.ime()).bottom;
            v.setPadding(b.left, b.top, b.right, Math.max(b.bottom, ime));
            return WindowInsets.CONSUMED;
        });
        a.addContentView(box, new FrameLayout.LayoutParams(-1, -1));
        box.requestApplyInsets();
        box.setAlpha(0f); box.setTranslationY(60f * a.getResources().getDisplayMetrics().density);
        box.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        w.loadUrl("http://" + at + "/");
        w.requestFocus();
    }

    void close() {
        if (box == null) return;
        final FrameLayout b = box; final WebView v = w;
        box = null; w = null;
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(b.getWindowToken(), 0);
        b.animate().cancel();
        b.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            if (b.getParent() != null) ((android.view.ViewGroup) b.getParent()).removeView(b);
            b.removeAllViews();
            v.destroy();
        }).start();
        if (a.web != null) a.web.requestFocus();
    }

    /** The volume buttons of the phone move the volume of the computer while its remote is open. */
    boolean key(KeyEvent e) {
        int k = e.getKeyCode();
        if (box == null || (k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN)) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && w != null) {
            int d = k == KeyEvent.KEYCODE_VOLUME_UP ? 4 : -4;
            w.evaluateJavascript("(()=>{const v=document.querySelector('#vol');if(!v)return;v.value=Math.max(0,Math.min(100,+v.value+(" + d + ")));v.dispatchEvent(new Event('input'));if(!document.querySelector('#now.on')&&window.toast)toast('Volumen '+v.value);else if(!document.querySelector('#now.on')){const t=document.querySelector('#to');if(t){t.textContent='Volumen '+v.value;t.classList.add('on');clearTimeout(window.__vt);window.__vt=setTimeout(()=>t.classList.remove('on'),1100)}}})()", null);
        }
        return true;
    }
}
