package com.musicalocal.app;

import android.util.LruCache;

class ArtCache extends LruCache<String, byte[]> {
    ArtCache() { super(24 * 1024 * 1024); }
    @Override protected int sizeOf(String k, byte[] v) { return v.length; }
}
