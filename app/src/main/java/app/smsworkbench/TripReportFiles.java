package app.smsworkbench;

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
import java.io.IOException;
import java.util.UUID;

public final class TripReportFiles extends ContentProvider {
    static final String MIME = "application/pdf";
    private static final String DISPLAY_NAME = "Trip expense report.pdf";
    private static final String SUFFIX = ".tripreports";
    private static final long FILE_LIFETIME = 48 * 60 * 60 * 1000L;

    static Uri generate(Context context, Trip trip, Trip.Summary summary, DailyLedger catalog) throws IOException {
        File directory = directory(context);
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Could not open report storage.");
        File[] reports = directory.listFiles();
        if (reports != null) {
            long cutoff = System.currentTimeMillis() - FILE_LIFETIME;
            for (File report : reports) {
                if (validName(report.getName()) && report.lastModified() < cutoff) report.delete();
            }
        }
        String name = UUID.randomUUID() + ".pdf";
        File file = new File(directory, name);
        boolean complete = false;
        try {
            TripPdf.write(file, trip, summary, catalog);
            complete = true;
            return new Uri.Builder().scheme("content").authority(context.getPackageName() + SUFFIX)
                .appendPath(name).build();
        } finally {
            if (!complete) file.delete();
        }
    }

    private static File directory(Context context) { return new File(context.getCacheDir(), "shared-trip-reports"); }

    private static boolean validName(String name) {
        return name != null && name.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}[.]pdf");
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        var context = getContext();
        if (context == null || !context.getPackageName().concat(SUFFIX).equals(uri.getAuthority())
                || uri.getPathSegments().size() != 1 || !validName(uri.getLastPathSegment())) {
            throw new FileNotFoundException("Unknown trip report.");
        }
        var file = new File(directory(context), uri.getLastPathSegment());
        if (!file.isFile()) throw new FileNotFoundException("Trip report is unavailable.");
        return file;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        try { resolve(uri); return MIME; } catch (FileNotFoundException missing) { return null; }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Trip reports are read-only.");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        var result = new MatrixCursor(columns, 1);
        try {
            var file = resolve(uri);
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = DISPLAY_NAME;
                else if (OpenableColumns.SIZE.equals(columns[i])) row[i] = file.length();
            }
            result.addRow(row);
        } catch (FileNotFoundException missing) {
            // An old share can expire when the cache is cleared.
        }
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
