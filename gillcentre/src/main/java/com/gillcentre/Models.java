package com.gillcentre;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Finds AI model files (.gguf) on the phone. */
final class Models {
    static final String FOLDER = "Download/EverKit models", OWN = "Android/data/app.everkit/files/models";
    /** What a copy in progress is doing, or null. */
    static volatile String copying, problem;
    private static volatile boolean cancel;

    private Models() {}

    static File own(Context c) { return new File(c.getExternalFilesDir(null), "models"); }
    static File shared() { return new File(Environment.getExternalStorageDirectory(), FOLDER); }

    /** Whether the Download folder can be read. The app's own folder always can. */
    static boolean open() { return android.os.Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager(); }

    static List<File> all(Context c) {
        List<File> out = new ArrayList<>();
        own(c).mkdirs();
        if (open()) shared().mkdirs();
        for (File place : new File[]{own(c), shared()}) {
            File[] in = place.listFiles();
            if (in != null) for (File f : in) if (f.isFile() && f.getName().toLowerCase().endsWith(".gguf") && real(f)) out.add(f);
        }
        out.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    /** Every model file starts with the letters GGUF. A web page saved by mistake, or an unfinished copy, doesn't. */
    static boolean real(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            return in.read() == 'G' && in.read() == 'G' && in.read() == 'U' && in.read() == 'F';
        } catch (IOException e) { return false; }
    }

    /** The one chosen, or the only sensible guess. */
    static File chosen(Context c) {
        String path = Store.get(c, "ai").optString("model");
        List<File> all = all(c);
        for (File f : all) if (f.getPath().equals(path)) return f;
        return all.isEmpty() ? null : all.get(0);
    }

    static void choose(Context c, File f) { Store.save(c, "ai", Store.put(Store.get(c, "ai"), "model", f.getPath())); }

    static void stopCopying() { cancel = true; }

    /** Copies a file picked with Android's file picker into the app's folder. */
    static void copy(Context c, Uri from) {
        if (copying != null) return;
        String name = "model.gguf";
        long size = -1;
        try (Cursor q = c.getContentResolver().query(from, null, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int n = q.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = q.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && q.getString(n) != null) name = q.getString(n).replaceAll("[^\\w .()+-]", "_");
                if (s >= 0 && !q.isNull(s)) size = q.getLong(s);
            }
        } catch (RuntimeException e) { /* the copy below will say what's wrong */ }
        problem = null;
        if (!name.toLowerCase().endsWith(".gguf")) { problem = name + " isn't a .gguf model file"; return; }
        File to = new File(own(c), name), part = new File(own(c), name + ".part");
        own(c).mkdirs();
        if (to.exists()) { problem = "There's already a model called " + name; return; }
        if (size > own(c).getUsableSpace() - 500_000_000L) { problem = "Not enough free space for this model"; return; }
        cancel = false;
        copying = "Copying " + name + "…";
        long total = size;
        String title = name;
        new Thread(() -> {
            try (InputStream in = c.getContentResolver().openInputStream(from); FileOutputStream out = new FileOutputStream(part)) {
                byte[] b = new byte[1 << 20];
                long done = 0;
                for (int n; !cancel && (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    done += n;
                    copying = "Copying " + title + (total > 0 ? ", " + done * 100 / total + "%" : "");
                }
                if (cancel) throw new IOException("Copying stopped");
                if (!real(part)) throw new IOException(title + " isn't a working model file");
                if (!part.renameTo(to)) throw new IOException("Couldn't save the model");
                choose(c, to);
            } catch (IOException | RuntimeException e) {
                problem = e.getMessage() == null ? "Couldn't copy that file" : e.getMessage();
            }
            part.delete();
            copying = null;
        }, "model copy").start();
    }
}
