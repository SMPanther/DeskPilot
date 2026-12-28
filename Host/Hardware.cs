using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Drawing;
using System.Drawing.Imaging;
using System.Net.NetworkInformation;
using System.Threading.Channels;
using NAudio.Wave;
using Screen = System.Windows.Forms.Screen;

namespace DeskPilot;

public record Command(string Action, double X = 0, double Y = 0, string? Text = null, int Display = 0);
public record Stats(int Cpu, int Ram, int Disk, int Battery, long Down, long Up, long Available, long Total);
public sealed class Hardware
{
    [StructLayout(LayoutKind.Sequential)]
    struct Memory { public uint Length, Percent; public ulong Total, Free, Page, FreePage, Virtual, FreeVirtual, Extended; }
    [DllImport("kernel32.dll")] static extern bool GlobalMemoryStatusEx(ref Memory status);
    [DllImport("kernel32.dll")] static extern bool GetSystemTimes(out long idle, out long kernel, out long user);
    [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] static extern bool GetCursorPos(out Point pos);
    [DllImport("user32.dll")] static extern void mouse_event(uint flags, uint x, uint y, int data, UIntPtr extra);
    [DllImport("user32.dll")] static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
    [DllImport("user32.dll")] static extern bool LockWorkStation();
    [DllImport("user32.dll")] static extern uint SendInput(uint count, Input[] items, int size);
    [StructLayout(LayoutKind.Sequential)]
    struct Input { public uint Type; public Union Value; }
    [StructLayout(LayoutKind.Explicit)]
    struct Union
    {
        [FieldOffset(0)] public Key Key;
        [FieldOffset(0)] public Mouse Mouse;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct Key { public ushort VK, Scan; public uint Flags, Time; public UIntPtr Extra; }
    [StructLayout(LayoutKind.Sequential)]
    struct Mouse { public int X, Y; public uint Data, Flags, Time; public UIntPtr Extra; }
    private readonly NetworkInterface? nic;
    private long idle, total, down, up, last;
    private Stats current = new(0, 0, 0, -1, 0, 0, 0, 0);
    public Hardware(NetworkInterface? adapter)
    {
        nic = adapter;
        GetSystemTimes(out idle, out var k, out var u); total = k + u;
    }
    public Stats Sample()
    {
        lock (this)
        {
            var tick = Environment.TickCount64;
            if (tick - last < 800) return current;
            GetSystemTimes(out long i, out long k, out long u);
            var cpu = (int)Math.Clamp(100 - (i - idle) * 100 / Math.Max(1, k + u - total), 0, 100);
            total = k + u; idle = i;
            Memory m = new() { Length = (uint)Marshal.SizeOf<Memory>() };
            GlobalMemoryStatusEx(ref m);
            long rx = 0, tx = 0;
            try { var c = nic?.GetIPv4Statistics(); rx = c?.BytesReceived ?? 0; tx = c?.BytesSent ?? 0; } catch (NetworkInformationException) { }
            var drive = new DriveInfo(Path.GetPathRoot(Environment.SystemDirectory)!);
            var power = System.Windows.Forms.SystemInformation.PowerStatus;
            int battery = power.BatteryChargeStatus.HasFlag(System.Windows.Forms.BatteryChargeStatus.NoSystemBattery) ? -1 : (int)(power.BatteryLifePercent * 100);
            long Rate(long n) => last == 0 ? 0 : Math.Max(0, n * 1000 / Math.Max(1, tick - last));
            current = new(cpu, (int)m.Percent, 100 - (int)(100 * drive.AvailableFreeSpace / drive.TotalSize), battery, Rate(rx - down), Rate(tx - up), drive.AvailableFreeSpace, (long)m.Total);
            down = rx; up = tx; last = tick;
            return current;
        }
    }
    public static object[] Displays() => Screen.AllScreens.Select((s, i) => (object)new { index = i, width = s.Bounds.Width, height = s.Bounds.Height, primary = s.Primary }).ToArray();
    static Rectangle Bounds(int index)
    {
        var list = Screen.AllScreens;
        if (index < 0 || index >= list.Length) throw new InvalidDataException("Monitor unavailable.");
        return list[index].Bounds;
    }
    public static byte[] Snapshot(int display, int width, int quality)
    {
        var r = Bounds(display);
        int w = Math.Min(r.Width, Math.Clamp(width, 480, 1920)), h = Math.Max(1, r.Height * w / r.Width);
        using var raw = new Bitmap(r.Width, r.Height, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(raw))
        {
            g.CopyFromScreen(r.Location, Point.Empty, r.Size);
            if (GetCursorPos(out var p) && r.Contains(p))
            {
                using var brush = new SolidBrush(Color.FromArgb(220, 40, 243, 187));
                g.FillEllipse(brush, p.X - r.Left - 8, p.Y - r.Top - 8, 16, 16);
                g.DrawEllipse(Pens.Black, p.X - r.Left - 8, p.Y - r.Top - 8, 16, 16);
            }
        }
        using var picture = new Bitmap(raw, new Size(w, h));
        using var stream = new MemoryStream();
        using var settings = new EncoderParameters(1);
        settings.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, (long)Math.Clamp(quality, 30, 92));
        picture.Save(stream, ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == ImageFormat.Jpeg.Guid), settings);
        return stream.ToArray();
    }
    static readonly Dictionary<string, byte> Keys = new()
    {
        ["enter"] = 13,
        ["escape"] = 27,
        ["space"] = 32,
        ["back"] = 8,
        ["tab"] = 9,
        ["left"] = 37,
        ["up"] = 38,
        ["right"] = 39,
        ["down"] = 40,
        ["prevSlide"] = 33,
        ["nextSlide"] = 34,
        ["present"] = 116,
        ["mute"] = 173,
        ["volumeDown"] = 174,
        ["volumeUp"] = 175,
        ["next"] = 176,
        ["previous"] = 177,
        ["play"] = 179
    };
    public static void Control(Command cmd)
    {
        static int Limit(double n) => Math.Clamp((int)n, -1000, 1000);
        switch (cmd.Action)
        {
            case "move":
                GetCursorPos(out Point p);
                SetCursorPos(p.X + Limit(cmd.X), p.Y + Limit(cmd.Y)); break;
            case "tap":
            case "point":
                var b = Bounds(cmd.Display);
                SetCursorPos(b.Left + (int)(Math.Clamp(cmd.X, 0, 1) * (b.Width - 1)), b.Top + (int)(Math.Clamp(cmd.Y, 0, 1) * (b.Height - 1)));
                if (cmd.Action == "tap") Click(false); break;
            case "click": Click(false); break;
            case "context": Click(true); break;
            case "scroll": mouse_event(0x800, 0, 0, Math.Clamp((int)cmd.Y, -10, 10) * 120, 0); break;
            case "text":
                if (cmd.Text == null || cmd.Text.Length > 1000) throw new InvalidDataException("Choose up to 1000 characters.");
                var input = cmd.Text.Where(c => !char.IsControl(c)).SelectMany(c => new uint[] { 4, 6 }.Select(flag =>
                    new Input { Type = 1, Value = new Union { Key = new Key { Scan = c, Flags = flag } } })).ToArray();
                if (input.Length > 0) SendInput((uint)input.Length, input, Marshal.SizeOf<Input>()); break;
            default:
                if (!Keys.TryGetValue(cmd.Action ?? "", out var key)) throw new InvalidDataException("Unknown control.");
                uint extended = key >= 173 || (key >= 33 && key <= 40) ? 1u : 0;
                keybd_event(key, 0, extended, 0); keybd_event(key, 0, extended | 2, 0); break;
        }
    }
    static void Click(bool right)
    {
        mouse_event(right ? 8u : 2u, 0, 0, 0, 0);
        mouse_event(right ? 16u : 4u, 0, 0, 0, 0);
    }
    public static bool Power(string action)
    {
        if (action == "lock") return LockWorkStation();
        if (action == "sleep") return System.Windows.Forms.Application.SetSuspendState(System.Windows.Forms.PowerState.Suspend, false, false);
        if (action == "hibernate") return System.Windows.Forms.Application.SetSuspendState(System.Windows.Forms.PowerState.Hibernate, false, false);
        if (action is not ("shutdown" or "restart")) return false;
        Process.Start(new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"), action == "shutdown" ? "/s /t 0" : "/r /t 0") { UseShellExecute = false, CreateNoWindow = true });
        return true;
    }
    public static async Task Audio(HttpContext ctx, Func<bool> permitted)
    {
        using var capture = new WasapiLoopbackCapture();
        var format = capture.WaveFormat;
        if (format.BitsPerSample != 32 && format.BitsPerSample != 16) throw new InvalidOperationException("Unsupported audio format");
        var queue = Channel.CreateBounded<byte[]>(new BoundedChannelOptions(4) { FullMode = BoundedChannelFullMode.DropOldest });
        capture.DataAvailable += (_, e) =>
        {
            int frames = e.BytesRecorded / format.BlockAlign;
            byte[] output = new byte[frames * 2];
            for (int i = 0; i < frames; i++)
            {
                float value = 0;
                for (int c = 0; c < format.Channels; c++)
                {
                    int pos = i * format.BlockAlign + c * format.BitsPerSample / 8;
                    value += format.BitsPerSample == 32 ? BitConverter.ToSingle(e.Buffer, pos) : BitConverter.ToInt16(e.Buffer, pos) / 32768f;
                }
                BitConverter.TryWriteBytes(output.AsSpan(2 * i, 2), (short)(32767 * Math.Clamp(value / format.Channels, -1, 1)));
            }
            if (frames > 0) queue.Writer.TryWrite(output);
        };
        ctx.Response.ContentType = "application/octet-stream";
        ctx.Response.Headers["X-Sample-Rate"] = format.SampleRate.ToString();
        capture.StartRecording();
        try
        {
            await ctx.Response.StartAsync(ctx.RequestAborted);
            while (permitted() && !ctx.RequestAborted.IsCancellationRequested)
            {
                if (queue.Reader.TryRead(out var bytes)) await ctx.Response.Body.WriteAsync(bytes, ctx.RequestAborted);
                else await Task.Delay(12, ctx.RequestAborted);
            }
        }
        finally { capture.StopRecording(); }
    }
}
