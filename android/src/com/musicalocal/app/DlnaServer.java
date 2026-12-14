package com.musicalocal.app;

import android.content.ContentUris;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Makes the phone's music appear as a media library (UPnP/DLNA MediaServer) for TVs, e.g. Roku Media Player. */
class DlnaServer {
    final MainActivity a;
    final String uuid;
    final String name;
    volatile boolean running;
    ServerSocket ss;
    MulticastSocket ms;
    int port;
    final ExecutorService pool = Executors.newCachedThreadPool();
    android.net.wifi.WifiManager.MulticastLock mlock;
    android.net.wifi.WifiManager.WifiLock wlock;

    DlnaServer(MainActivity a) {
        this.a = a;
        android.content.SharedPreferences sp = a.getSharedPreferences("dlna", 0);
        String u = sp.getString("uuid", null);
        if (u == null) { u = java.util.UUID.randomUUID().toString(); sp.edit().putString("uuid", u).apply(); }
        uuid = u;
        name = "Música (" + android.os.Build.MODEL + ")";
    }

    String start() throws Exception {
        ss = new ServerSocket(0);
        port = ss.getLocalPort();
        running = true;
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) a.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
        mlock = wm.createMulticastLock("musicalocal:dlna"); mlock.setReferenceCounted(false); mlock.acquire();
        wlock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "musicalocal:dlna"); wlock.setReferenceCounted(false); wlock.acquire();
        PlaybackService.sharing = true; PlaybackService.refresh(a);
        Thread t = new Thread(() -> { while (running) { try { final Socket s = ss.accept(); pool.execute(() -> http(s)); } catch (Exception e) { if (!running) break; } } });
        t.setDaemon(true); t.start();
        Thread d = new Thread(this::ssdp); d.setDaemon(true); d.start();
        return ShareServer.ip();
    }

    void stop() {
        running = false;
        try { notify("ssdp:byebye"); } catch (Exception ignored) { }
        try { ss.close(); } catch (Exception ignored) { }
        try { ms.close(); } catch (Exception ignored) { }
        try { mlock.release(); wlock.release(); } catch (Exception ignored) { }
        if (a.share == null) { PlaybackService.sharing = false; PlaybackService.refresh(a); }
        pool.shutdownNow();
    }

    String base() { return "http://" + ShareServer.ip() + ":" + port; }
    static final String[] TYPES = {"upnp:rootdevice", "urn:schemas-upnp-org:device:MediaServer:1", "urn:schemas-upnp-org:service:ContentDirectory:1", "urn:schemas-upnp-org:service:ConnectionManager:1"};

    // ---------- SSDP ----------
    void ssdp() {
        try {
            ms = new MulticastSocket(1900);
            ms.setReuseAddress(true);
            InetAddress g = InetAddress.getByName("239.255.255.250");
            ms.joinGroup(g);
            ms.setSoTimeout(1000);
            long lastNotify = 0;
            byte[] buf = new byte[2048];
            while (running) {
                if (System.currentTimeMillis() - lastNotify > 60000) { notify("ssdp:alive"); lastNotify = System.currentTimeMillis(); }
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    ms.receive(p);
                    String m = new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII);
                    if (!m.startsWith("M-SEARCH")) continue;
                    String st = header(m, "ST");
                    for (String t : TYPES) if (st.equals("ssdp:all") || st.equals(t) || st.equals("uuid:" + uuid)) reply(p.getAddress(), p.getPort(), st.equals("ssdp:all") ? t : st);
                } catch (java.net.SocketTimeoutException ignored) { }
            }
        } catch (Exception ignored) { }
    }
    static String header(String m, String h) {
        for (String l : m.split("\r\n")) { int i = l.indexOf(':'); if (i > 0 && l.substring(0, i).trim().equalsIgnoreCase(h)) return l.substring(i + 1).trim(); }
        return "";
    }
    String usn(String t) { return t.equals("uuid:" + uuid) ? t : "uuid:" + uuid + "::" + t; }
    void reply(InetAddress to, int p, String st) throws Exception {
        String r = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLOCATION: " + base() + "/desc.xml\r\nSERVER: Android/1 UPnP/1.0 Musica/1\r\nST: " + st + "\r\nUSN: " + usn(st) + "\r\n\r\n";
        byte[] b = r.getBytes(StandardCharsets.US_ASCII);
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) { s.send(new DatagramPacket(b, b.length, to, p)); }
    }
    void notify(String nts) throws Exception {
        InetAddress g = InetAddress.getByName("239.255.255.250");
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) {
            List<String> all = new ArrayList<>(java.util.Arrays.asList(TYPES)); all.add("uuid:" + uuid);
            for (String t : all) {
                String r = "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: " + base() + "/desc.xml\r\nNT: " + t + "\r\nNTS: " + nts + "\r\nSERVER: Android/1 UPnP/1.0 Musica/1\r\nUSN: " + usn(t) + "\r\n\r\n";
                byte[] b = r.getBytes(StandardCharsets.US_ASCII);
                s.send(new DatagramPacket(b, b.length, g, 1900));
            }
        }
    }

    // ---------- HTTP ----------
    void http(Socket s) {
        try {
            s.setSoTimeout(20000);
            InputStream in = s.getInputStream();
            String line = readLine(in);
            if (line == null) { s.close(); return; }
            String[] p = line.split(" ");
            String method = p[0], path = p.length > 1 ? p[1] : "/";
            long rs = -1, re = -1; int len = 0; String action = "";
            String h;
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                String hl = h.toLowerCase();
                if (hl.startsWith("content-length:")) len = Integer.parseInt(h.substring(15).trim());
                if (hl.startsWith("soapaction:")) action = h.substring(11).trim().replace("\"", "");
                if (hl.startsWith("range:") && hl.contains("bytes=")) { String[] b = hl.substring(hl.indexOf("bytes=") + 6).trim().split("-", -1); try { rs = Long.parseLong(b[0]); } catch (Exception e) { rs = 0; } try { if (b.length > 1 && !b[1].isEmpty()) re = Long.parseLong(b[1]); } catch (Exception ignored) { } }
            }
            byte[] body = new byte[len]; int got = 0;
            while (got < len) { int n = in.read(body, got, len - got); if (n < 0) break; got += n; }
            OutputStream o = s.getOutputStream();
            boolean head = "HEAD".equals(method);
            if (path.equals("/desc.xml")) xml(o, desc());
            else if (path.equals("/cds.xml")) xml(o, CDS_SCPD);
            else if (path.equals("/cms.xml")) xml(o, CMS_SCPD);
            else if (path.equals("/cds/control")) xml(o, browse(new String(body, StandardCharsets.UTF_8), action));
            else if (path.equals("/cms/control")) xml(o, soap(action.contains("GetProtocolInfo")
                    ? "<u:GetProtocolInfoResponse xmlns:u=\"urn:schemas-upnp-org:service:ConnectionManager:1\"><Source>http-get:*:audio/mpeg:*,http-get:*:audio/flac:*,http-get:*:audio/x-flac:*,http-get:*:audio/mp4:*,http-get:*:audio/wav:*,http-get:*:audio/ogg:*</Source><Sink></Sink></u:GetProtocolInfoResponse>"
                    : "<u:GetCurrentConnectionIDsResponse xmlns:u=\"urn:schemas-upnp-org:service:ConnectionManager:1\"><ConnectionIDs>0</ConnectionIDs></u:GetCurrentConnectionIDsResponse>"));
            else if (path.startsWith("/m/")) media(o, Long.parseLong(path.substring(3).replaceAll("\\..*$", "")), rs, re, head);
            else if (path.startsWith("/a/")) { byte[] d = a.artFor(Long.parseLong(path.substring(3).replaceAll("\\..*$", ""))); if (d == null) send(o, 404, "text/plain", new byte[0]); else send(o, 200, "image/jpeg", d); }
            else if (path.equals("/icon.png")) { try (InputStream is = a.getResources().openRawResource(R.mipmap.ic_launcher)) { send(o, 200, "image/png", ShareServer.readAll(is)); } }
            else send(o, 404, "text/plain", new byte[0]);
            o.flush(); s.close();
        } catch (Exception e) { try { s.close(); } catch (Exception ignored) { } }
    }
    static String readLine(InputStream in) throws Exception {
        StringBuilder b = new StringBuilder(); int c;
        while ((c = in.read()) >= 0) { if (c == '\n') break; if (c != '\r') b.append((char) c); }
        return c < 0 && b.length() == 0 ? null : b.toString();
    }
    static void send(OutputStream o, int code, String type, byte[] body) throws Exception {
        o.write(("HTTP/1.1 " + code + (code == 200 ? " OK" : " Not Found") + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        o.write(body);
    }
    static void xml(OutputStream o, String x) throws Exception { send(o, 200, "text/xml; charset=\"utf-8\"", x.getBytes(StandardCharsets.UTF_8)); }

    void media(OutputStream o, long id, long rs, long re, boolean head) throws Exception {
        android.net.Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
        String mime = a.getContentResolver().getType(u);
        try (ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(u, "r")) {
            long size = pfd.getStatSize();
            long start = rs < 0 ? 0 : Math.min(rs, Math.max(0, size - 1)), end = re < 0 || re >= size ? size - 1 : re;
            o.write(((rs < 0 ? "HTTP/1.1 200 OK\r\n" : "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + start + "-" + end + "/" + size + "\r\n")
                    + "Content-Type: " + (mime == null ? "audio/mpeg" : mime) + "\r\nAccept-Ranges: bytes\r\nContent-Length: " + (end - start + 1)
                    + "\r\ntransferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            if (head) return;
            FileInputStream fi = new FileInputStream(pfd.getFileDescriptor());
            fi.getChannel().position(start);
            byte[] buf = new byte[65536]; long left = end - start + 1; int n;
            while (left > 0 && (n = fi.read(buf, 0, (int) Math.min(buf.length, left))) > 0) { o.write(buf, 0, n); left -= n; }
        }
    }

    String desc() {
        return "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><device>"
                + "<deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType><friendlyName>" + esc(name) + "</friendlyName><manufacturer>Música</manufacturer><modelName>Música</modelName><modelNumber>1</modelNumber>"
                + "<UDN>uuid:" + uuid + "</UDN><iconList><icon><mimetype>image/png</mimetype><width>96</width><height>96</height><depth>24</depth><url>/icon.png</url></icon></iconList><serviceList>"
                + "<service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId><SCPDURL>/cds.xml</SCPDURL><controlURL>/cds/control</controlURL><eventSubURL>/cds/event</eventSubURL></service>"
                + "<service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType><serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId><SCPDURL>/cms.xml</SCPDURL><controlURL>/cms/control</controlURL><eventSubURL>/cms/event</eventSubURL></service>"
                + "</serviceList></device></root>";
    }
    static String soap(String inner) { return "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" + inner + "</s:Body></s:Envelope>"; }
    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }
    static String tag(String x, String t) { java.util.regex.Matcher m = java.util.regex.Pattern.compile("<(?:\\w+:)?" + t + "[^>]*>([^<]*)<").matcher(x); return m.find() ? m.group(1).trim() : ""; }

    // ---------- library ----------
    static final java.util.regex.Pattern HIDE = java.util.regex.Pattern.compile("(?i)whatsapp|voice ?notes|notas de voz|telegram[^/]*voice|recordings?|grabaciones|call ?rec|ringtones|notifications|alarms");
    List<JSONObject> songs() {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(a.lastLibrary);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.getJSONObject(i);
                if (t.optLong("duration") < 30000 || HIDE.matcher(t.optString("folder")).find()) continue;
                out.add(t);
            }
        } catch (Exception ignored) { }
        out.sort((x, y) -> x.optString("title").compareToIgnoreCase(y.optString("title")));
        return out;
    }
    static String artistOf(JSONObject t) { String s = t.optString("artist"); return s.isEmpty() || s.equals("<unknown>") ? "Artista desconocido" : s; }
    static String hid(String s) { return Integer.toHexString(s.hashCode()); }

    String item(JSONObject t, String parent) {
        long id = t.optLong("id");
        String mime = t.optString("mime", "audio/mpeg"), ext = mime.contains("flac") ? ".flac" : mime.contains("mp4") ? ".m4a" : mime.contains("wav") ? ".wav" : mime.contains("ogg") ? ".ogg" : ".mp3";
        long d = t.optLong("duration") / 1000;
        String dur = String.format(java.util.Locale.US, "%d:%02d:%02d.000", d / 3600, d / 60 % 60, d % 60);
        return "<item id=\"t" + id + "\" parentID=\"" + parent + "\" restricted=\"1\"><dc:title>" + esc(t.optString("title")) + "</dc:title><upnp:artist>" + esc(artistOf(t)) + "</upnp:artist><dc:creator>" + esc(artistOf(t)) + "</dc:creator>"
                + "<upnp:album>" + esc(t.optString("album")) + "</upnp:album><upnp:class>object.item.audioItem.musicTrack</upnp:class><upnp:albumArtURI>" + base() + "/a/" + id + ".jpg</upnp:albumArtURI>"
                + "<res protocolInfo=\"http-get:*:" + mime + ":*\" duration=\"" + dur + "\">" + base() + "/m/" + id + ext + "</res></item>";
    }
    static String container(String id, String parent, String title, int n) {
        return "<container id=\"" + id + "\" parentID=\"" + parent + "\" restricted=\"1\" childCount=\"" + n + "\"><dc:title>" + esc(title) + "</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>";
    }

    String browse(String body, String action) {
        String oid = tag(body, "ObjectID"), flag = tag(body, "BrowseFlag");
        int start = 0, count = 0;
        try { start = Integer.parseInt(tag(body, "StartingIndex")); } catch (Exception ignored) { }
        try { count = Integer.parseInt(tag(body, "RequestedCount")); } catch (Exception ignored) { }
        List<JSONObject> all = songs();
        List<String> kids = new ArrayList<>();
        Map<String, List<JSONObject>> albums = new LinkedHashMap<>(), artists = new LinkedHashMap<>();
        for (JSONObject t : all) {
            String al = t.optString("album"); if (al.isEmpty()) al = "Sin álbum";
            albums.computeIfAbsent(al, k -> new ArrayList<>()).add(t);
            artists.computeIfAbsent(artistOf(t), k -> new ArrayList<>()).add(t);
        }
        if ("BrowseMetadata".equals(flag)) {
            if (oid.equals("0")) kids.add("<container id=\"0\" parentID=\"-1\" restricted=\"1\" childCount=\"3\"><dc:title>" + esc(name) + "</dc:title><upnp:class>object.container</upnp:class></container>");
            else if (oid.startsWith("t")) { for (JSONObject t : all) if (("t" + t.optLong("id")).equals(oid)) kids.add(item(t, "all")); }
            else kids.add(container(oid, "0", oid, 0));
        } else if (oid.equals("0")) {
            kids.add(container("all", "0", "Todas las canciones", all.size()));
            kids.add(container("albums", "0", "Álbumes", albums.size()));
            kids.add(container("artists", "0", "Artistas", artists.size()));
        } else if (oid.equals("all")) { for (JSONObject t : all) kids.add(item(t, "all")); }
        else if (oid.equals("albums")) { for (Map.Entry<String, List<JSONObject>> e : albums.entrySet()) kids.add(container("al" + hid(e.getKey()), "albums", e.getKey(), e.getValue().size())); }
        else if (oid.equals("artists")) { for (Map.Entry<String, List<JSONObject>> e : artists.entrySet()) kids.add(container("ar" + hid(e.getKey()), "artists", e.getKey(), e.getValue().size())); }
        else if (oid.startsWith("al")) { for (Map.Entry<String, List<JSONObject>> e : albums.entrySet()) if (("al" + hid(e.getKey())).equals(oid)) { List<JSONObject> l = new ArrayList<>(e.getValue()); l.sort((x, y) -> x.optInt("track") - y.optInt("track")); for (JSONObject t : l) kids.add(item(t, oid)); } }
        else if (oid.startsWith("ar")) { for (Map.Entry<String, List<JSONObject>> e : artists.entrySet()) if (("ar" + hid(e.getKey())).equals(oid)) for (JSONObject t : e.getValue()) kids.add(item(t, oid)); }
        int total = kids.size(), end = count <= 0 ? total : Math.min(total, start + count);
        StringBuilder didl = new StringBuilder("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">");
        for (int i = Math.min(start, total); i < end; i++) didl.append(kids.get(i));
        didl.append("</DIDL-Lite>");
        if (action.endsWith("#GetSearchCapabilities")) return soap("<u:GetSearchCapabilitiesResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\"><SearchCaps></SearchCaps></u:GetSearchCapabilitiesResponse>");
        if (action.endsWith("#GetSortCapabilities")) return soap("<u:GetSortCapabilitiesResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\"><SortCaps></SortCaps></u:GetSortCapabilitiesResponse>");
        if (action.endsWith("#GetSystemUpdateID")) return soap("<u:GetSystemUpdateIDResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\"><Id>1</Id></u:GetSystemUpdateIDResponse>");
        return soap("<u:BrowseResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\"><Result>" + esc(didl.toString()) + "</Result><NumberReturned>" + Math.max(0, end - Math.min(start, total)) + "</NumberReturned><TotalMatches>" + total + "</TotalMatches><UpdateID>1</UpdateID></u:BrowseResponse>");
    }

    static final String CDS_SCPD = "<?xml version=\"1.0\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>"
            + "<action><name>Browse</name><argumentList><argument><name>ObjectID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument><argument><name>BrowseFlag</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_BrowseFlag</relatedStateVariable></argument><argument><name>Filter</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Filter</relatedStateVariable></argument><argument><name>StartingIndex</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Index</relatedStateVariable></argument><argument><name>RequestedCount</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>SortCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SortCriteria</relatedStateVariable></argument><argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument><argument><name>NumberReturned</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>TotalMatches</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>UpdateID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_UpdateID</relatedStateVariable></argument></argumentList></action>"
            + "<action><name>GetSystemUpdateID</name><argumentList><argument><name>Id</name><direction>out</direction><relatedStateVariable>SystemUpdateID</relatedStateVariable></argument></argumentList></action>"
            + "<action><name>GetSearchCapabilities</name><argumentList><argument><name>SearchCaps</name><direction>out</direction><relatedStateVariable>SearchCapabilities</relatedStateVariable></argument></argumentList></action>"
            + "<action><name>GetSortCapabilities</name><argumentList><argument><name>SortCaps</name><direction>out</direction><relatedStateVariable>SortCapabilities</relatedStateVariable></argument></argumentList></action>"
            + "</actionList><serviceStateTable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ObjectID</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_BrowseFlag</name><dataType>string</dataType><allowedValueList><allowedValue>BrowseMetadata</allowedValue><allowedValue>BrowseDirectChildren</allowedValue></allowedValueList></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Filter</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Index</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Count</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_SortCriteria</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Result</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_UpdateID</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents=\"yes\"><name>SystemUpdateID</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>SearchCapabilities</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"no\"><name>SortCapabilities</name><dataType>string</dataType></stateVariable></serviceStateTable></scpd>";
    static final String CMS_SCPD = "<?xml version=\"1.0\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>"
            + "<action><name>GetProtocolInfo</name><argumentList><argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument><argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument></argumentList></action>"
            + "<action><name>GetCurrentConnectionIDs</name><argumentList><argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument></argumentList></action>"
            + "</actionList><serviceStateTable><stateVariable sendEvents=\"yes\"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"yes\"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable><stateVariable sendEvents=\"yes\"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable></serviceStateTable></scpd>";
}
