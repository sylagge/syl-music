package com.musicalocal.app;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Whole-file stream for intercepted media. WebView handles Range requests itself:
 * it reads available() as the size and skip()s to the requested offset, so this
 * stream must start at byte 0 and make skip() a fast seek.
 */
class SeekStream extends InputStream {
    final FileInputStream in;
    final long limit;
    long pos;

    SeekStream(FileInputStream in, long limit) { this.in = in; this.limit = limit; }

    @Override public int read() throws IOException {
        if (pos >= limit) return -1;
        int c = in.read();
        if (c >= 0) pos++;
        return c;
    }

    @Override public int read(byte[] b, int o, int l) throws IOException {
        if (pos >= limit) return -1;
        int n = in.read(b, o, (int) Math.min(l, limit - pos));
        if (n > 0) pos += n;
        return n;
    }

    @Override public long skip(long n) throws IOException {
        long k = Math.min(n, limit - pos);
        if (k <= 0) return 0;
        in.getChannel().position(pos + k);
        pos += k;
        return k;
    }

    @Override public int available() { return (int) Math.max(0, Math.min(Integer.MAX_VALUE, limit - pos)); }

    @Override public void close() throws IOException { in.close(); }
}
