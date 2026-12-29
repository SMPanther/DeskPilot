using System.Runtime.InteropServices;
using System.Reflection;

namespace DeskPilot;

public sealed class InternetLink : IDisposable
{
    private const string Library = "deskpilot_link";
    private static readonly Lazy<IntPtr> Module = new(Load);
    private static IntPtr Load()
    {
        var assembly = typeof(InternetLink).Assembly;
        using var source = assembly.GetManifestResourceStream("DeskPilot.Internet.dll") ??
            throw new InvalidOperationException("Internet component missing. Install the complete DeskPilot 2.0 build.");
        string hash = Convert.ToHexString(SHA256.HashData(source));
        source.Position = 0;
        var directory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "DeskPilot", "Native", hash);
        Directory.CreateDirectory(directory);
        var path = Path.Combine(directory, Library + ".dll");
        if (!File.Exists(path))
        {
            var tmp = Path.Combine(directory, Path.GetRandomFileName());
            try
            {
                using (var output = new FileStream(tmp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                    source.CopyTo(output);
                try { File.Move(tmp, path); } catch (IOException) when (File.Exists(path)) { }
            }
            finally { File.Delete(tmp); }
        }
        using var file = File.Open(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        if (Convert.ToHexString(SHA256.HashData(file)) != hash) throw new IOException("Internet library failed its integrity check.");
        return NativeLibrary.Load(path, assembly, DllImportSearchPath.System32);
    }

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate long Host(byte[] seed, ushort port, [Out] byte[] id);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate long Phone(byte[] id, byte relayOnly);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate void Stop(long handle);
    static T Export<T>(string name) where T : Delegate =>
        Marshal.GetDelegateForFunctionPointer<T>(NativeLibrary.GetExport(Module.Value, name));

    private long handle;
    public string Peer { get; }
    public int LocalPort => (int)(handle & 65535);
    private InternetLink(long link, byte[] id)
    {
        if (link == 0) throw new IOException("Could not reach the internet relay. Check connectivity or use Local mode.");
        handle = link;
        Peer = Convert.ToHexString(id).ToLowerInvariant();
    }

    public static Task<InternetLink> StartAsync(byte[] seed, int port) => Task.Run(() =>
    {
        if (seed.Length != 32 || port < 1024 || port > 65535) throw new ArgumentException("Invalid internet address.");
        byte[] id = new byte[32];
        return new InternetLink(Export<Host>("dp_host")(seed, (ushort)port, id), id);
    });

    public static InternetLink TestClient(string peer, bool relayOnly)
    {
        var id = Convert.FromHexString(peer);
        if (id.Length != 32) throw new ArgumentException("Invalid endpoint.");
        return new InternetLink(Export<Phone>("dp_phone")(id, relayOnly ? (byte)1 : (byte)0), id);
    }

    public void Dispose()
    {
        var previous = Interlocked.Exchange(ref handle, 0);
        if (previous != 0) Export<Stop>("dp_stop")(previous);
    }
}
