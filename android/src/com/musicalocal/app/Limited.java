package com.musicalocal.app;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

class Limited extends FilterInputStream {
    long left;
    Limited(InputStream in, long n) { super(in); left = n; }
    @Override public int read() throws IOException { if (left <= 0) return -1; int c = super.read(); if (c >= 0) left--; return c; }
    @Override public int read(byte[] b, int o, int l) throws IOException {
        if (left <= 0) return -1;
        int n = super.read(b, o, (int) Math.min(l, left));
        if (n > 0) left -= n;
        return n;
    }
}

