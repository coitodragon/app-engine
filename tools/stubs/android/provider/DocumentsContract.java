package android.provider; import android.net.Uri; import android.content.ContentResolver; import java.io.FileNotFoundException;
public final class DocumentsContract { public static final String EXTRA_INITIAL_URI="android.provider.extra.INITIAL_URI";
public static String getTreeDocumentId(Uri u){return null;} public static String getDocumentId(Uri u){return null;}
public static Uri buildDocumentUriUsingTree(Uri t,String id){return null;} public static Uri buildChildDocumentsUriUsingTree(Uri t,String id){return null;} public static Uri buildDocumentUri(String a,String id){return null;} public static Uri buildRootUri(String a,String r){return null;}
public static Uri createDocument(ContentResolver r,Uri p,String mime,String name) throws FileNotFoundException{return null;}
public static Uri renameDocument(ContentResolver r,Uri d,String name) throws FileNotFoundException{return null;}
public static boolean deleteDocument(ContentResolver r,Uri d) throws FileNotFoundException{return false;}
public static Uri moveDocument(ContentResolver r,Uri d,Uri src,Uri dst) throws FileNotFoundException{return null;}
public static boolean isTreeUri(Uri u){return false;}
public static final class Document { public static final String COLUMN_DOCUMENT_ID="document_id",COLUMN_DISPLAY_NAME="_display_name",COLUMN_MIME_TYPE="mime_type",COLUMN_SIZE="_size",COLUMN_LAST_MODIFIED="last_modified",COLUMN_FLAGS="flags",MIME_TYPE_DIR="vnd.android.document/directory"; public static final int FLAG_SUPPORTS_DELETE=4,FLAG_SUPPORTS_MOVE=256,FLAG_SUPPORTS_RENAME=64; } }
