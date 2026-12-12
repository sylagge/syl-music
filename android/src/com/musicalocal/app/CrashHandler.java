package com.musicalocal.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Saves the stack trace of a crash so the next launch can include it in a problem report. */
class CrashHandler implements Thread.UncaughtExceptionHandler {
    final File file;
    final Thread.UncaughtExceptionHandler prev;

    CrashHandler(Context c, Thread.UncaughtExceptionHandler prev) {
        this.file = new File(c.getFilesDir(), "crash.txt");
        this.prev = prev;
    }

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String s = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " · hilo " + t.getName() + "\n" + sw;
            FileOutputStream o = new FileOutputStream(file);
            o.write(s.getBytes("UTF-8"));
            o.close();
        } catch (Exception ignored) { }
        if (prev != null) prev.uncaughtException(t, e);
    }

    static String read(Context c) {
        File f = new File(c.getFilesDir(), "crash.txt");
        if (!f.exists()) return "";
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 64000)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(b);
            in.close();
            f.delete();
            return new String(b, 0, Math.max(0, n), "UTF-8");
        } catch (Exception e) { return ""; }
    }
}
