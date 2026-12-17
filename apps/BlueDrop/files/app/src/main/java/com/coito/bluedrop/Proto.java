package com.coito.bluedrop;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * BlueDrop protocol v1 (same as desktop/helper/Proto.cs). Pure Java, no Android classes, so it is tested on a PC.
 *
 * Frame: u32 big-endian length + body. Handshake frames are JSON, after it every frame is AES-256-GCM.
 * Pairing (once): ECDH P-256 + the 6-digit code from the PC screen confirms both sides -> shared 32-byte pair key K.
 * Session: both prove K with HMAC over fresh nonces -> per-direction AES keys. Unknown devices are refused at once.
 */
public final class Proto {
    public static final UUID SERVICE = UUID.fromString("f6c85c48-9a01-44b9-b579-eb4f8834fbf6");
    public static final String NAME = "BlueDrop";
    public static final int VERSION = 1;
    public static final int MAX_FRAME = 256 * 1024;
    public static final int CHUNK = 48 * 1024;
    public static final long MAX_FILE = 2L * 1024 * 1024 * 1024;

    static final byte T_CTL = 1, T_DATA = 2;
    private static final SecureRandom RND = new SecureRandom();

    private Proto() { }

    /** Error with a short code the UI turns into words: nopair, badcode, locked, unknown, auth, version, closed, cancel, ... */
    public static class ProtoException extends IOException {
        public final String code;
        public final int left;
        public ProtoException(String code) { this(code, -1); }
        public ProtoException(String code, int left) { super(code); this.code = code; this.left = left; }
    }

    /* ---------------- framing ---------------- */

    static void writeFrame(OutputStream out, byte[] body) throws IOException {
        int n = body.length;
        byte[] h = {(byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n};
        out.write(h);
        out.write(body);
        out.flush();
    }

    static byte[] readFrame(InputStream in) throws IOException {
        DataInputStream d = in instanceof DataInputStream ? (DataInputStream) in : new DataInputStream(in);
        int n;
        try { n = d.readInt(); } catch (EOFException e) { throw new ProtoException("closed"); }
        if (n < 0 || n > MAX_FRAME) throw new ProtoException("frame");
        byte[] b = new byte[n];
        try { d.readFully(b); } catch (EOFException e) { throw new ProtoException("closed"); }
        return b;
    }

    static void writeJson(OutputStream out, JSONObject o) throws IOException {
        writeFrame(out, o.toString().getBytes(StandardCharsets.UTF_8));
    }

    static JSONObject readJson(InputStream in) throws IOException {
        try {
            JSONObject o = new JSONObject(new String(readFrame(in), StandardCharsets.UTF_8));
            if ("err".equals(o.optString("t"))) throw new ProtoException(o.optString("code", "err"), o.optInt("left", -1));
            return o;
        } catch (org.json.JSONException e) {
            throw new ProtoException("json");
        }
    }

    /* ---------------- crypto helpers ---------------- */

    public static byte[] random(int n) { byte[] b = new byte[n]; RND.nextBytes(b); return b; }

    public static String newId() { return hex(random(8)); }

    static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }

    static byte[] unb64(String s) throws ProtoException {
        try { return Base64.getDecoder().decode(s); } catch (IllegalArgumentException e) { throw new ProtoException("b64"); }
    }

    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] p : parts) md.update(p);
            return md.digest();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** RFC 5869 HKDF-SHA256. */
    static byte[] hkdf(byte[] ikm, byte[] salt, String info, int len) {
        byte[] prk = hmac(salt == null || salt.length == 0 ? new byte[32] : salt, ikm);
        byte[] inf = info.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[len];
        byte[] t = new byte[0];
        int pos = 0;
        for (int i = 1; pos < len; i++) {
            byte[] in = new byte[t.length + inf.length + 1];
            System.arraycopy(t, 0, in, 0, t.length);
            System.arraycopy(inf, 0, in, t.length, inf.length);
            in[in.length - 1] = (byte) i;
            t = hmac(prk, in);
            int k = Math.min(t.length, len - pos);
            System.arraycopy(t, 0, out, pos, k);
            pos += k;
        }
        return out;
    }

    /** Length-prefixed concatenation: label + parts, each as u32 length + bytes. */
    static byte[] pack(String label, byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[][] all = new byte[parts.length + 1][];
        all[0] = label.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(parts, 0, all, 1, parts.length);
        for (byte[] p : all) {
            int n = p.length;
            o.write(n >>> 24); o.write(n >>> 16); o.write(n >>> 8); o.write(n);
            o.write(p, 0, n);
        }
        return o.toByteArray();
    }

    static byte[] u(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static byte[] cat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    static boolean same(byte[] a, byte[] b) { return MessageDigest.isEqual(a, b); }

    /** Short key fingerprint shown on both devices, e.g. "3F2A 91C0 7B44 E018". */
    public static String fingerprint(byte[] key) {
        String h = hex(sha256(u("BlueDrop fp"), key)).substring(0, 16).toUpperCase();
        return h.substring(0, 4) + " " + h.substring(4, 8) + " " + h.substring(8, 12) + " " + h.substring(12, 16);
    }

    static KeyPair ecKeyPair() throws IOException {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"), RND);
            return g.generateKeyPair();
        } catch (Exception e) { throw new IOException("ec", e); }
    }

    /** SHA-256 of the raw ECDH secret (same as .NET DeriveKeyFromHash(SHA256)). */
    static byte[] ecdh(KeyPair mine, byte[] peerSpki) throws IOException {
        try {
            PublicKey p = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(peerSpki));
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(mine.getPrivate());
            ka.doPhase(p, true);
            return sha256(ka.generateSecret());
        } catch (Exception e) { throw new ProtoException("key"); }
    }

    /* ---------------- pairing (phone = client, PC shows the code) ---------------- */

    public static final class Paired {
        public String peerId, peerName, fp;
        public byte[] key;
        /** PC's RFCOMM channel (hint for when SDP lookup fails), 0 = unknown. */
        public int ch;
    }

    public static Paired clientPair(InputStream in, OutputStream out, String myId, String myName, String code) throws IOException {
        KeyPair kp = ecKeyPair();
        byte[] pubC = kp.getPublic().getEncoded();
        byte[] nc = random(16);
        JSONObject h = new JSONObject();
        try {
            h.put("t", "hello"); h.put("v", VERSION); h.put("mode", "pair");
            h.put("id", myId); h.put("name", myName); h.put("nc", b64(nc)); h.put("pub", b64(pubC));
        } catch (org.json.JSONException e) { throw new ProtoException("json"); }
        writeJson(out, h);
        JSONObject r = readJson(in);
        if (!"pair".equals(r.optString("t"))) throw new ProtoException("proto");
        String sid = r.optString("id");
        byte[] ns = unb64(r.optString("ns"));
        byte[] pubS = unb64(r.optString("pub"));
        byte[] z = ecdh(kp, pubS);
        byte[] salt = cat(nc, ns);
        byte[] kc = hkdf(z, salt, "BlueDrop confirm v1", 32);
        JSONObject c = new JSONObject();
        try {
            c.put("t", "confirm");
            c.put("mac", b64(hmac(kc, pack("C", u(code), pubC, pubS, u(myId), u(sid)))));
        } catch (org.json.JSONException e) { throw new ProtoException("json"); }
        writeJson(out, c);
        JSONObject ok = readJson(in);
        if (!"ok".equals(ok.optString("t"))) throw new ProtoException("proto");
        if (!same(unb64(ok.optString("mac")), hmac(kc, pack("S", u(code), pubC, pubS, u(myId), u(sid)))))
            throw new ProtoException("auth");
        Paired p = new Paired();
        p.peerId = sid;
        p.peerName = r.optString("name", "PC");
        p.ch = r.optInt("ch", 0);
        p.key = hkdf(z, salt, "BlueDrop pair v1", 32);
        p.fp = fingerprint(p.key);
        return p;
    }

    /* ---------------- session ---------------- */

    public interface KeyLookup {
        /** Pair key for a device id, or null if the device is not trusted. */
        byte[] keyFor(String peerId);
    }

    /** Encrypted channel after the handshake. */
    public static final class Channel {
        final InputStream in;
        final OutputStream out;
        private final byte[] kOut, kIn;
        private long nOut, nIn;
        public final String peerId, peerName;
        /** Peer's RFCOMM channel from its handshake (PC only), 0 = unknown. */
        public int peerCh;

        Channel(InputStream in, OutputStream out, byte[] kOut, byte[] kIn, String peerId, String peerName) {
            this.in = in instanceof DataInputStream ? in : new DataInputStream(in);
            this.out = out; this.kOut = kOut; this.kIn = kIn; this.peerId = peerId; this.peerName = peerName;
        }

        private static byte[] nonce(long n) {
            byte[] b = new byte[12];
            for (int i = 0; i < 8; i++) b[11 - i] = (byte) (n >>> (8 * i));
            return b;
        }

        private synchronized void sendRaw(byte type, byte[] data, int off, int len) throws IOException {
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kOut, "AES"), new GCMParameterSpec(128, nonce(nOut++)));
                byte[] pt = new byte[len + 1];
                pt[0] = type;
                System.arraycopy(data, off, pt, 1, len);
                writeFrame(out, c.doFinal(pt));
            } catch (IOException e) { throw e; } catch (Exception e) { throw new ProtoException("crypto"); }
        }

        public void send(JSONObject o) throws IOException {
            byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
            sendRaw(T_CTL, b, 0, b.length);
        }

        public void send(String... kv) throws IOException {
            JSONObject o = new JSONObject();
            try { for (int i = 0; i + 1 < kv.length; i += 2) o.put(kv[i], kv[i + 1]); } catch (org.json.JSONException e) { throw new ProtoException("json"); }
            send(o);
        }

        public void sendData(byte[] b, int off, int len) throws IOException { sendRaw(T_DATA, b, off, len); }

        /** Next message: ctl != null for a control message, else data holds file bytes. */
        public Msg recv() throws IOException {
            byte[] f = readFrame(in);
            byte[] p;
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kIn, "AES"), new GCMParameterSpec(128, nonce(nIn++)));
                p = c.doFinal(f);
            } catch (Exception e) { throw new ProtoException("crypto"); }
            if (p.length < 1) throw new ProtoException("frame");
            Msg m = new Msg();
            if (p[0] == T_CTL) {
                try { m.ctl = new JSONObject(new String(p, 1, p.length - 1, StandardCharsets.UTF_8)); }
                catch (org.json.JSONException e) { throw new ProtoException("json"); }
                if ("cancel".equals(m.ctl.optString("t"))) throw new ProtoException("cancel");
            } else if (p[0] == T_DATA) {
                m.data = new byte[p.length - 1];
                System.arraycopy(p, 1, m.data, 0, m.data.length);
            } else throw new ProtoException("frame");
            return m;
        }

        public JSONObject recvCtl(String expect) throws IOException {
            Msg m = recv();
            if (m.ctl == null) throw new ProtoException("proto");
            if (expect != null && !expect.equals(m.ctl.optString("t"))) {
                String t = m.ctl.optString("t");
                if ("no".equals(t) || "bad".equals(t)) throw new ProtoException(m.ctl.optString("why", t));
                throw new ProtoException("proto");
            }
            return m.ctl;
        }
    }

    public static final class Msg {
        public JSONObject ctl;
        public byte[] data;
    }

    private static Channel keys(InputStream in, OutputStream out, byte[] k, byte[] nc, byte[] ns, boolean client, String peerId, String peerName) {
        byte[] okm = hkdf(k, cat(nc, ns), "BlueDrop session v1", 64);
        byte[] cs = new byte[32], sc = new byte[32];
        System.arraycopy(okm, 0, cs, 0, 32);
        System.arraycopy(okm, 32, sc, 0, 32);
        return client ? new Channel(in, out, cs, sc, peerId, peerName) : new Channel(in, out, sc, cs, peerId, peerName);
    }

    /** Opens an encrypted session to a trusted device (this side sends). */
    public static Channel clientSession(InputStream in, OutputStream out, String myId, String myName, String peerId, byte[] key) throws IOException {
        byte[] nc = random(16);
        JSONObject h = new JSONObject();
        try {
            h.put("t", "hello"); h.put("v", VERSION); h.put("mode", "session");
            h.put("id", myId); h.put("name", myName); h.put("nc", b64(nc));
        } catch (org.json.JSONException e) { throw new ProtoException("json"); }
        writeJson(out, h);
        JSONObject r = readJson(in);
        if (!"chal".equals(r.optString("t"))) throw new ProtoException("proto");
        if (!peerId.equals(r.optString("id"))) throw new ProtoException("auth");
        byte[] ns = unb64(r.optString("ns"));
        if (!same(unb64(r.optString("mac")), hmac(key, pack("S1", nc, ns, u(myId), u(peerId))))) throw new ProtoException("auth");
        JSONObject a = new JSONObject();
        try { a.put("t", "auth"); a.put("mac", b64(hmac(key, pack("C1", nc, ns, u(myId), u(peerId))))); }
        catch (org.json.JSONException e) { throw new ProtoException("json"); }
        writeJson(out, a);
        Channel ch = keys(in, out, key, nc, ns, true, peerId, r.optString("name", ""));
        ch.peerCh = r.optInt("ch", 0);
        ch.recvCtl("ready");
        return ch;
    }

    /** Accepts a connection on this side's server. Pairing is not offered here (the phone pairs as a client). */
    public static Channel serverAccept(InputStream in, OutputStream out, String myId, String myName, KeyLookup trust) throws IOException {
        JSONObject h = readJson(in);
        if (!"hello".equals(h.optString("t"))) throw new ProtoException("proto");
        if (h.optInt("v", 0) != VERSION) { err(out, "version"); throw new ProtoException("version"); }
        String cid = h.optString("id");
        if (!"session".equals(h.optString("mode"))) { err(out, "nopair"); throw new ProtoException("nopair"); }
        byte[] key = cid.isEmpty() ? null : trust.keyFor(cid);
        if (key == null) { err(out, "unknown"); throw new ProtoException("unknown"); }
        byte[] nc = unb64(h.optString("nc"));
        byte[] ns = random(16);
        JSONObject c = new JSONObject();
        try {
            c.put("t", "chal"); c.put("id", myId); c.put("name", myName); c.put("ns", b64(ns));
            c.put("mac", b64(hmac(key, pack("S1", nc, ns, u(cid), u(myId)))));
        } catch (org.json.JSONException e) { throw new ProtoException("json"); }
        writeJson(out, c);
        JSONObject a = readJson(in);
        if (!"auth".equals(a.optString("t")) || !same(unb64(a.optString("mac")), hmac(key, pack("C1", nc, ns, u(cid), u(myId))))) {
            err(out, "auth");
            throw new ProtoException("auth");
        }
        Channel ch = keys(in, out, key, nc, ns, false, cid, h.optString("name", ""));
        ch.peerCh = h.optInt("ch", 0);
        ch.send("t", "ready");
        return ch;
    }

    static void err(OutputStream out, String code) {
        try { writeJson(out, new JSONObject().put("t", "err").put("code", code)); } catch (Exception ignored) { }
    }

    /* ---------------- files ---------------- */

    public interface Progress {
        /** Called often during a transfer. Return false to cancel. */
        boolean on(int index, int count, String name, long done, long size);
    }

    public interface Source {
        String name();
        long size();
        InputStream open() throws IOException;
    }

    public interface Sink {
        /** Where to write a received file. */
        OutputStream begin(String name, long size) throws IOException;
        /** ok=false: delete what was written. */
        void end(boolean ok) throws IOException;
    }

    /** Sender side: sends all files, then "bye". */
    public static void sendFiles(Channel ch, java.util.List<? extends Source> files, Progress p) throws IOException {
        long total = 0;
        for (Source s : files) total += Math.max(0, s.size());
        JSONObject head = new JSONObject();
        try { head.put("t", "files"); head.put("count", files.size()); head.put("total", total); }
        catch (org.json.JSONException e) { throw new ProtoException("json"); }
        ch.send(head);
        byte[] buf = new byte[CHUNK];
        for (int i = 0; i < files.size(); i++) {
            Source s = files.get(i);
            JSONObject f = new JSONObject();
            try { f.put("t", "file"); f.put("name", s.name()); f.put("size", s.size()); f.put("n", i + 1); f.put("of", files.size()); }
            catch (org.json.JSONException e) { throw new ProtoException("json"); }
            ch.send(f);
            ch.recvCtl("go");
            long done = 0;
            try (InputStream is = s.open()) {
                int r;
                while ((r = is.read(buf)) > 0) {
                    if (done + r > s.size()) throw new ProtoException("size");
                    ch.sendData(buf, 0, r);
                    done += r;
                    if (p != null && !p.on(i, files.size(), s.name(), done, s.size())) {
                        try { ch.send("t", "cancel"); } catch (IOException ignored) { }
                        throw new ProtoException("cancel");
                    }
                }
            }
            if (done != s.size()) throw new ProtoException("size");
            ch.send("t", "end");
            ch.recvCtl("got");
        }
        ch.send("t", "bye");
    }

    /** Receiver side: receives files until "bye". Returns the number of files received. */
    public static int receiveFiles(Channel ch, Sink sink, Progress p) throws IOException {
        JSONObject head = ch.recvCtl(null);
        String t = head.optString("t");
        if ("bye".equals(t)) return 0; // connection check only
        if (!"files".equals(t)) throw new ProtoException("proto");
        int got = 0;
        while (true) {
            JSONObject f = ch.recvCtl(null);
            t = f.optString("t");
            if ("bye".equals(t)) return got;
            if (!"file".equals(t)) throw new ProtoException("proto");
            String name = safeName(f.optString("name"));
            long size = f.optLong("size");
            int n = f.optInt("n", got + 1), of = f.optInt("of", 1);
            if (size < 0 || size > MAX_FILE) { ch.send("t", "no", "why", "toobig"); throw new ProtoException("toobig"); }
            OutputStream os;
            try { os = sink.begin(name, size); }
            catch (IOException e) { ch.send("t", "no", "why", "disk"); throw new ProtoException("disk"); }
            boolean ok = false;
            try {
                ch.send("t", "go");
                long done = 0;
                while (true) {
                    Msg m = ch.recv();
                    if (m.data != null) {
                        done += m.data.length;
                        if (done > size) throw new ProtoException("size");
                        os.write(m.data);
                        if (p != null && !p.on(n - 1, of, name, done, size)) {
                            try { ch.send("t", "cancel"); } catch (IOException ignored) { }
                            throw new ProtoException("cancel");
                        }
                    } else if ("end".equals(m.ctl.optString("t"))) {
                        if (done != size) throw new ProtoException("size");
                        break;
                    } else throw new ProtoException("proto");
                }
                os.flush();
                ok = true;
            } finally {
                try { os.close(); } catch (IOException ignored) { }
                sink.end(ok);
            }
            ch.send("t", "got");
            got++;
        }
    }

    /** File name without folders or characters Windows/Android refuse. */
    public static String safeName(String n) {
        if (n == null) n = "";
        int k = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (k >= 0) n = n.substring(k + 1);
        StringBuilder s = new StringBuilder();
        for (char c : n.toCharArray()) s.append(c < 32 || "<>:\"|?*".indexOf(c) >= 0 ? '_' : c);
        String r = s.toString().trim();
        while (r.startsWith(".")) r = r.substring(1);
        if (r.length() > 150) {
            int dot = r.lastIndexOf('.');
            String ext = dot > 0 && r.length() - dot <= 10 ? r.substring(dot) : "";
            r = r.substring(0, 150 - ext.length()) + ext;
        }
        return r.isEmpty() ? "file" : r;
    }
}
