package org.camaralan.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

public final class UpdateProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://org.camaralan.app.updates/update");
    static File file(android.content.Context context) {
        return new File(new File(context.getFilesDir(), "updates"), "PenguCast.apk");
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        if (!URI.equals(uri)) throw new IllegalArgumentException("URI inválida");
        return "application/vnd.android.package-archive";
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!URI.equals(uri) || !"r".equals(mode)) throw new FileNotFoundException("Acceso inválido");
        return ParcelFileDescriptor.open(file(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (!URI.equals(uri)) throw new IllegalArgumentException("URI inválida");
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(projection);
        Object[] values = new Object[projection.length];
        for (int i=0; i<projection.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(projection[i])) values[i] = "PenguCast.apk";
            if (OpenableColumns.SIZE.equals(projection[i])) values[i] = file(getContext()).length();
        }
        cursor.addRow(values);
        return cursor;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
