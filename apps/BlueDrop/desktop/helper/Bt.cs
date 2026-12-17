// Bluetooth RFCOMM for Windows through Winsock (AF_BTH), no extra libraries.
// Server: bind to any channel + register an SDP record with the BlueDrop service UUID, so the phone finds it.
// Client: connect by phone address + UUID (Windows looks up the channel through SDP).
// BLUEDROP_TCP_TEST=<port> swaps Bluetooth for TCP on 127.0.0.1 (tests on a PC without Bluetooth).
using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Threading;

namespace BlueDrop;

public interface ITransport
{
    /// <summary>Opens the server. Throws if Bluetooth is not available.</summary>
    void Listen();
    /// <summary>Blocks until a device connects. Returns the stream and the remote address.</summary>
    (Stream stream, string addr) Accept();
    Stream Connect(string addr);
    void StopListening();
}

/// <summary>Blocking socket handle as a Stream. Close() aborts a blocked Read/Write from another thread.</summary>
sealed class SockStream : Stream
{
    IntPtr h;
    public SockStream(IntPtr handle) { h = handle; }
    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => true;
    public override long Length => throw new NotSupportedException();
    public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
    public override void Flush() { }
    public override long Seek(long o, SeekOrigin s) => throw new NotSupportedException();
    public override void SetLength(long v) => throw new NotSupportedException();

    public override unsafe int Read(byte[] b, int off, int n)
    {
        if (h == IntPtr.Zero) throw new ProtoException("closed");
        if (n == 0) return 0;
        fixed (byte* p = &b[off])
        {
            int r = Win.recv(h, p, n, 0);
            if (r < 0) throw new ProtoException("closed");
            return r;
        }
    }

    public override unsafe void Write(byte[] b, int off, int n)
    {
        while (n > 0)
        {
            if (h == IntPtr.Zero) throw new ProtoException("closed");
            int r;
            fixed (byte* p = &b[off]) r = Win.send(h, p, Math.Min(n, 64 * 1024), 0);
            if (r <= 0) throw new ProtoException("closed");
            off += r; n -= r;
        }
    }

    protected override void Dispose(bool disposing)
    {
        var x = Interlocked.Exchange(ref h, IntPtr.Zero);
        if (x != IntPtr.Zero) { Win.shutdown(x, 2); Win.closesocket(x); }
        base.Dispose(disposing);
    }
}

static unsafe class Win
{
    public const ushort AF_BTH = 32;
    public const int SOCK_STREAM = 1, BTHPROTO_RFCOMM = 3, SOL_RFCOMM = 3, SO_BTH_AUTHENTICATE = unchecked((int)0x80000001), SO_BTH_ENCRYPT = 0x00000002;
    public const uint BT_PORT_ANY = 0xFFFFFFFF;
    public const int NS_BTH = 16, RNRSERVICE_REGISTER = 0, RNRSERVICE_DELETE = 2;
    public static readonly IntPtr INVALID = new(-1);

    [StructLayout(LayoutKind.Sequential, Pack = 1)]
    public struct SOCKADDR_BTH { public ushort addressFamily; public ulong btAddr; public Guid serviceClassId; public uint port; }

    [StructLayout(LayoutKind.Sequential)]
    public struct WSAData { public short wVersion, wHighVersion; [MarshalAs(UnmanagedType.ByValArray, SizeConst = 408)] public byte[] rest; }

    [StructLayout(LayoutKind.Sequential)]
    public struct SOCKET_ADDRESS { public IntPtr lpSockaddr; public int iSockaddrLength; }

    [StructLayout(LayoutKind.Sequential)]
    public struct CSADDR_INFO { public SOCKET_ADDRESS LocalAddr, RemoteAddr; public int iSocketType, iProtocol; }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    public struct WSAQUERYSET
    {
        public int dwSize;
        public IntPtr lpszServiceInstanceName;
        public IntPtr lpServiceClassId;
        public IntPtr lpVersion;
        public IntPtr lpszComment;
        public int dwNameSpace;
        public IntPtr lpNSProviderId;
        public IntPtr lpszContext;
        public int dwNumberOfProtocols;
        public IntPtr lpafpProtocols;
        public IntPtr lpszQueryString;
        public int dwNumberOfCsAddrs;
        public IntPtr lpcsaBuffer;
        public int dwOutputFlags;
        public IntPtr lpBlob;
    }

    [DllImport("ws2_32.dll")] public static extern int WSAStartup(ushort v, out WSAData d);
    [DllImport("ws2_32.dll")] public static extern int WSAGetLastError();
    [DllImport("ws2_32.dll", SetLastError = true)] public static extern IntPtr socket(int af, int type, int proto);
    [DllImport("ws2_32.dll")] public static extern int bind(IntPtr s, ref SOCKADDR_BTH a, int len);
    [DllImport("ws2_32.dll")] public static extern int listen(IntPtr s, int backlog);
    [DllImport("ws2_32.dll")] public static extern IntPtr accept(IntPtr s, ref SOCKADDR_BTH a, ref int len);
    [DllImport("ws2_32.dll")] public static extern int connect(IntPtr s, ref SOCKADDR_BTH a, int len);
    [DllImport("ws2_32.dll")] public static extern int getsockname(IntPtr s, ref SOCKADDR_BTH a, ref int len);
    [DllImport("ws2_32.dll")] public static extern int setsockopt(IntPtr s, int level, int opt, ref int val, int len);
    [DllImport("ws2_32.dll")] public static extern int recv(IntPtr s, byte* b, int len, int flags);
    [DllImport("ws2_32.dll")] public static extern int send(IntPtr s, byte* b, int len, int flags);
    [DllImport("ws2_32.dll")] public static extern int shutdown(IntPtr s, int how);
    [DllImport("ws2_32.dll")] public static extern int closesocket(IntPtr s);
    [DllImport("ws2_32.dll", CharSet = CharSet.Unicode, EntryPoint = "WSASetServiceW")] public static extern int WSASetService(ref WSAQUERYSET q, int op, int flags);
}

public sealed class BtTransport : ITransport
{
    public string Local { get; private set; } = "";
    public int Channel { get; private set; }
    public string SdpError { get; private set; } = "";
    IntPtr srv = IntPtr.Zero;
    IntPtr sdpSockaddr = IntPtr.Zero, sdpCsAddr = IntPtr.Zero, sdpGuid = IntPtr.Zero, sdpName = IntPtr.Zero;
    static bool started;

    static void Start()
    {
        if (started) return;
        if (Win.WSAStartup(0x0202, out _) != 0) throw new IOException("WSAStartup");
        started = true;
    }

    public static string Format(ulong a) => string.Join(":", new[] { 40, 32, 24, 16, 8, 0 }.Select(s => ((a >> s) & 0xFF).ToString("X2")));
    public static ulong Parse(string s) => Convert.ToUInt64(s.Replace(":", "").Replace("-", ""), 16);

    public void Listen()
    {
        Start();
        var s = Win.socket(Win.AF_BTH, Win.SOCK_STREAM, Win.BTHPROTO_RFCOMM);
        if (s == Win.INVALID) throw new IOException("nobt");
        var a = new Win.SOCKADDR_BTH { addressFamily = Win.AF_BTH, btAddr = 0, serviceClassId = Guid.Empty, port = Win.BT_PORT_ANY };
        int len = Marshal.SizeOf<Win.SOCKADDR_BTH>();
        if (Win.bind(s, ref a, len) != 0) { Win.closesocket(s); throw new IOException("nobt bind " + Win.WSAGetLastError()); }
        if (Win.getsockname(s, ref a, ref len) != 0) { Win.closesocket(s); throw new IOException("nobt name " + Win.WSAGetLastError()); }
        Local = a.btAddr == 0 ? "" : Format(a.btAddr);
        Channel = (int)a.port;
        // Without the SDP record the phone can't look us up by UUID, but it still finds us by channel
        // (it remembers the channel or tries channels 1-30), so keep listening either way.
        SdpError = "";
        try { Register(a); } catch (Exception e) { Unregister(); SdpError = e.Message; }
        if (Win.listen(s, 4) != 0) { Win.closesocket(s); Unregister(); throw new IOException("nobt listen " + Win.WSAGetLastError()); }
        srv = s;
    }

    /// <summary>SDP record "BlueDrop" with our UUID, pointing to the channel we got.</summary>
    void Register(Win.SOCKADDR_BTH a)
    {
        int sz = Marshal.SizeOf<Win.SOCKADDR_BTH>();
        sdpSockaddr = Marshal.AllocHGlobal(sz);
        Marshal.StructureToPtr(a, sdpSockaddr, false);
        var cs = new Win.CSADDR_INFO
        {
            LocalAddr = new Win.SOCKET_ADDRESS { lpSockaddr = sdpSockaddr, iSockaddrLength = sz },
            RemoteAddr = new Win.SOCKET_ADDRESS { lpSockaddr = sdpSockaddr, iSockaddrLength = sz },
            iSocketType = Win.SOCK_STREAM, iProtocol = Win.BTHPROTO_RFCOMM
        };
        sdpCsAddr = Marshal.AllocHGlobal(Marshal.SizeOf<Win.CSADDR_INFO>());
        Marshal.StructureToPtr(cs, sdpCsAddr, false);
        sdpGuid = Marshal.AllocHGlobal(16);
        Marshal.Copy(Proto.Service.ToByteArray(), 0, sdpGuid, 16);
        sdpName = Marshal.StringToHGlobalUni("BlueDrop");
        var q = new Win.WSAQUERYSET
        {
            dwSize = Marshal.SizeOf<Win.WSAQUERYSET>(),
            lpszServiceInstanceName = sdpName, lpServiceClassId = sdpGuid, dwNameSpace = Win.NS_BTH,
            dwNumberOfCsAddrs = 1, lpcsaBuffer = sdpCsAddr
        };
        if (Win.WSASetService(ref q, Win.RNRSERVICE_REGISTER, 0) != 0)
            throw new IOException("sdp " + Win.WSAGetLastError());
    }

    void Unregister()
    {
        if (sdpCsAddr != IntPtr.Zero)
        {
            var q = new Win.WSAQUERYSET
            {
                dwSize = Marshal.SizeOf<Win.WSAQUERYSET>(),
                lpszServiceInstanceName = sdpName, lpServiceClassId = sdpGuid, dwNameSpace = Win.NS_BTH,
                dwNumberOfCsAddrs = 1, lpcsaBuffer = sdpCsAddr
            };
            try { Win.WSASetService(ref q, Win.RNRSERVICE_DELETE, 0); } catch { }
        }
        foreach (var p in new[] { sdpSockaddr, sdpCsAddr, sdpGuid, sdpName }) if (p != IntPtr.Zero) Marshal.FreeHGlobal(p);
        sdpSockaddr = sdpCsAddr = sdpGuid = sdpName = IntPtr.Zero;
    }

    public (Stream stream, string addr) Accept()
    {
        var a = new Win.SOCKADDR_BTH();
        int len = Marshal.SizeOf<Win.SOCKADDR_BTH>();
        var c = Win.accept(srv, ref a, ref len);
        if (c == Win.INVALID || c == IntPtr.Zero) throw new IOException("accept");
        return (new SockStream(c), Format(a.btAddr));
    }

    public Stream Connect(string addr)
    {
        Start();
        var s = Win.socket(Win.AF_BTH, Win.SOCK_STREAM, Win.BTHPROTO_RFCOMM);
        if (s == Win.INVALID) throw new ProtoException("btoff");
        var a = new Win.SOCKADDR_BTH { addressFamily = Win.AF_BTH, btAddr = Parse(addr), serviceClassId = Proto.Service, port = 0 };
        if (Win.connect(s, ref a, Marshal.SizeOf<Win.SOCKADDR_BTH>()) != 0) { Win.closesocket(s); throw new ProtoException("offline"); }
        return new SockStream(s);
    }

    public void StopListening()
    {
        var s = srv; srv = IntPtr.Zero;
        if (s != IntPtr.Zero) Win.closesocket(s);
        Unregister();
    }
}

/// <summary>Test transport: TCP on 127.0.0.1. Addresses are port numbers.</summary>
public sealed class TcpTransport : ITransport
{
    readonly int port;
    TcpListener? l;
    public TcpTransport(int port) { this.port = port; }
    public void Listen() { l = new TcpListener(IPAddress.Loopback, port); l.Start(); }
    public (Stream stream, string addr) Accept()
    {
        var c = (l ?? throw new IOException("closed")).AcceptTcpClient();
        return (c.GetStream(), "00:00:00:00:00:01");
    }
    public Stream Connect(string addr)
    {
        var p = Environment.GetEnvironmentVariable("BLUEDROP_TCP_PEER") ?? "0";
        try { return new TcpClient("127.0.0.1", int.Parse(p)).GetStream(); } catch (SocketException) { throw new ProtoException("offline"); }
    }
    public void StopListening() { try { l?.Stop(); } catch { } l = null; }
}
