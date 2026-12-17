// BlueDrop helper for Windows: Bluetooth server + sending, talks to the Electron window through
// stdin/stdout, one JSON object per line. Commands: state, pairStart, pairStop, send, cancel, check,
// forget, setTarget, clearRecent, recentPath, quit. Events: state, progress, pair, check, done, received, error.
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading;

namespace BlueDrop;

static class Program
{
    static Store store = null!;
    static ITransport bt = null!;
    static string downloads = "";
    static readonly object outLock = new();
    static StreamWriter stdout = null!;
    static volatile bool listening, hasBt = true;
    static volatile string btError = "";
    static volatile JsonObject? busy;
    static volatile bool cancel;
    static volatile Stream? active;
    static readonly PairWindow pw = new();
    static readonly object jobLock = new();
    static readonly string myName = Environment.MachineName;

    sealed class PairWindow : Proto.IPairWindow
    {
        public string? code; public long until; public int left;
        public string? Code { get { lock (this) { if (code != null && Now() > until) { code = null; Emit("state"); } return code; } } }
        public int Wrong() { lock (this) { left--; if (left <= 0) code = null; } Emit("state"); return Math.Max(0, left); }
        public void Open()
        {
            lock (this)
            {
                code = System.Security.Cryptography.RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");
                until = Now() + 120_000; left = 5;
            }
        }
        public void Close() { lock (this) code = null; }
        public JsonNode? Json() { lock (this) return code != null && Now() <= until ? new JsonObject { ["code"] = code, ["until"] = until, ["left"] = left } : null; }
    }

    static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    static int Main(string[] args)
    {
        string data = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "BlueDrop");
        downloads = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "BlueDrop");
        for (int i = 0; i + 1 < args.Length; i++)
        {
            if (args[i] == "--data") data = args[++i];
            else if (args[i] == "--downloads") downloads = args[++i];
        }
        stdout = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true };
        store = new Store(data);
        var tcp = Environment.GetEnvironmentVariable("BLUEDROP_TCP_TEST");
        bt = string.IsNullOrEmpty(tcp) ? new BtTransport() : new TcpTransport(int.Parse(tcp));
        new Thread(ServerLoop) { IsBackground = true, Name = "server" }.Start();
        Emit("state");

        var stdin = new StreamReader(Console.OpenStandardInput(), new UTF8Encoding(false));
        string? line;
        while ((line = stdin.ReadLine()) != null)
        {
            JsonObject? c;
            try { c = JsonNode.Parse(line) as JsonObject; } catch { continue; }
            if (c == null) continue;
            try { if (!Command(c)) break; }
            catch (Exception e) { Emit(new JsonObject { ["t"] = "error", ["code"] = "io", ["msg"] = e.Message }); }
        }
        try { bt.StopListening(); } catch { }
        return 0;
    }

    static bool Command(JsonObject c)
    {
        switch (Proto.Str(c, "cmd"))
        {
            case "state": Emit("state"); break;
            case "pairStart": pw.Open(); Emit("state"); break;
            case "pairStop": pw.Close(); Emit("state"); break;
            case "send":
                var paths = (c["paths"] as JsonArray)?.Select(x => x?.GetValue<string>() ?? "").Where(p => p.Length > 0 && File.Exists(p)).ToList() ?? new List<string>();
                var peer = Proto.Str(c, "peer");
                if (paths.Count == 0) { Emit(new JsonObject { ["t"] = "error", ["code"] = "nofiles" }); break; }
                Job(() => Send(peer, paths));
                break;
            case "check": { var p = Proto.Str(c, "peer"); Job(() => Check(p)); break; }
            case "cancel": cancel = true; try { active?.Dispose(); } catch { } break;
            case "forget": store.Forget(Proto.Str(c, "id")); Emit("state"); break;
            case "setTarget": store.Target = Proto.Str(c, "id"); Emit("state"); break;
            case "clearRecent": store.ClearRecent(); Emit("state"); break;
            case "quit": return false;
        }
        return true;
    }

    static void Job(Action a) => new Thread(() => { lock (jobLock) { try { a(); } catch (Exception) { } } }) { IsBackground = true }.Start();

    /* ---------------- events ---------------- */

    static void Emit(JsonObject e)
    {
        lock (outLock) { try { stdout.WriteLine(e.ToJsonString()); } catch { } }
    }

    static void Emit(string t)
    {
        if (t != "state") { Emit(new JsonObject { ["t"] = t }); return; }
        var (devs, rec) = store.Public();
        Emit(new JsonObject
        {
            ["t"] = "state",
            ["state"] = new JsonObject
            {
                ["hasBt"] = hasBt, ["listening"] = listening, ["devices"] = devs, ["target"] = store.Target,
                ["recent"] = rec, ["pair"] = pw.Json(), ["btError"] = btError,
                ["adapter"] = (bt as BtTransport)?.Local ?? "", ["channel"] = (bt as BtTransport)?.Channel ?? 0, ["busy"] = busy?.DeepClone(), ["folder"] = downloads, ["myId"] = store.MyId
            }
        });
    }

    static long lastProgress;
    static void SetBusy(string dir, string stage, string peer, string name, int n, int of, long done, long size)
    {
        busy = new JsonObject { ["dir"] = dir, ["stage"] = stage, ["peer"] = peer, ["name"] = name, ["n"] = n, ["of"] = of, ["done"] = done, ["size"] = size };
        long now = Now();
        if (stage != "data" || done == 0 || done == size || now - lastProgress > 200)
        {
            lastProgress = now;
            Emit(new JsonObject { ["t"] = "progress", ["busy"] = busy.DeepClone() });
        }
    }

    static void ClearBusy() { busy = null; Emit("state"); }

    /* ---------------- server: phone -> PC ---------------- */

    static void ServerLoop()
    {
        while (true)
        {
            try
            {
                bt.Listen();
                Proto.MyChannel = (bt as BtTransport)?.Channel ?? 0;
                hasBt = true;
                btError = (bt as BtTransport)?.SdpError ?? "";
                listening = true;
                Emit("state");
                while (true)
                {
                    var (s, addr) = bt.Accept();
                    // one connection at a time is plenty for one owner
                    lock (jobLock) Handle(s, addr);
                }
            }
            catch (Exception ex)
            {
                btError = ex.Message;
                bool was = listening;
                listening = false;
                hasBt = false;
                try { bt.StopListening(); } catch { }
                if (was) Emit("state");
                Thread.Sleep(5000);
            }
        }
    }

    sealed class FileSink : Proto.ISink
    {
        public string peer = "";
        public string? cur, part;
        public long size;
        public string? lastPath;
        public Stream Begin(string name, long s)
        {
            Directory.CreateDirectory(downloads);
            cur = Unique(Path.Combine(downloads, name));
            part = cur + ".part";
            size = s;
            return new FileStream(part, FileMode.Create, FileAccess.Write, FileShare.None);
        }
        public void End(bool ok)
        {
            if (part == null || cur == null) return;
            try
            {
                if (ok)
                {
                    if (File.Exists(cur)) cur = Unique(cur, false);
                    File.Move(part, cur);
                    store.AddRecent("in", Path.GetFileName(cur), size, peer, cur);
                    lastPath = cur;
                    Emit(new JsonObject { ["t"] = "received", ["path"] = cur, ["name"] = Path.GetFileName(cur), ["peer"] = peer });
                }
                else File.Delete(part);
            }
            catch { }
            part = cur = null;
        }
    }

    static string Unique(string p, bool parts = true)
    {
        bool Taken(string q) => File.Exists(q) || (parts && File.Exists(q + ".part"));
        if (!Taken(p)) return p;
        var dir = Path.GetDirectoryName(p)!; var ext = Path.GetExtension(p); var stem = Path.GetFileNameWithoutExtension(p);
        for (int i = 2; ; i++)
        {
            var q = Path.Combine(dir, $"{stem} ({i}){ext}");
            if (!Taken(q)) return q;
        }
    }

    static void Handle(Stream s, string addr)
    {
        bool authed = false;
        string peerName = "";
        int got = 0;
        string? err = null;
        try
        {
            using (s)
            {
                var a = Proto.ServerAccept(s, store.MyId, myName, id => store.Key(id), pw);
                if (a.Pair != null)
                {
                    store.SaveDevice(a.Pair, addr);
                    pw.Close();
                    Emit(new JsonObject { ["t"] = "pair", ["ok"] = true, ["name"] = a.Pair.PeerName, ["fp"] = a.Pair.Fp });
                    Emit("state");
                    return;
                }
                var ch = a.Session!;
                authed = true;
                store.Touch(ch.PeerId, addr);
                peerName = Proto.Str(store.Device(ch.PeerId) ?? new JsonObject(), "name", ch.PeerName);
                active = s;
                cancel = false;
                var sink = new FileSink { peer = peerName };
                got = Proto.ReceiveFiles(ch, sink, (i, of, name, done, size) => { SetBusy("in", "data", peerName, name, i + 1, of, done, size); return !cancel; });
            }
        }
        catch (ProtoException e) { err = e.Code; if (e.Code == "badcode" || e.Code == "locked") Emit(new JsonObject { ["t"] = "pair", ["ok"] = false, ["code"] = e.Code, ["left"] = e.Left }); }
        catch (Exception) { err = "io"; }
        finally { active = null; if (busy != null) ClearBusy(); }
        if (authed && (err != null || got > 0))
            Emit(new JsonObject { ["t"] = "done", ["dir"] = "in", ["count"] = got, ["err"] = err ?? "", ["peer"] = peerName });
    }

    /* ---------------- client: PC -> phone ---------------- */

    static Stream Connect(string addr)
    {
        if (string.IsNullOrEmpty(addr) || addr == "00:00:00:00:00:00") throw new ProtoException("noaddr");
        ProtoException? last = null;
        for (int i = 0; i < 2; i++)
        {
            try { return bt.Connect(addr); }
            catch (ProtoException e) { last = e; if (cancel) throw new ProtoException("cancel"); Thread.Sleep(1200); }
        }
        throw last ?? new ProtoException("offline");
    }

    static (JsonObject dev, byte[] key) Peer(string id)
    {
        if (string.IsNullOrEmpty(id)) id = store.Target;
        var d = store.Device(id) ?? throw new ProtoException("nopeer");
        var k = store.Key(id) ?? throw new ProtoException("nokey");
        return (d, k);
    }

    static void Send(string peerId, List<string> paths)
    {
        int sent = 0; string? err = null; string pn = "";
        cancel = false;
        try
        {
            var (d, key) = Peer(peerId);
            pn = Proto.Str(d, "name");
            var id = Proto.Str(d, "id");
            SetBusy("out", "connect", pn, "", 0, paths.Count, 0, 0);
            using var s = Connect(Proto.Str(d, "addr"));
            active = s;
            var ch = Proto.ClientSession(s, store.MyId, myName, id, key);
            Proto.SendFiles(ch, paths, (i, of, name, done, size) => { SetBusy("out", "data", pn, name, i + 1, of, done, size); return !cancel; });
            sent = paths.Count;
            foreach (var p in paths) store.AddRecent("out", Path.GetFileName(p), new FileInfo(p).Length, pn, p);
            store.Touch(id, null);
        }
        catch (ProtoException e) { err = e.Code; }
        catch (Exception) { err = "io"; }
        finally { active = null; ClearBusy(); }
        Emit(new JsonObject { ["t"] = "done", ["dir"] = "out", ["count"] = sent, ["err"] = err ?? "", ["peer"] = pn });
    }

    static void Check(string peerId)
    {
        var r = new JsonObject { ["t"] = "check" };
        cancel = false;
        try
        {
            var (d, key) = Peer(peerId);
            SetBusy("check", "connect", Proto.Str(d, "name"), "", 0, 0, 0, 0);
            using var s = Connect(Proto.Str(d, "addr"));
            active = s;
            var ch = Proto.ClientSession(s, store.MyId, myName, Proto.Str(d, "id"), key);
            ch.Send("t", "bye");
            store.Touch(Proto.Str(d, "id"), null);
            r["ok"] = true; r["name"] = Proto.Str(d, "name");
        }
        catch (ProtoException e) { r["ok"] = false; r["code"] = e.Code; }
        catch (Exception) { r["ok"] = false; r["code"] = "io"; }
        finally { active = null; ClearBusy(); }
        Emit(r);
    }
}
