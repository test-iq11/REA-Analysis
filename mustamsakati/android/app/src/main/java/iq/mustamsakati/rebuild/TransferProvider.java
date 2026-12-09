package iq.mustamsakati.rebuild;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.regex.Pattern;

public final class TransferProvider extends ContentProvider {
    static final String AUTHORITY = "iq.mustamsakati.rebuild.transfer";
    private static final Pattern SAFE_NAME = Pattern.compile("[a-zA-Z0-9_-]{1,96}\\.(jpg|pdf)");

    static File folder(Context context, String kind) {
        File folder = new File(context.getCacheDir(), kind);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("Cache folder unavailable");
        return folder;
    }

    static Uri uri(String kind, File file) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(kind)
                .appendPath(file.getName()).build();
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        File file = resolve(uri);
        return file.getName().endsWith(".pdf") ? "application/pdf" : "image/jpeg";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File file = resolve(uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : columns) {
            row.add(switch (column) {
                case OpenableColumns.DISPLAY_NAME -> file.getName();
                case OpenableColumns.SIZE -> file.length();
                default -> null;
            });
        }
        return result;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(uri);
        boolean capture = uri.getPathSegments().get(0).equals("capture");
        if (!capture && !mode.equals("r")) throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
    }

    private File resolve(Uri uri) {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || !SAFE_NAME.matcher(parts.get(1)).matches()) {
            throw new IllegalArgumentException("Unknown transfer file");
        }
        String kind = parts.get(0);
        String name = parts.get(1);
        if ((!kind.equals("capture") || !name.endsWith(".jpg"))
                && (!kind.equals("exports") || !name.endsWith(".pdf"))) {
            throw new IllegalArgumentException("Unknown transfer location");
        }
        return new File(folder(getContext(), kind), name);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
