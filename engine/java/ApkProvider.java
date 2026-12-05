package __PKG__;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Gives Android's own installer read access to the downloaded, already verified update APK.
 * Not exported: only an app we explicitly grant a URI to (the system installer) can read it.
 */
public class ApkProvider extends ContentProvider {
    static final String MIME = "application/vnd.android.package-archive";

    static Uri uriFor(android.content.Context c) {
        return Uri.parse("content://" + c.getPackageName() + ".apkprovider/update.apk");
    }

    File file() { return Updater.apkFile(getContext()); }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) { return MIME; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"update.apk".equals(uri.getLastPathSegment()) || !"r".equals(mode)) throw new FileNotFoundException();
        File f = file();
        if (!f.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        File f = file();
        if (f.isFile()) c.addRow(new Object[]{"update.apk", f.length()});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
