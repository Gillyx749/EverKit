package com.gillcentre;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.List;

/** The videos and songs Android knows about on this phone. */
final class Media {
    static final class Item {
        Uri uri;
        String title, artist = "", album = "", folder = "", path = "";
        long ms, size, added;
    }

    static final String[] NEEDS = Build.VERSION.SDK_INT >= 33 ? new String[]{"android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO"}
            : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};

    static boolean allowed(Context c) { return c.checkSelfPermission(NEEDS[0]) == PackageManager.PERMISSION_GRANTED; }

    static List<Item> videos(Context c) {
        List<Item> out = new ArrayList<>();
        Uri from = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] want = {"_id", "_display_name", "duration", "_size", "date_added", "bucket_display_name", "_data"};
        try (Cursor q = query(c, from, want, "is_pending=0", "date_added DESC")) {
            while (q != null && q.moveToNext()) {
                Item i = read(q, from);
                i.title = name(q.getString(1));
                i.folder = text(q, 5);
                i.path = text(q, 6);
                out.add(i);
            }
        }
        return out;
    }

    static List<Item> music(Context c) {
        List<Item> out = new ArrayList<>();
        Uri from = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] want = {"_id", "title", "duration", "_size", "date_added", "artist", "_data", "album"};
        try (Cursor q = query(c, from, want, "is_music!=0 AND is_pending=0", "title COLLATE NOCASE")) {
            while (q != null && q.moveToNext()) {
                Item i = read(q, from);
                i.title = text(q, 1);
                i.artist = known(text(q, 5), "Unknown artist");
                i.path = text(q, 6);
                i.album = known(text(q, 7), "Unknown album");
                out.add(i);
            }
        }
        return out;
    }

    private static Cursor query(Context c, Uri from, String[] want, String where, String order) {
        ContentResolver r = c.getContentResolver();
        return allowed(c) ? r.query(from, want, where, null, order) : null;
    }

    private static Item read(Cursor q, Uri from) {
        Item i = new Item();
        i.uri = ContentUris.withAppendedId(from, q.getLong(0));
        i.ms = q.getLong(2);
        i.size = q.getLong(3);
        i.added = q.getLong(4);
        return i;
    }

    private static String text(Cursor q, int column) { return q.isNull(column) ? "" : q.getString(column); }
    private static String known(String s, String otherwise) { return s.isEmpty() || s.equals("<unknown>") ? otherwise : s; }
    private static String name(String file) { return file == null ? "Video" : file.replaceFirst("\\.[A-Za-z0-9]{2,4}$", ""); }
}
