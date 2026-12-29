using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace DeskPilot;
public static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        var app = new Application();
        if (!args.Contains("--preview"))
        {
            // A second window must not continue serving a stale list of trusted devices.
            using var owner = new Mutex(false, @"Local\DeskPilotHost-" + System.Security.Principal.WindowsIdentity.GetCurrent().User?.Value, out bool created);
            if (!created)
            {
                MessageBox.Show("DeskPilot is already open. Use the existing window to manage sharing and trusted phones.", "DeskPilot");
                return 0;
            }
            return app.Run(new MainWindow());
        }
        try
        {
            Directory.CreateDirectory("docs");
            var window = new MainWindow();
            window.Machine.Text = "My computer";
            window.Networks.Items.Clear();
            window.Networks.Items.Add("Wi-Fi   ·   192.168.1.24");
            window.Networks.SelectedIndex = 0;
            window.StartButton.IsEnabled = true;
            window.Guide.Text = "Choose the network your phone can reach.";
            var panel = window.Surface;
            panel.Measure(new Size(1120, 734));
            panel.Arrange(new Rect(0, 0, 1120, 734)); panel.UpdateLayout();
            var image = new RenderTargetBitmap(1120, 734, 96, 96, PixelFormats.Pbgra32); image.Render(panel);
            File.WriteAllBytes("docs/desktop.png", Png(image));
            File.WriteAllBytes("docs/logo.png", Png(DrawMark(window.Mark, 512)));
            if (args.Contains("--icon"))
            {
                var sizes = new int[] { 16, 24, 32, 48, 64, 128, 256 };
                var icons = sizes.Select(size => Png(DrawMark(window.Mark, size))).ToArray();
                using var writer = new BinaryWriter(File.Create("Host/DeskPilot.ico"));
                writer.Write((short)0); writer.Write((short)1); writer.Write((short)sizes.Length);
                int offset = 6 + 16 * sizes.Length;
                for (int i = 0; i < sizes.Length; i++)
                {
                    writer.Write((byte)sizes[i]); writer.Write((byte)sizes[i]); writer.Write((short)0);
                    writer.Write((short)1); writer.Write((short)32); writer.Write(icons[i].Length); writer.Write(offset);
                    offset += icons[i].Length;
                }
                foreach (var data in icons) writer.Write(data);
            }
            return 0;
        }
        catch (Exception ex) { Console.Error.WriteLine(ex); return 1; }
    }
    static byte[] Png(BitmapSource image)
    {
        var encoder = new PngBitmapEncoder(); encoder.Frames.Add(BitmapFrame.Create(image));
        using var data = new MemoryStream(); encoder.Save(data); return data.ToArray();
    }
    public static BitmapSource DrawMark(Visual mark, int size)
    {
        var visual = new DrawingVisual();
        using (var c = visual.RenderOpen()) c.DrawRectangle(new VisualBrush(mark), null, new Rect(0, 0, size, size));
        var bmp = new RenderTargetBitmap(size, size, 96, 96, PixelFormats.Pbgra32); bmp.Render(visual); bmp.Freeze(); return bmp;
    }
}
