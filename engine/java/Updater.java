package __PKG__;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Self-update from GitHub Releases, with safety checks.
 * Before Android's installer is opened, the downloaded APK must:
 *  1) come over HTTPS from github.com / githubusercontent.com only;
 *  2) match the SHA-256 checksum published next to it in the Release;
 *  3) be this same app (same package name), newer than the installed one,
 *     and signed with the same key as the installed app.
 * Then the APK is handed to Android's own installer (system "Update" window).
 * Android 17 blocks apps from installing their own update directly
 * ("Self update is blocked by unknown source package"), the system installer is allowed.
 * Android checks the signature again itself, so a fake APK can never replace this app.
 */
final class Updater {
    interface Js { void js(String code); }

    static final long MAX_APK = 150L * 1024 * 1024;
    static final Pattern REPO = Pattern.compile("^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$");
    static final Pattern TAG = Pattern.compile("^build-(\\d{1,9})$");
    static final Pattern RELTAG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,40}$");
    static final Pattern NUM = Pattern.compile("^\\s*(\\d{1,9})\\s*$");
    static final Pattern SHA = Pattern.compile("\\b([0-9a-f]{64})\\b");

    final Activity a;
    final String apkName;
    final Js ui;
    final Executor pool;
    String waitingForPermission;

    Updater(Activity a, String apkName, Js ui, Executor pool) {
        this.a = a; this.apkName = apkName; this.ui = ui; this.pool = pool;
    }

    /* ---------- lifecycle: call from the activity ---------- */
    void onResume() {
        if (waitingForPermission != null && a.getPackageManager().canRequestPackageInstalls()) {
            final String n = waitingForPermission;
            waitingForPermission = null;
            pool.execute(() -> downloadAndInstall(n));
        }
    }

    void onPause() { }

    static File apkFile(android.content.Context c) {
        File d = new File(c.getCacheDir(), "updates");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, "update.apk");
    }

    /** Opens Android's installer window for the verified APK. */
    void openSystemInstaller() {
        a.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(ApkProvider.uriFor(a), ApkProvider.MIME);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                a.startActivity(i);
            } catch (Exception e) {
                fail("Cannot open Android installer");
            }
        });
    }

    /* ---------- info ---------- */
    String repo() {
        String r = a.getString(R.string.gh_repo).trim();
        return REPO.matcher(r).matches() ? r : "";
    }

    /** Optional fixed release tag in a shared downloads repo (app.json releaseTag). Empty = classic build-N releases. */
    String tag() {
        int id = a.getResources().getIdentifier("release_tag", "string", a.getPackageName());
        String t = id == 0 ? "" : a.getString(id).trim();
        return RELTAG.matcher(t).matches() ? t : "";
    }

    long myVersion() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).getLongVersionCode(); }
        catch (Exception e) { return 0; }
    }

    /** Background: asks GitHub for the newest build, answers onUpdateInfo(latest, mine, manual). latest = 0 means unknown / no internet. */
    void check(final boolean manual) {
        pool.execute(() -> {
            long latest = 0;
            try {
                String r = repo(), t = tag();
                if (!r.isEmpty() && !t.isEmpty()) {
                    HttpURLConnection c = open("https://github.com/" + r + "/releases/download/" + t + "/" + apkName + ".version", 8000);
                    if (c.getResponseCode() == 200) {
                        checkHost(c);
                        Matcher m = NUM.matcher(readAll(c.getInputStream(), 64));
                        if (m.matches()) latest = Long.parseLong(m.group(1));
                    }
                    c.disconnect();
                } else if (!r.isEmpty()) {
                    HttpURLConnection c = open("https://api.github.com/repos/" + r + "/releases/latest", 8000);
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    if (c.getResponseCode() == 200) {
                        checkHost(c);
                        JSONObject j = new JSONObject(readAll(c.getInputStream(), 1 << 20));
                        Matcher m = TAG.matcher(j.optString("tag_name", ""));
                        if (m.matches()) latest = Long.parseLong(m.group(1));
                    }
                    c.disconnect();
                }
            } catch (Exception ignored) { }
            ui.js("window.onUpdateInfo&&onUpdateInfo(" + latest + "," + myVersion() + "," + manual + ")");
        });
    }

    /** UI thread or any: start installing build n (asks for "Install unknown apps" first if needed). */
    void install(final String n) {
        a.runOnUiThread(() -> {
            if (!a.getPackageManager().canRequestPackageInstalls()) {
                waitingForPermission = n;
                CharSequence name = a.getApplicationInfo().loadLabel(a.getPackageManager());
                ui.js("window.toast&&toast(" + JSONObject.quote("Allow \"Install unknown apps\" for " + name + ", then press Back") + ")");
                try {
                    a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                } catch (Exception e) {
                    waitingForPermission = null;
                    fail("Cannot open settings");
                }
                return;
            }
            pool.execute(() -> downloadAndInstall(n));
        });
    }

    void fail(String msg) {
        ui.js("window.onUpdateFailed&&onUpdateFailed(" + JSONObject.quote(msg == null ? "" : msg) + ")");
    }

    void progress(int pct) {
        ui.js("window.onUpdateProgress&&onUpdateProgress(" + pct + ")");
    }

    /* ---------- download, verify, install ---------- */
    void downloadAndInstall(String n) {
        File f = apkFile(a);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        boolean ok = false;
        try {
            String r = repo();
            if (r.isEmpty()) throw new Exception("Repository name missing in this build");
            String num = n == null ? "" : n.replaceAll("[^0-9]", "");
            if (num.isEmpty() || num.length() > 9) throw new Exception("Bad version number");
            if (Long.parseLong(num) <= myVersion()) throw new Exception("Already up to date");
            String t = tag();
            String base = t.isEmpty()
                ? "https://github.com/" + r + "/releases/download/build-" + num + "/"
                : "https://github.com/" + r + "/releases/download/" + t + "/";

            String expected = fetchChecksum(base + apkName + ".sha256");

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            HttpURLConnection c = open(base + apkName, 30000);
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("Download failed (HTTP " + code + ")");
            checkHost(c);
            long total = c.getContentLengthLong();
            if (total > MAX_APK) throw new Exception("File too large");
            long done = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                int rd, last = -1;
                while ((rd = in.read(buf)) > 0) {
                    done += rd;
                    if (done > MAX_APK) throw new Exception("File too large");
                    md.update(buf, 0, rd);
                    out.write(buf, 0, rd);
                    if (total > 0) {
                        int pct = (int) (done * 95 / total);
                        if (pct != last) { last = pct; progress(pct); }
                    }
                }
            }
            c.disconnect();
            if (total > 0 && done != total) throw new Exception("Download interrupted, try again");
            if (!hex(md.digest()).equals(expected)) throw new Exception("Checksum mismatch: file damaged, try again");

            verifyApk(f);

            ok = true;
            openSystemInstaller();
            progress(100);
        } catch (Exception e) {
            String m = e.getMessage();
            fail(m == null || m.isEmpty() ? e.getClass().getSimpleName() : m);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            if (!ok) f.delete();
        }
    }

    /** The APK must be this app, newer than the installed one, and signed with the same key. */
    void verifyApk(File f) throws Exception {
        PackageManager pm = a.getPackageManager();
        PackageInfo p = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (p == null) throw new Exception("Downloaded file is not a valid app");
        if (!a.getPackageName().equals(p.packageName)) throw new Exception("Wrong app in the update, refused");
        if (p.getLongVersionCode() <= myVersion()) throw new Exception("Update is not newer than the installed app");
        Signature[] theirs = signers(p.signingInfo);
        Signature[] mine = signers(pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES).signingInfo);
        // If Android could not read the certificates here, its installer still enforces the same rule.
        if (theirs != null && mine != null && !sameSigner(mine, theirs))
            throw new Exception("Update is signed with a different key, refused");
    }

    static Signature[] signers(SigningInfo si) {
        if (si == null) return null;
        Signature[] s = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
        return s == null || s.length == 0 ? null : s;
    }

    static boolean sameSigner(Signature[] mine, Signature[] theirs) {
        for (Signature x : mine)
            for (Signature y : theirs)
                if (Arrays.equals(x.toByteArray(), y.toByteArray())) return true;
        return false;
    }

    String fetchChecksum(String url) throws Exception {
        HttpURLConnection c = open(url, 15000);
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("No checksum in this Release (HTTP " + code + ")");
        checkHost(c);
        Matcher m = SHA.matcher(readAll(c.getInputStream(), 4096).toLowerCase(Locale.ROOT));
        c.disconnect();
        if (!m.find()) throw new Exception("Bad checksum file in Release");
        return m.group(1);
    }

    static HttpURLConnection open(String url, int readTimeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(readTimeout);
        c.setUseCaches(false);
        return c;
    }

    /** Only HTTPS from GitHub (redirects go to *.githubusercontent.com). */
    static void checkHost(HttpURLConnection c) throws Exception {
        URL u = c.getURL();
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        boolean ok = "https".equals(u.getProtocol())
            && (h.equals("github.com") || h.equals("api.github.com") || h.endsWith(".githubusercontent.com"));
        if (!ok) throw new Exception("Unexpected download server: " + h);
    }

    static String readAll(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        try (InputStream i = in) {
            while ((r = i.read(buf)) > 0) {
                bo.write(buf, 0, r);
                if (bo.size() > limit) throw new Exception("Response too large");
            }
        }
        return bo.toString("UTF-8");
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }
}
