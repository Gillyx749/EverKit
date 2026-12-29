package com.gillcentre.burner;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;

/** Lets another app read one finished download, only when the user taps Open. */
public class TempFileProvider extends ContentProvider {
    static Uri uriFor(Downloads.Item d) {
        return new Uri.Builder().scheme("content").authority("app.everkit.burner")
                .appendPath(Long.toString(d.id)).appendPath(d.name).build();
    }

    private static Downloads.Item find(Uri uri) {
        if (uri.getPathSegments().isEmpty()) return null;
        String id = uri.getPathSegments().get(0);
        for (Downloads.Item d : Downloads.items) {
            if (Long.toString(d.id).equals(id) && d.finished()) return d;
        }
        return null;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        Downloads.Item d = find(uri);
        return d == null ? null : d.mime;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Downloads.Item d = find(uri);
        if (d == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(d.file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        Downloads.Item d = find(uri);
        if (d != null) c.addRow(new Object[]{d.name, d.file.length()});
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
