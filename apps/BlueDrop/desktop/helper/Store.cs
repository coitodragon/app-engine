// What the PC keeps: own id, trusted phones (pair keys protected by Windows DPAPI), main phone, recent files.
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json.Nodes;

namespace BlueDrop;

public sealed class Store
{
    readonly string file;
    JsonObject o;
    readonly object l = new();
    const int MaxRecent = 60;

    public Store(string dir)
    {
        Directory.CreateDirectory(dir);
        file = Path.Combine(dir, "bluedrop.json");
        try { o = JsonNode.Parse(File.ReadAllText(file)) as JsonObject ?? new JsonObject(); } catch { o = new JsonObject(); }
        if (Proto.Str(o, "id").Length == 0) { o["id"] = Proto.NewId(); Save(); }
        if (o["devices"] is not JsonArray) o["devices"] = new JsonArray();
        if (o["recent"] is not JsonArray) o["recent"] = new JsonArray();
    }

    void Save()
    {
        var tmp = file + ".tmp";
        File.WriteAllText(tmp, o.ToJsonString());
        File.Move(tmp, file, true);
    }

    public string MyId { get { lock (l) return Proto.Str(o, "id"); } }
    JsonArray Devs => (JsonArray)o["devices"]!;
    JsonArray Rec => (JsonArray)o["recent"]!;

    public string Target
    {
        get
        {
            lock (l)
            {
                var t = Proto.Str(o, "target");
                foreach (var d in Devs) if (d is JsonObject x && Proto.Str(x, "id") == t) return t;
                return Devs.Count > 0 && Devs[0] is JsonObject f ? Proto.Str(f, "id") : "";
            }
        }
        set { lock (l) { o["target"] = value; Save(); } }
    }

    public JsonObject? Device(string id)
    {
        lock (l) { foreach (var d in Devs) if (d is JsonObject x && Proto.Str(x, "id") == id) return x; return null; }
    }

    public byte[]? Key(string id)
    {
        lock (l)
        {
            var d = Device(id);
            if (d == null) return null;
            try { return Unprotect(Convert.FromBase64String(Proto.Str(d, "k"))); } catch { return null; }
        }
    }

    public void SaveDevice(Proto.Paired p, string addr)
    {
        lock (l)
        {
            for (int i = Devs.Count - 1; i >= 0; i--) if (Devs[i] is JsonObject x && Proto.Str(x, "id") == p.PeerId) Devs.RemoveAt(i);
            long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            Devs.Add(new JsonObject
            {
                ["id"] = p.PeerId, ["name"] = p.PeerName, ["addr"] = addr, ["fp"] = p.Fp,
                ["k"] = Convert.ToBase64String(Protect(p.Key)), ["added"] = now, ["last"] = now
            });
            o["target"] = p.PeerId;
            Save();
        }
    }

    public void Touch(string id, string? addr)
    {
        lock (l)
        {
            var d = Device(id);
            if (d == null) return;
            d["last"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (!string.IsNullOrEmpty(addr) && addr != "00:00:00:00:00:00") d["addr"] = addr;
            Save();
        }
    }

    public void Forget(string id)
    {
        lock (l)
        {
            for (int i = Devs.Count - 1; i >= 0; i--) if (Devs[i] is JsonObject x && Proto.Str(x, "id") == id) Devs.RemoveAt(i);
            Save();
        }
    }

    public void AddRecent(string dir, string name, long size, string peer, string path)
    {
        lock (l)
        {
            Rec.Insert(0, new JsonObject
            {
                ["dir"] = dir, ["name"] = name, ["size"] = size, ["peer"] = peer, ["path"] = path,
                ["time"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            });
            while (Rec.Count > MaxRecent) Rec.RemoveAt(Rec.Count - 1);
            Save();
        }
    }

    public void ClearRecent() { lock (l) { Rec.Clear(); Save(); } }

    public string? RecentPath(int i)
    {
        lock (l) { return i >= 0 && i < Rec.Count && Rec[i] is JsonObject x ? Proto.Str(x, "path") : null; }
    }

    /// <summary>Devices without keys, and recent files, for the page.</summary>
    public (JsonArray devices, JsonArray recent) Public()
    {
        lock (l)
        {
            var d = new JsonArray();
            foreach (var n in Devs)
                if (n is JsonObject x)
                    d.Add(new JsonObject
                    {
                        ["id"] = Proto.Str(x, "id"), ["name"] = Proto.Str(x, "name"), ["addr"] = Proto.Str(x, "addr"),
                        ["fp"] = Proto.Str(x, "fp"), ["added"] = Proto.Long(x, "added"), ["last"] = Proto.Long(x, "last")
                    });
            return (d, (JsonArray)Rec.DeepClone());
        }
    }

    /* ---------- DPAPI (current Windows user) ---------- */
    [StructLayout(LayoutKind.Sequential)] struct BLOB { public int cbData; public IntPtr pbData; }
    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool CryptProtectData(ref BLOB i, string? d, IntPtr e, IntPtr r, IntPtr p, int f, ref BLOB o);
    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool CryptUnprotectData(ref BLOB i, IntPtr d, IntPtr e, IntPtr r, IntPtr p, int f, ref BLOB o);
    [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr p);
    const int UI_FORBIDDEN = 1;

    static byte[] Dpapi(byte[] data, bool protect)
    {
        var inp = new BLOB { cbData = data.Length, pbData = Marshal.AllocHGlobal(Math.Max(1, data.Length)) };
        var outp = new BLOB();
        try
        {
            Marshal.Copy(data, 0, inp.pbData, data.Length);
            bool ok = protect ? CryptProtectData(ref inp, "BlueDrop", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UI_FORBIDDEN, ref outp)
                              : CryptUnprotectData(ref inp, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UI_FORBIDDEN, ref outp);
            if (!ok) throw new IOException("dpapi");
            var r = new byte[outp.cbData];
            Marshal.Copy(outp.pbData, r, 0, r.Length);
            return r;
        }
        finally
        {
            Marshal.FreeHGlobal(inp.pbData);
            if (outp.pbData != IntPtr.Zero) LocalFree(outp.pbData);
        }
    }

    // Test runs off Windows keep keys as they are (marked "p:")
    static byte[] Protect(byte[] k) => OperatingSystem.IsWindows() ? Dpapi(k, true) : Encoding.ASCII.GetBytes("p:" + Convert.ToBase64String(k));
    static byte[] Unprotect(byte[] b) => OperatingSystem.IsWindows() ? Dpapi(b, false) : Convert.FromBase64String(Encoding.ASCII.GetString(b)[2..]);
}
