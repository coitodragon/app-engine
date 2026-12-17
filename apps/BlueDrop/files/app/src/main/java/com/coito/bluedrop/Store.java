package com.coito.bluedrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Everything BlueDrop keeps on the phone: own device id, trusted PCs (pair key encrypted with an
 * Android Keystore key that never leaves the phone), settings and the list of recent files.
 */
final class Store {
    private static final String KS_ALIAS = "bluedrop_pair_keys";
    private static final int MAX_RECENT = 40;
    private final SharedPreferences sp;

    Store(Context c) { sp = c.getApplicationContext().getSharedPreferences("bluedrop", Context.MODE_PRIVATE); }

    synchronized String myId() {
        String id = sp.getString("id", null);
        if (id == null) { id = Proto.newId(); sp.edit().putString("id", id).apply(); }
        return id;
    }

    /* ---------- settings ---------- */
    boolean receive() { return sp.getBoolean("receive", true); }
    void setReceive(boolean v) { sp.edit().putBoolean("receive", v).apply(); }
    String target() { return sp.getString("target", ""); }
    void setTarget(String id) { sp.edit().putString("target", id == null ? "" : id).apply(); }
    boolean onboarded() { return sp.getBoolean("onboarded", false); }
    void setOnboarded() { sp.edit().putBoolean("onboarded", true).apply(); }

    /* ---------- trusted devices ---------- */
    synchronized JSONArray peers() {
        try { return new JSONArray(sp.getString("peers", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    /** Same list without keys, for the page. */
    synchronized JSONArray peersPublic() {
        JSONArray a = peers(), r = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p == null) continue;
            try {
                r.put(new JSONObject().put("id", p.optString("id")).put("name", p.optString("name"))
                        .put("addr", p.optString("addr")).put("fp", p.optString("fp")).put("added", p.optLong("added"))
                        .put("last", p.optLong("last")));
            } catch (Exception ignored) { }
        }
        return r;
    }

    synchronized JSONObject peer(String id) {
        JSONArray a = peers();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null && p.optString("id").equals(id)) return p;
        }
        return null;
    }

    /** Current PC: the chosen one, else the first. */
    synchronized JSONObject targetPeer() {
        JSONObject p = peer(target());
        if (p == null) { JSONArray a = peers(); p = a.length() > 0 ? a.optJSONObject(0) : null; }
        return p;
    }

    byte[] key(String id) {
        JSONObject p = peer(id);
        if (p == null) return null;
        try { return decrypt(Base64.decode(p.optString("k"), Base64.NO_WRAP)); } catch (Exception e) { return null; }
    }

    synchronized void savePeer(String id, String name, String addr, String fp, byte[] key) throws Exception {
        JSONArray a = peers(), r = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null && !p.optString("id").equals(id)) r.put(p);
        }
        long now = System.currentTimeMillis();
        r.put(new JSONObject().put("id", id).put("name", name).put("addr", addr).put("fp", fp)
                .put("k", Base64.encodeToString(encrypt(key), Base64.NO_WRAP)).put("added", now).put("last", now));
        sp.edit().putString("peers", r.toString()).putString("target", id).apply();
    }

    synchronized void touchPeer(String id, String addr) {
        JSONArray a = peers();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null && p.optString("id").equals(id)) {
                try { p.put("last", System.currentTimeMillis()); if (addr != null && !addr.isEmpty()) p.put("addr", addr); } catch (Exception ignored) { }
            }
        }
        sp.edit().putString("peers", a.toString()).apply();
    }

    /** Remembers the PC's RFCOMM channel (only after an authenticated session). */
    synchronized void setCh(String id, int ch) {
        if (ch <= 0 || ch > 30) return;
        JSONArray a = peers();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null && p.optString("id").equals(id)) {
                try { p.put("ch", ch); } catch (Exception ignored) { }
            }
        }
        sp.edit().putString("peers", a.toString()).apply();
    }

    synchronized void forget(String id) {
        JSONArray a = peers(), r = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null && !p.optString("id").equals(id)) r.put(p);
        }
        sp.edit().putString("peers", r.toString()).apply();
        if (id.equals(target())) setTarget("");
    }

    /* ---------- recent files ---------- */
    synchronized JSONArray recent() {
        try { return new JSONArray(sp.getString("recent", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    synchronized void addRecent(String dir, String name, long size, String peer, String uri) {
        JSONArray a = recent(), r = new JSONArray();
        try {
            r.put(new JSONObject().put("dir", dir).put("name", name).put("size", size).put("peer", peer)
                    .put("uri", uri == null ? "" : uri).put("time", System.currentTimeMillis()));
        } catch (Exception ignored) { }
        for (int i = 0; i < a.length() && r.length() < MAX_RECENT; i++) r.put(a.opt(i));
        sp.edit().putString("recent", r.toString()).apply();
    }

    synchronized void clearRecent() { sp.edit().putString("recent", "[]").apply(); }

    /* ---------- Android Keystore ---------- */
    private SecretKey ksKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KS_ALIAS)) return (SecretKey) ks.getKey(KS_ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KS_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    private byte[] encrypt(byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, ksKey());
        byte[] iv = c.getIV(), ct = c.doFinal(plain);
        byte[] r = new byte[1 + iv.length + ct.length];
        r[0] = (byte) iv.length;
        System.arraycopy(iv, 0, r, 1, iv.length);
        System.arraycopy(ct, 0, r, 1 + iv.length, ct.length);
        return r;
    }

    private byte[] decrypt(byte[] blob) throws Exception {
        int n = blob[0];
        byte[] iv = new byte[n];
        System.arraycopy(blob, 1, iv, 0, n);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, ksKey(), new GCMParameterSpec(128, iv));
        return c.doFinal(blob, 1 + n, blob.length - 1 - n);
    }
}
