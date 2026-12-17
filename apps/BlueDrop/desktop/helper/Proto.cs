// BlueDrop protocol v1 — the same as Proto.java on the phone. See that file for the description.
using System;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace BlueDrop;

public sealed class ProtoException : IOException
{
    public string Code { get; }
    public int Left { get; }
    public ProtoException(string code, int left = -1) : base(code) { Code = code; Left = left; }
}

public static class Proto
{
    public static readonly Guid Service = new("f6c85c48-9a01-44b9-b579-eb4f8834fbf6");
    /// <summary>RFCOMM channel our server listens on; sent to the phone as a hint for when SDP lookup fails.</summary>
    public static volatile int MyChannel;
    public const int Version = 1;
    public const int MaxFrame = 256 * 1024;
    public const int Chunk = 48 * 1024;
    public const long MaxFile = 2L * 1024 * 1024 * 1024;
    const byte TCtl = 1, TData = 2;

    /* ---------------- framing ---------------- */

    public static void WriteFrame(Stream s, byte[] body)
    {
        var h = new byte[4 + body.Length];
        h[0] = (byte)(body.Length >> 24); h[1] = (byte)(body.Length >> 16); h[2] = (byte)(body.Length >> 8); h[3] = (byte)body.Length;
        Buffer.BlockCopy(body, 0, h, 4, body.Length);
        s.Write(h, 0, h.Length);
        s.Flush();
    }

    static void ReadExact(Stream s, byte[] b)
    {
        int got = 0;
        while (got < b.Length)
        {
            int r = s.Read(b, got, b.Length - got);
            if (r <= 0) throw new ProtoException("closed");
            got += r;
        }
    }

    public static byte[] ReadFrame(Stream s)
    {
        var h = new byte[4];
        ReadExact(s, h);
        int n = (h[0] << 24) | (h[1] << 16) | (h[2] << 8) | h[3];
        if (n < 0 || n > MaxFrame) throw new ProtoException("frame");
        var b = new byte[n];
        ReadExact(s, b);
        return b;
    }

    public static void WriteJson(Stream s, JsonObject o) => WriteFrame(s, Encoding.UTF8.GetBytes(o.ToJsonString()));

    public static JsonObject ReadJson(Stream s)
    {
        JsonObject? o;
        try { o = JsonNode.Parse(Encoding.UTF8.GetString(ReadFrame(s))) as JsonObject; }
        catch (System.Text.Json.JsonException) { throw new ProtoException("json"); }
        if (o == null) throw new ProtoException("json");
        if (Str(o, "t") == "err") throw new ProtoException(Str(o, "code", "err"), Int(o, "left", -1));
        return o;
    }

    public static string Str(JsonObject o, string k, string d = "")
    {
        try { return o[k] is JsonValue v && v.TryGetValue<string>(out var s) ? s : d; } catch { return d; }
    }

    public static long Long(JsonObject o, string k, long d = 0)
    {
        try
        {
            if (o[k] is JsonValue v)
            {
                if (v.TryGetValue<long>(out var l)) return l;
                if (v.TryGetValue<double>(out var x)) return (long)x;
                if (v.TryGetValue<string>(out var s) && long.TryParse(s, out var p)) return p;
            }
        }
        catch { }
        return d;
    }

    public static int Int(JsonObject o, string k, int d = 0) => (int)Long(o, k, d);

    /* ---------------- crypto ---------------- */

    public static byte[] Random(int n) => RandomNumberGenerator.GetBytes(n);
    public static string NewId() => Hex(Random(8));
    public static string Hex(byte[] b) => Convert.ToHexString(b).ToLowerInvariant();
    static string B64(byte[] b) => Convert.ToBase64String(b);
    static byte[] Unb64(string s)
    {
        try { return Convert.FromBase64String(s); } catch (FormatException) { throw new ProtoException("b64"); }
    }
    static byte[] U(string s) => Encoding.UTF8.GetBytes(s);
    static byte[] Cat(byte[] a, byte[] b) { var r = new byte[a.Length + b.Length]; a.CopyTo(r, 0); b.CopyTo(r, a.Length); return r; }
    static byte[] Hmac(byte[] key, byte[] data) => HMACSHA256.HashData(key, data);
    static byte[] Hkdf(byte[] ikm, byte[] salt, string info, int len) => HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, len, salt, U(info));
    static bool Same(byte[] a, byte[] b) => CryptographicOperations.FixedTimeEquals(a, b);

    static byte[] Pack(string label, params byte[][] parts)
    {
        var ms = new MemoryStream();
        void W(byte[] p) { ms.WriteByte((byte)(p.Length >> 24)); ms.WriteByte((byte)(p.Length >> 16)); ms.WriteByte((byte)(p.Length >> 8)); ms.WriteByte((byte)p.Length); ms.Write(p, 0, p.Length); }
        W(U(label));
        foreach (var p in parts) W(p);
        return ms.ToArray();
    }

    public static string Fingerprint(byte[] key)
    {
        var h = Convert.ToHexString(SHA256.HashData(Cat(U("BlueDrop fp"), key)))[..16];
        return $"{h[..4]} {h[4..8]} {h[8..12]} {h[12..16]}";
    }

    /// <summary>SHA-256 of the raw ECDH secret (Java: sha256(KeyAgreement.generateSecret())).</summary>
    static byte[] Ecdh(ECDiffieHellman mine, byte[] peerSpki)
    {
        try
        {
            using var peer = ECDiffieHellman.Create();
            peer.ImportSubjectPublicKeyInfo(peerSpki, out _);
            if (peer.KeySize != 256) throw new ProtoException("key");
            return mine.DeriveKeyFromHash(peer.PublicKey, HashAlgorithmName.SHA256);
        }
        catch (ProtoException) { throw; }
        catch (Exception) { throw new ProtoException("key"); }
    }

    /* ---------------- pairing (PC = server, shows the code) ---------------- */

    public interface IPairWindow
    {
        /// <summary>Current code, or null when no device may be added now.</summary>
        string? Code { get; }
        /// <summary>A wrong code was typed. Returns attempts left (0 = code is burnt).</summary>
        int Wrong();
    }

    public sealed class Paired { public string PeerId = "", PeerName = "", Fp = ""; public byte[] Key = Array.Empty<byte>(); }

    /* ---------------- session ---------------- */

    public sealed class Msg { public JsonObject? Ctl; public byte[]? Data; }

    public sealed class Channel
    {
        readonly Stream s;
        readonly byte[] kOut, kIn;
        long nOut, nIn;
        readonly object wlock = new();
        public string PeerId { get; }
        public string PeerName { get; }

        internal Channel(Stream s, byte[] kOut, byte[] kIn, string peerId, string peerName)
        { this.s = s; this.kOut = kOut; this.kIn = kIn; PeerId = peerId; PeerName = peerName; }

        static byte[] Nonce(long n) { var b = new byte[12]; for (int i = 0; i < 8; i++) b[11 - i] = (byte)(n >> (8 * i)); return b; }

        void SendRaw(byte type, byte[] data, int off, int len)
        {
            lock (wlock)
            {
                var pt = new byte[len + 1];
                pt[0] = type;
                Buffer.BlockCopy(data, off, pt, 1, len);
                var ct = new byte[pt.Length + 16];
                using (var g = new AesGcm(kOut, 16))
                    g.Encrypt(Nonce(nOut++), pt, ct.AsSpan(0, pt.Length), ct.AsSpan(pt.Length, 16));
                WriteFrame(s, ct);
            }
        }

        public void Send(JsonObject o) { var b = U(o.ToJsonString()); SendRaw(TCtl, b, 0, b.Length); }
        public void Send(params string[] kv)
        {
            var o = new JsonObject();
            for (int i = 0; i + 1 < kv.Length; i += 2) o[kv[i]] = kv[i + 1];
            Send(o);
        }
        public void SendData(byte[] b, int off, int len) => SendRaw(TData, b, off, len);

        public Msg Recv()
        {
            var f = ReadFrame(s);
            if (f.Length < 17) throw new ProtoException("frame");
            var pt = new byte[f.Length - 16];
            try
            {
                using var g = new AesGcm(kIn, 16);
                g.Decrypt(Nonce(nIn++), f.AsSpan(0, pt.Length), f.AsSpan(pt.Length, 16), pt);
            }
            catch (CryptographicException) { throw new ProtoException("crypto"); }
            var m = new Msg();
            if (pt[0] == TCtl)
            {
                try { m.Ctl = JsonNode.Parse(Encoding.UTF8.GetString(pt, 1, pt.Length - 1)) as JsonObject; }
                catch (System.Text.Json.JsonException) { throw new ProtoException("json"); }
                if (m.Ctl == null) throw new ProtoException("json");
                if (Str(m.Ctl, "t") == "cancel") throw new ProtoException("cancel");
            }
            else if (pt[0] == TData) m.Data = pt[1..];
            else throw new ProtoException("frame");
            return m;
        }

        public JsonObject RecvCtl(string? expect)
        {
            var m = Recv();
            if (m.Ctl == null) throw new ProtoException("proto");
            var t = Str(m.Ctl, "t");
            if (expect != null && t != expect)
            {
                if (t == "no" || t == "bad") throw new ProtoException(Str(m.Ctl, "why", t));
                throw new ProtoException("proto");
            }
            return m.Ctl;
        }
    }

    static Channel Keys(Stream s, byte[] k, byte[] nc, byte[] ns, bool client, string peerId, string peerName)
    {
        var okm = Hkdf(k, Cat(nc, ns), "BlueDrop session v1", 64);
        var cs = okm[..32]; var sc = okm[32..];
        return client ? new Channel(s, cs, sc, peerId, peerName) : new Channel(s, sc, cs, peerId, peerName);
    }

    static void Err(Stream s, string code, int left = -1)
    {
        try
        {
            var o = new JsonObject { ["t"] = "err", ["code"] = code };
            if (left >= 0) o["left"] = left;
            WriteJson(s, o);
        }
        catch { }
    }

    /// <summary>Result of accepting a connection: either a finished pairing or an open session.</summary>
    public sealed class Accepted { public Paired? Pair; public Channel? Session; }

    /// <summary>
    /// Server side (PC). mode "pair": checks the code from the pair window, returns Pair.
    /// mode "session": only for trusted ids (keyFor != null), returns Session.
    /// </summary>
    public static Accepted ServerAccept(Stream s, string myId, string myName, Func<string, byte[]?> keyFor, IPairWindow? pw)
    {
        var h = ReadJson(s);
        if (Str(h, "t") != "hello") throw new ProtoException("proto");
        if (Int(h, "v") != Version) { Err(s, "version"); throw new ProtoException("version"); }
        var cid = Str(h, "id");
        if (cid.Length == 0 || cid.Length > 64) { Err(s, "proto"); throw new ProtoException("proto"); }
        var nc = Unb64(Str(h, "nc"));
        if (nc.Length != 16) { Err(s, "proto"); throw new ProtoException("proto"); }
        var mode = Str(h, "mode");

        if (mode == "pair")
        {
            var code = pw?.Code;
            if (code == null) { Err(s, "nopair"); throw new ProtoException("nopair"); }
            var pubC = Unb64(Str(h, "pub"));
            using var ec = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
            var pubS = ec.ExportSubjectPublicKeyInfo();
            var z = Ecdh(ec, pubC);
            var ns = Random(16);
            WriteJson(s, new JsonObject { ["t"] = "pair", ["id"] = myId, ["name"] = myName, ["ns"] = B64(ns), ["pub"] = B64(pubS), ["ch"] = MyChannel });
            var salt = Cat(nc, ns);
            var kc = Hkdf(z, salt, "BlueDrop confirm v1", 32);
            var c = ReadJson(s);
            if (Str(c, "t") != "confirm") throw new ProtoException("proto");
            var mac = Unb64(Str(c, "mac"));
            if (!Same(mac, Hmac(kc, Pack("C", U(code), pubC, pubS, U(cid), U(myId)))))
            {
                int left = pw!.Wrong();
                Err(s, left > 0 ? "badcode" : "locked", left);
                throw new ProtoException(left > 0 ? "badcode" : "locked", left);
            }
            WriteJson(s, new JsonObject { ["t"] = "ok", ["mac"] = B64(Hmac(kc, Pack("S", U(code), pubC, pubS, U(cid), U(myId)))) });
            var key = Hkdf(z, salt, "BlueDrop pair v1", 32);
            return new Accepted { Pair = new Paired { PeerId = cid, PeerName = Str(h, "name", "Phone"), Key = key, Fp = Fingerprint(key) } };
        }

        if (mode != "session") { Err(s, "proto"); throw new ProtoException("proto"); }
        var k = keyFor(cid);
        if (k == null) { Err(s, "unknown"); throw new ProtoException("unknown"); }
        var ns2 = Random(16);
        WriteJson(s, new JsonObject
        {
            ["t"] = "chal", ["id"] = myId, ["name"] = myName, ["ns"] = B64(ns2), ["ch"] = MyChannel,
            ["mac"] = B64(Hmac(k, Pack("S1", nc, ns2, U(cid), U(myId))))
        });
        var a = ReadJson(s);
        if (Str(a, "t") != "auth" || !Same(Unb64(Str(a, "mac")), Hmac(k, Pack("C1", nc, ns2, U(cid), U(myId)))))
        { Err(s, "auth"); throw new ProtoException("auth"); }
        var ch = Keys(s, k, nc, ns2, false, cid, Str(h, "name"));
        ch.Send("t", "ready");
        return new Accepted { Session = ch };
    }

    /// <summary>Client side (PC sends to the phone).</summary>
    public static Channel ClientSession(Stream s, string myId, string myName, string peerId, byte[] key)
    {
        var nc = Random(16);
        WriteJson(s, new JsonObject { ["t"] = "hello", ["v"] = Version, ["mode"] = "session", ["id"] = myId, ["name"] = myName, ["nc"] = B64(nc), ["ch"] = MyChannel });
        var r = ReadJson(s);
        if (Str(r, "t") != "chal") throw new ProtoException("proto");
        if (Str(r, "id") != peerId) throw new ProtoException("auth");
        var ns = Unb64(Str(r, "ns"));
        if (!Same(Unb64(Str(r, "mac")), Hmac(key, Pack("S1", nc, ns, U(myId), U(peerId))))) throw new ProtoException("auth");
        WriteJson(s, new JsonObject { ["t"] = "auth", ["mac"] = B64(Hmac(key, Pack("C1", nc, ns, U(myId), U(peerId)))) });
        var ch = Keys(s, key, nc, ns, true, peerId, Str(r, "name"));
        ch.RecvCtl("ready");
        return ch;
    }

    /* ---------------- files ---------------- */

    public delegate bool Progress(int index, int count, string name, long done, long size);

    public static void SendFiles(Channel ch, IList<string> paths, Progress? p)
    {
        long total = 0;
        foreach (var f in paths) total += new FileInfo(f).Length;
        ch.Send(new JsonObject { ["t"] = "files", ["count"] = paths.Count, ["total"] = total });
        var buf = new byte[Chunk];
        for (int i = 0; i < paths.Count; i++)
        {
            var fi = new FileInfo(paths[i]);
            long size = fi.Length;
            ch.Send(new JsonObject { ["t"] = "file", ["name"] = fi.Name, ["size"] = size, ["n"] = i + 1, ["of"] = paths.Count });
            ch.RecvCtl("go");
            long done = 0;
            using (var fs = new FileStream(fi.FullName, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            {
                int r;
                while ((r = fs.Read(buf, 0, buf.Length)) > 0)
                {
                    if (done + r > size) throw new ProtoException("size");
                    ch.SendData(buf, 0, r);
                    done += r;
                    if (p != null && !p(i, paths.Count, fi.Name, done, size))
                    {
                        try { ch.Send("t", "cancel"); } catch { }
                        throw new ProtoException("cancel");
                    }
                }
            }
            if (done != size) throw new ProtoException("size");
            ch.Send("t", "end");
            ch.RecvCtl("got");
        }
        ch.Send("t", "bye");
    }

    public interface ISink
    {
        Stream Begin(string name, long size);
        void End(bool ok);
    }

    public static int ReceiveFiles(Channel ch, ISink sink, Progress? p)
    {
        var head = ch.RecvCtl(null);
        var t = Str(head, "t");
        if (t == "bye") return 0;
        if (t != "files") throw new ProtoException("proto");
        int got = 0;
        while (true)
        {
            var f = ch.RecvCtl(null);
            t = Str(f, "t");
            if (t == "bye") return got;
            if (t != "file") throw new ProtoException("proto");
            var name = SafeName(Str(f, "name"));
            long size = Long(f, "size");
            int n = Int(f, "n", got + 1), of = Int(f, "of", 1);
            if (size < 0 || size > MaxFile) { ch.Send("t", "no", "why", "toobig"); throw new ProtoException("toobig"); }
            Stream os;
            try { os = sink.Begin(name, size); }
            catch (Exception) { ch.Send("t", "no", "why", "disk"); throw new ProtoException("disk"); }
            bool ok = false;
            try
            {
                ch.Send("t", "go");
                long done = 0;
                while (true)
                {
                    var m = ch.Recv();
                    if (m.Data != null)
                    {
                        done += m.Data.Length;
                        if (done > size) throw new ProtoException("size");
                        os.Write(m.Data, 0, m.Data.Length);
                        if (p != null && !p(n - 1, of, name, done, size))
                        {
                            try { ch.Send("t", "cancel"); } catch { }
                            throw new ProtoException("cancel");
                        }
                    }
                    else if (Str(m.Ctl!, "t") == "end")
                    {
                        if (done != size) throw new ProtoException("size");
                        break;
                    }
                    else throw new ProtoException("proto");
                }
                os.Flush();
                ok = true;
            }
            finally
            {
                try { os.Dispose(); } catch { }
                sink.End(ok);
            }
            ch.Send("t", "got");
            got++;
        }
    }

    public static string SafeName(string n)
    {
        n ??= "";
        int k = Math.Max(n.LastIndexOf('/'), n.LastIndexOf('\\'));
        if (k >= 0) n = n[(k + 1)..];
        var sb = new StringBuilder();
        foreach (var c in n) sb.Append(c < 32 || "<>:\"|?*".IndexOf(c) >= 0 ? '_' : c);
        var r = sb.ToString().Trim().TrimStart('.');
        if (r.Length > 150)
        {
            int dot = r.LastIndexOf('.');
            var ext = dot > 0 && r.Length - dot <= 10 ? r[dot..] : "";
            r = r[..(150 - ext.Length)] + ext;
        }
        // names Windows reserves
        var stem = Path.GetFileNameWithoutExtension(r).ToUpperInvariant();
        if (stem is "CON" or "PRN" or "AUX" or "NUL" || (stem.Length == 4 && (stem.StartsWith("COM") || stem.StartsWith("LPT")) && char.IsDigit(stem[3]))) r = "_" + r;
        r = r.TrimEnd('.', ' ');
        return r.Length == 0 ? "file" : r;
    }
}
