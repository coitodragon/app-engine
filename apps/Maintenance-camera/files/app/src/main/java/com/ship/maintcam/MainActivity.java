package com.ship.maintcam;

import android.Manifest;
import android.app.Activity;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.util.Size;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends EngineActivity {
    static final int REQ_CAMERA = 1, REQ_DELETE = 2, REQ_PERM = 3;
    static final String ROOT = "Pictures/Maintenance/";
    static final Uri EXT = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

    SharedPreferences prefs;
    Uri pendingDelete;
    volatile Uri lastReport;
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final int MAXPX = 1100;

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("mc", MODE_PRIVATE);
        super.onCreate(saved);
        if (saved == null) cleanupPending();

        String perm = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES" : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_PERM);
        }
    }

    static String jsq(String m) {
        return m == null ? "" : m.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        js("window.onResumeApp&&onResumeApp()");
    }

    long fileSize(Uri u) {
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r")) {
            return pfd == null ? 0 : pfd.getStatSize();
        } catch (Exception e) {
            return 0;
        }
    }

    void deleteQuiet(Uri u) {
        try { getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
    }

    /** App was closed while the camera was open: remove the empty file if nothing was saved. */
    void cleanupPending() {
        String p = prefs.getString("pending", null);
        if (p == null) return;
        Uri u = Uri.parse(p);
        if (fileSize(u) <= 0) deleteQuiet(u);
        prefs.edit().remove("pending").apply();
    }

    void startCapture(String area, String name) {
        Uri u = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, ROOT + area + "/");
            v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
            u = getContentResolver().insert(EXT, v);
            if (u == null) throw new IllegalStateException("insert failed");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, u);
            i.setClipData(ClipData.newRawUri("photo", u));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.edit().putString("pending", u.toString()).commit();
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) {
            if (u != null) deleteQuiet(u);
            prefs.edit().remove("pending").apply();
            js("window.onPhotoResult&&onPhotoResult(false,'No camera app found')");
        } catch (Exception e) {
            if (u != null) deleteQuiet(u);
            prefs.edit().remove("pending").apply();
            js("window.onPhotoResult&&onPhotoResult(false,'Could not start camera')");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAMERA) {
            String p = prefs.getString("pending", null);
            prefs.edit().remove("pending").apply();
            boolean ok = false;
            if (p != null) {
                Uri u = Uri.parse(p);
                ok = res == RESULT_OK && fileSize(u) > 0;
                if (!ok) deleteQuiet(u);
            }
            js("window.onPhotoResult&&onPhotoResult(" + ok + ")");
        } else if (req == REQ_DELETE) {
            boolean ok = res == RESULT_OK;
            if (ok && pendingDelete != null) {
                try { ok = getContentResolver().delete(pendingDelete, null, null) > 0; } catch (Exception e) { ok = false; }
            }
            pendingDelete = null;
            js("window.onDeleted&&onDeleted(" + ok + ")");
        }
    }

    /* ---------- report .docx ---------- */
    static String x(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default: if (ch >= 0x20 || ch == '\t') b.append(ch);
            }
        }
        return b.toString();
    }

    static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    static byte[] u8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    byte[] photoJpeg(String id, int[] wh) throws Exception {
        Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
        ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), u);
        Bitmap b = ImageDecoder.decodeBitmap(src, (dec, info, so) -> {
            int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            dec.setTargetSampleSize(Math.max(1, m / MAXPX));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        int w = b.getWidth(), h = b.getHeight();
        float sc = Math.min(1f, (float) MAXPX / Math.max(w, h));
        if (sc < 1f) {
            Bitmap b2 = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
            b.recycle();
            b = b2;
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 72, bo);
        wh[0] = b.getWidth();
        wh[1] = b.getHeight();
        b.recycle();
        return bo.toByteArray();
    }

    static final int TBL = 10772, COL = 3590;

    static String cellOpen(int w) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"" + w + "\" w:type=\"dxa\"/><w:vAlign w:val=\"center\"/></w:tcPr>";
    }

    static String wideRow(String text, String fill, String color, int sz) {
        return "<w:tr><w:trPr><w:cantSplit/></w:trPr><w:tc><w:tcPr><w:tcW w:w=\"" + TBL + "\" w:type=\"dxa\"/><w:gridSpan w:val=\"3\"/>"
            + "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"" + fill + "\"/></w:tcPr>"
            + "<w:p><w:pPr><w:keepNext/><w:spacing w:before=\"40\" w:after=\"40\"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val=\"" + color + "\"/><w:sz w:val=\"" + sz + "\"/></w:rPr>"
            + "<w:t xml:space=\"preserve\">" + x(text) + "</w:t></w:r></w:p></w:tc></w:tr>";
    }

    void makeReport(String json) {
        Uri out = null;
        try {
            JSONObject spec = new JSONObject(json);
            String fileName = spec.getString("fileName");
            JSONArray jobs = spec.getJSONArray("jobs");
            int total = 0, done = 0;
            for (int j = 0; j < jobs.length(); j++) {
                JSONArray rows = jobs.getJSONObject(j).getJSONArray("rows");
                for (int r = 0; r < rows.length(); r++)
                    for (int c = 0; c < 3; c++) if (!rows.getJSONArray(r).optString(c, "").isEmpty()) total++;
            }

            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, DOCX);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Maintenance/");
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new Exception("Cannot create file");

            StringBuilder body = new StringBuilder();
            StringBuilder rels = new StringBuilder();
            int img = 0;
            try (OutputStream os = getContentResolver().openOutputStream(out);
                 ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(os))) {

                String title = spec.optString("title", "");
                if (!title.isEmpty()) {
                    body.append("<w:p><w:pPr><w:spacing w:after=\"0\"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"28\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(x(title)).append("</w:t></w:r></w:p>");
                    String sub = spec.optString("subtitle", "");
                    body.append("<w:p><w:pPr><w:spacing w:after=\"120\"/></w:pPr><w:r><w:rPr><w:color w:val=\"555555\"/><w:sz w:val=\"18\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(x(sub)).append("</w:t></w:r></w:p>");
                }
                body.append("<w:tbl><w:tblPr><w:tblW w:w=\"").append(TBL).append("\" w:type=\"dxa\"/><w:jc w:val=\"center\"/><w:tblBorders>");
                for (String side : new String[]{"top", "left", "bottom", "right", "insideH", "insideV"})
                    body.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"000000\"/>");
                body.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:top w:w=\"28\" w:type=\"dxa\"/><w:left w:w=\"57\" w:type=\"dxa\"/>")
                    .append("<w:bottom w:w=\"28\" w:type=\"dxa\"/><w:right w:w=\"57\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr>")
                    .append("<w:tblGrid><w:gridCol w:w=\"").append(COL).append("\"/><w:gridCol w:w=\"").append(COL + 1).append("\"/><w:gridCol w:w=\"").append(COL + 1).append("\"/></w:tblGrid>");

                JSONArray hd = spec.optJSONArray("headers");
                body.append("<w:tr><w:trPr><w:tblHeader/><w:cantSplit/></w:trPr>");
                for (int c = 0; c < 3; c++) {
                    String t = hd != null ? hd.optString(c, "") : "";
                    body.append(cellOpen(c == 0 ? COL : COL + 1))
                        .append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"100\" w:after=\"100\"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"22\"/></w:rPr><w:t>")
                        .append(x(t)).append("</w:t></w:r></w:p></w:tc>");
                }
                body.append("</w:tr>");

                for (int j = 0; j < jobs.length(); j++) {
                    JSONObject job = jobs.getJSONObject(j);
                    String area = job.optString("area", "");
                    if (!area.isEmpty()) body.append(wideRow(area.toUpperCase(), "1F3864", "FFFFFF", 22));
                    body.append(wideRow(job.optString("caption", ""), "D9D9D9", "000000", 20));
                    JSONArray rows = job.getJSONArray("rows");
                    for (int r = 0; r < rows.length(); r++) {
                        JSONArray row = rows.getJSONArray(r);
                        body.append("<w:tr><w:trPr><w:cantSplit/></w:trPr>");
                        for (int c = 0; c < 3; c++) {
                            String id = row.optString(c, "");
                            body.append(cellOpen(c == 0 ? COL : COL + 1)).append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr>");
                            if (!id.isEmpty()) {
                                try {
                                    int[] wh = new int[2];
                                    byte[] jpg = photoJpeg(id, wh);
                                    img++;
                                    put(zip, "word/media/image" + img + ".jpeg", jpg);
                                    rels.append("<Relationship Id=\"rIdImg").append(img).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image")
                                        .append(img).append(".jpeg\"/>");
                                    long cx = 2160000L, cy = cx * wh[1] / Math.max(1, wh[0]);
                                    if (cy > 3060000L) { cy = 3060000L; cx = cy * wh[0] / Math.max(1, wh[1]); }
                                    body.append("<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                                        .append("<wp:docPr id=\"").append(img).append("\" name=\"Picture ").append(img).append("\"/>")
                                        .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>")
                                        .append("<pic:nvPicPr><pic:cNvPr id=\"").append(img).append("\" name=\"image").append(img).append(".jpeg\"/><pic:cNvPicPr/></pic:nvPicPr>")
                                        .append("<pic:blipFill><a:blip r:embed=\"rIdImg").append(img).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                                        .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
                                        .append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>");
                                } catch (Exception pe) {
                                    body.append("<w:r><w:rPr><w:color w:val=\"B23A2B\"/><w:sz w:val=\"16\"/></w:rPr><w:t>photo missing</w:t></w:r>");
                                }
                                done++;
                                js("window.onReportProgress&&onReportProgress(" + done + "," + total + ")");
                            }
                            body.append("</w:p></w:tc>");
                        }
                        body.append("</w:tr>");
                    }
                }
                body.append("</w:tbl><w:p/>");

                String doc = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                    + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                    + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                    + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>"
                    + body
                    + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"567\" w:right=\"567\" w:bottom=\"567\" w:left=\"567\" w:header=\"284\" w:footer=\"284\" w:gutter=\"0\"/></w:sectPr>"
                    + "</w:body></w:document>";
                put(zip, "word/document.xml", u8(doc));
                put(zip, "word/_rels/document.xml.rels", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                    + rels + "</Relationships>"));
                put(zip, "word/styles.xml", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults>"
                    + "<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/><w:lang w:val=\"en-GB\"/></w:rPr></w:rPrDefault>"
                    + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                    + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style></w:styles>"));
                put(zip, "_rels/.rels", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>"));
                put(zip, "[Content_Types].xml", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>"
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                    + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                    + "</Types>"));
            }
            String shown = fileName;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Exception ignored) { }
            lastReport = out;
            js("window.onReportDone&&onReportDone(true,'" + jsq(shown) + "')");
        } catch (Throwable e) {
            if (out != null) deleteQuiet(out);
            js("window.onReportDone&&onReportDone(false,'" + jsq(e.getMessage()) + "')");
        }
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void buildReport(final String json) { pool.execute(() -> makeReport(json)); }

        @JavascriptInterface
        public void shareReport() {
            ui.post(() -> {
                if (lastReport == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(DOCX);
                    i.putExtra(Intent.EXTRA_STREAM, lastReport);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Send report"));
                } catch (Exception e) { js("toast('No app to send the file')"); }
            });
        }

        @JavascriptInterface
        public void openReport() {
            ui.post(() -> {
                if (lastReport == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(lastReport, DOCX);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) { js("toast('No app to open .docx – use Send or copy it to the PC')"); }
            });
        }

        @JavascriptInterface
        public String listPhotos() {
            JSONArray arr = new JSONArray();
            String[] proj = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED
            };
            try (Cursor c = getContentResolver().query(EXT, proj,
                    MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                while (c != null && c.moveToNext()) {
                    String rel = c.getString(2);
                    if (rel == null || rel.length() <= ROOT.length()) continue;
                    String area = rel.substring(ROOT.length());
                    if (area.endsWith("/")) area = area.substring(0, area.length() - 1);
                    if (area.isEmpty() || area.contains("/")) continue;
                    long date = c.getLong(3);
                    if (date == 0) date = c.getLong(4) * 1000L;
                    JSONObject o = new JSONObject();
                    o.put("id", String.valueOf(c.getLong(0)));
                    o.put("name", c.getString(1));
                    o.put("area", area);
                    o.put("date", date);
                    arr.put(o);
                }
            } catch (Exception ignored) { }
            return arr.toString();
        }

        @JavascriptInterface
        public void thumb(final String id) {
            pool.execute(() -> {
                String data = "";
                try {
                    Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
                    Bitmap b = getContentResolver().loadThumbnail(u, new Size(400, 400), null);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 75, bo);
                    data = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                } catch (Exception ignored) { }
                js("window.onThumb&&onThumb('" + id.replaceAll("[^0-9]", "") + "','" + data + "')");
            });
        }

        @JavascriptInterface
        public void takePhoto(final String area, final String fileName) {
            ui.post(() -> startCapture(area, fileName));
        }

        @JavascriptInterface
        public void openPhoto(final String id) {
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(ContentUris.withAppendedId(EXT, Long.parseLong(id)), "image/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) {
                    js("toast('No gallery app found')");
                }
            });
        }

        @JavascriptInterface
        public void deletePhoto(final String id) {
            ui.post(() -> {
                Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
                try {
                    int n = getContentResolver().delete(u, null, null);
                    js("window.onDeleted&&onDeleted(" + (n > 0) + ")");
                } catch (SecurityException e) {
                    try {
                        IntentSender is;
                        if (Build.VERSION.SDK_INT >= 30) {
                            is = MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(u)).getIntentSender();
                        } else if (e instanceof RecoverableSecurityException) {
                            is = ((RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender();
                            pendingDelete = u;
                        } else {
                            throw e;
                        }
                        startIntentSenderForResult(is, REQ_DELETE, null, 0, 0, 0);
                    } catch (Exception x) {
                        js("window.onDeleted&&onDeleted(false)");
                    }
                }
            });
        }
    }
}
