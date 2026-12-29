using System.ComponentModel;
using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;
using QRCoder;

namespace DeskPilot;

public partial class MainWindow : Window
{
    private readonly string inbox = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "BlinkDrop");
    private readonly string cache = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "DeskPilot", "Transfers");
    private readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(1) };
    private readonly List<string> records = new();
    private readonly Hardware standby = new(null);
    private CancellationTokenSource work = new();
    private Session? session;
    private DeviceStore? store;
    private bool online, starting, desktopLocked;
    private string previousTrust = "";
    private bool closing, busy;
    private string lastClients = "", lastInvite = "";
    private static readonly Brush Warning = ColorOf("#FFCE96");
    private int page;
    public MainWindow()
    {
        InitializeComponent();
        Machine.Text = Environment.MachineName;
        Destination.Text = inbox;
        try { store = new DeviceStore(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "DeskPilot")); }
        catch (Exception) { Log("Unable to load trusted devices. Check Windows profile access before starting."); }
        foreach (var minutes in DeviceStore.Durations) Duration.Items.Add(Session.DurationLabel(minutes));
        Duration.SelectedIndex = Array.IndexOf(DeviceStore.Durations, store?.Minutes ?? 480);
        Reload();
        Select(0); RenderFiles(); Update();
        timer.Tick += (_, _) => Update();
        timer.Start();
        SystemEvents.SessionSwitch += Switch;
        Closing += Exit;
        Loaded += (_, _) => { if (Icon == null) Icon = Program.DrawMark(Mark, 64); };
    }
    static SolidColorBrush ColorOf(string hex) => new((Color)ColorConverter.ConvertFromString(hex));
    void Select(int i)
    {
        page = i;
        PageTitle.Text = new[] { "Overview", "BlinkDrop", "Clipboard", "Activity", "Connection", "Trusted phones" }[i];
        for (int j = 0; j < Pages.Children.Count; j++)
        {
            Pages.Children[j].Visibility = i == j ? Visibility.Visible : Visibility.Collapsed;
            var button = (Button)MenuButtons.Children[j];
            button.Background = i == j ? ColorOf("#24375C") : Brushes.Transparent;
            button.Foreground = i == j ? ColorOf("#B5C8FF") : ColorOf("#A4B2CD");
        }
    }
    void Navigate(object sender, RoutedEventArgs e) => Select(int.Parse((string)((Button)sender).Tag));
    void LocalMode(object sender, RoutedEventArgs args) => SetMode(false);
    void InternetMode(object sender, RoutedEventArgs args) => SetMode(true);
    void SetMode(bool remote)
    {
        if (busy || session != null) return;
        online = remote;
        LocalButton.Background = ColorOf(!remote ? "#334D85" : "#263652");
        InternetButton.Background = ColorOf(remote ? "#334D85" : "#263652");
        Networks.Visibility = remote ? Visibility.Collapsed : Visibility.Visible;
        InternetNote.Visibility = remote ? Visibility.Visible : Visibility.Collapsed;
        Update();
    }
    void Reload()
    {
        Networks.Items.Clear();
        foreach (var option in NetworkPicker.Available()) Networks.Items.Add(option);
        if (Networks.Items.Count > 0) Networks.SelectedIndex = 0;
        else Guide.Text = "Connect to Wi-Fi, Ethernet or a private VPN, then refresh.";
        StartButton.IsEnabled = Networks.Items.Count > 0;
    }
    void Refresh(object sender, RoutedEventArgs e)
    {
        if (session != null) { Log("Stop sharing to change networks."); return; }
        Reload(); Select(0);
    }
    void Log(string message)
    {
        Dispatcher.InvokeAsync(() =>
        {
            Foot.Text = message;
            records.Insert(0, DateTime.Now.ToString("HH:mm:ss") + "     " + message);
            if (records.Count > 100) records.RemoveAt(100);
            Journal.Text = string.Join("\n", records);
        });
    }
    void OnNote(string name, string text)
    {
        Dispatcher.InvokeAsync(() =>
        {
            Received.Text = text; FromPhone.Text = "From " + name;
            Log(name + " sent text to Clipboard.");
            if (page != 2) Flash();
        });
    }
    void Flash() { if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal; Activate(); }
    Task<bool> Prompt(string title, string message) => Dispatcher.InvokeAsync(() =>
    {
        if (closing || session == null) return false;
        bool previous = Topmost;
        try
        {
            // Keep the owned decision visible even if Windows prevented foreground activation.
            Flash();
            Topmost = true;
            return MessageBox.Show(this, message, title, MessageBoxButton.YesNo,
                MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes;
        }
        finally { Topmost = previous; }
    }).Task;
    async void Start(object sender, RoutedEventArgs e)
    {
        if (busy) return;
        if (session != null)
        {
            session.Rotate(); Update(); Log("A new invitation is ready for 10 minutes."); return;
        }
        var selection = Networks.SelectedItem as NetworkPicker.Option;
        if ((!online && selection == null) || store == null) return;
        if (online && MessageBox.Show(this,
            "Internet mode uses Iroh discovery and may route encrypted traffic through public test relays. Connection metadata such as your network address is visible to infrastructure providers. Trusted Internet phones can reconnect during sharing. Continue?",
            "Start Internet sharing?", MessageBoxButton.YesNo, MessageBoxImage.Information, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        busy = starting = true;
        Modes.IsEnabled = Networks.IsEnabled = Duration.IsEnabled = false;
        Update();
        Session? host = null;
        try
        {
            store.Minutes = DeviceStore.Durations[Duration.SelectedIndex];
            host = new Session(online ? IPAddress.Loopback : selection!.Address, online ? null : selection!.Adapter,
                inbox, cache, Prompt, Log, OnNote, online ? 0 : Session.DefaultPort,
                new StartOptions(store, online, store.Minutes));
            // Keep requests gated until the UI applies the selected permissions and current lock state.
            host.Locked = true;
            await host.StartAsync();
            if (closing) { await host.DisposeAsync(); return; }
            session = host;
            ChangeRights(this, new RoutedEventArgs());
            host.Locked = desktopLocked;
            if (desktopLocked) host.CancelInvite();
            Networks.IsEnabled = false;
            Log(online ? "Internet sharing on. Scan this code in DeskPilot 2.0 or reconnect a trusted phone." : "Listening on " + selection!.Address + " · TCP " + host.Port + ". To switch networks, stop sharing first.");
            RenderFiles(); Update();
        }
        catch (Exception ex)
        {
            session = null;
            if (host != null) await host.DisposeAsync();
            Log((online ? "Could not start Internet mode. " : "Check the adapter and port " + Session.DefaultPort + ". ") + ex.GetBaseException().Message);
        }
        finally { starting = busy = false; Modes.IsEnabled = Networks.IsEnabled = Duration.IsEnabled = session == null; Update(); }
    }
    void Switch(object sender, SessionSwitchEventArgs e)
    {
        if (e.Reason == SessionSwitchReason.SessionLock || e.Reason == SessionSwitchReason.RemoteDisconnect)
            desktopLocked = true;
        else if (e.Reason == SessionSwitchReason.SessionUnlock)
            desktopLocked = false;
        else return;
        if (session is not { } host) return;
        if (desktopLocked)
        {
            host.Locked = true; host.CancelInvite(); Log("Screen, sound and control paused while locked.");
        }
        else { host.Locked = false; Log("Desktop unlocked."); }
    }
    async void Stop(object sender, RoutedEventArgs e) => await ShutdownHost();
    async Task ShutdownHost()
    {
        var old = session;
        if (old == null) return;
        session = null; busy = true;
        ViewCheck.IsChecked = InputCheck.IsChecked = SoundCheck.IsChecked = PowerCheck.IsChecked = false; StartButton.IsEnabled = false;
        work.Cancel(); work = new();
        Modes.IsEnabled = Networks.IsEnabled = Duration.IsEnabled = true;
        Received.Clear(); Outgoing.Clear(); FromPhone.Text = "From your phone";
        Update(); RenderFiles();
        try { await old.DisposeAsync(); Log("Sharing stopped. To remove trust, select Forget beside a device."); }
        finally { busy = false; Update(); }
    }
    async void Exit(object? sender, CancelEventArgs e)
    {
        if (closing) return;
        e.Cancel = true; closing = true; timer.Stop();
        SystemEvents.SessionSwitch -= Switch;
        await ShutdownHost();
        _ = Dispatcher.InvokeAsync(Close);
    }
    void ChangeRights(object sender, RoutedEventArgs e)
    {
        if (session == null) return;
        session.Allow = new(ViewCheck.IsChecked == true, InputCheck.IsChecked == true, SoundCheck.IsChecked == true, FileCheck.IsChecked == true, NoteCheck.IsChecked == true, PowerCheck.IsChecked == true);
        if (!session.Allow.Notes) ClearNote(sender, e);
        Log("Device permissions updated.");
    }
    static BitmapImage Code(string invite)
    {
        using var gen = new QRCodeGenerator();
        using var qr = gen.CreateQrCode(invite, QRCodeGenerator.ECCLevel.M);
        using var bitmap = new PngByteQRCode(qr);
        using var stream = new MemoryStream(bitmap.GetGraphic(6));
        BitmapImage image = new(); image.BeginInit(); image.CacheOption = BitmapCacheOption.OnLoad;
        image.StreamSource = stream; image.EndInit(); image.Freeze(); return image;
    }
    void Update()
    {
        var host = session; host?.Expire();
        bool live = host != null;
        var invite = host?.Invite ?? "";
        var clients = host?.Clients ?? Array.Empty<Client>();
        var stats = (host?.Monitor ?? standby).Sample();
        Vitals.Text = $"CPU  {stats.Cpu}%    ·    RAM  {stats.Ram}%";
        StartButton.IsEnabled = !busy && store != null && (online || Networks.Items.Count > 0);
        Status.Text = live ? (host!.Locked ? "PC locked" : clients.Length + (online ? " paired  ·  Internet" : " paired  ·  Local")) : starting ? "Connecting…" : "Sharing off";
        Led.Fill = live ? ColorOf("#67E6C1") : ColorOf("#8A99B5");
        StopButton.Visibility = live ? Visibility.Visible : Visibility.Collapsed;
        StartButton.Content = starting ? "Connecting…" : live ? "New pairing code" : "Start pairing";
        PairHeader.Text = invite != "" ? "Scan with DeskPilot" : live ? "Ready to connect" : "Connect your phone";
        if (Networks.SelectedItem is NetworkPicker.Option choice)
        {
            bool virtualOnly = choice.Type == NetworkPicker.Kind.VirtualOnly;
            Guide.Foreground = virtualOnly ? Warning : (Brush)FindResource("Muted");
            if (live && host!.Locked) Guide.Text = "Unlock this PC before pairing.";
            else if (live && !host!.Available) Guide.Text = "Request received. Check the approval window.";
            else if (virtualOnly) Guide.Text = live
                ? "Virtual adapter. Stop sharing and select Wi-Fi to pair a phone."
                : "Virtual adapter. Most phones need Wi-Fi or Ethernet instead.";
            else if (invite != "") Guide.Text = $"Waiting on {choice.Address}   ·   {(host!.Until - DateTimeOffset.UtcNow):mm\\:ss} left";
            else if (live) Guide.Text = "Create a new code to add another phone.";
            else if (choice.Type == NetworkPicker.Kind.Vpn) Guide.Text = "Connect your phone to the same private VPN.";
            else Guide.Text = "Use the same network as your phone.";
        }
        if (online)
        {
            Guide.Foreground = (Brush)FindResource("Muted");
            Guide.Text = starting ? "Connecting to Iroh… This can take up to 25 seconds." :
                !live ? "Pair from mobile data or Wi-Fi without a VPN." :
                host!.Locked ? "Unlock this PC to accept a connection." :
                !host.Available ? "Check the approval window on this PC." :
                invite != "" ? $"Internet pairing   ·   {(host.Until - DateTimeOffset.UtcNow):mm\\:ss} left" :
                "Ready for trusted phones. New phones need a new code.";
        }
        UpdateTrusted();
        if (invite != lastInvite)
        {
            Qr.Source = invite != "" ? Code(invite) : null;
            Qr.Visibility = invite != "" ? Visibility.Visible : Visibility.Collapsed;
            Illustration.Visibility = invite != "" ? Visibility.Collapsed : Visibility.Visible;
            lastInvite = invite;
        }
        var signature = string.Join(",", clients.Select(c => c.Token + (Environment.TickCount64 - c.Seen < 14000 ? "1" : "0")));
        if (lastClients == signature) return;
        lastClients = signature; DeviceList.Children.Clear();
        NoDevices.Visibility = clients.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
        foreach (var c in clients)
        {
            string present = Environment.TickCount64 - c.Seen < 14000 ? "Connected" : "Idle";
            var row = Row(c.Name + (c.DeviceId != null ? "   ·   Trusted" : "") + "   ·   " + present + "   ·   Until " + c.Expires.LocalDateTime.ToString("g"), "Revoke", () => { try { host!.Revoke(c); Update(); } catch (Exception) { Log("Could not remove access. Stop sharing now."); } });
            AddAction(row, "Ring", () => { Interlocked.Increment(ref c.Bell); Log("Ring requested. The phone app must be open."); });
            DeviceList.Children.Add(row);
        }
    }
    private void UpdateTrusted()
    {
        if (store == null) return;
        var items = store.Devices;
        var signature = string.Join(",", items.Select(d => d.Id));
        if (previousTrust == signature) return;
        previousTrust = signature;
        TrustedList.Children.Clear();
        TrustHint.Text = items.Length == 0
            ? "Choose Trust on Android before pairing. Approve on this PC to remember a phone for 30 days."
            : "These phones can reconnect while sharing is on. Forget also ends the current session.";
        foreach (var device in items)
        {
            TrustedList.Children.Add(Row(device.Name + "   ·   " + device.Scope + "   ·   Until " +
                device.Until.LocalDateTime.ToString("g"), "Forget", () =>
                {
                    try
                    {
                        if (session == null) store.Remove(device.Id);
                        else session.Forget(device.Id);
                        Log("Removed trust for " + device.Name);
                        Update();
                    }
                    catch (Exception) { Log("Could not remove trust. Stop sharing and check your Windows profile."); }
                }));
        }
    }
    static DockPanel Row(string text, string label, Action click)
    {
        var row = new DockPanel { Margin = new Thickness(0, 10, 0, 0) };
        row.Children.Add(new TextBlock { Text = text, ToolTip = text, TextTrimming = TextTrimming.CharacterEllipsis });
        AddAction(row, label, click); return row;
    }
    static void AddAction(DockPanel row, string label, Action click)
    {
        var b = new Button { Content = label, Margin = new Thickness(8, 0, 0, 0) };
        b.Click += (_, _) => click(); DockPanel.SetDock(b, Dock.Right); row.Children.Insert(0, b);
    }
    void RenderFiles()
    {
        FileList.Children.Clear();
        foreach (var offer in session?.Outbox.Offers ?? Array.Empty<Offer>())
        {
            string name = (offer.Folder.Length > 0 ? offer.Folder + "/" : "") + offer.Name;
            FileList.Children.Add(Row(name + "   ·   " + (offer.Bytes / 1048576d).ToString("0.##") + " MB", "Withdraw", () =>
            {
                session?.Outbox.Withdraw(offer.Id); RenderFiles();
            }));
        }
        if (FileList.Children.Count == 0) FileList.Children.Add(new TextBlock { Style = (Style)FindResource("Hint"), Text = "No files offered. Start pairing in Overview, then add the files you want to share." });
    }
    async void Add(IEnumerable<string> paths)
    {
        var host = session;
        if (host == null || !host.Allow.Files) { Log("Start sharing and enable BlinkDrop in Overview first."); return; }
        var ct = work.Token;
        try
        {
            Log("Preparing files and checking integrity…");
            await Task.Run(async () =>
            {
                foreach (var path in paths)
                {
                    if (Directory.Exists(path))
                    {
                        var opt = new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint | FileAttributes.System | FileAttributes.Hidden, MaxRecursionDepth = 11 };
                        var parent = Directory.GetParent(path)?.FullName ?? throw new InvalidDataException("Choose a folder below the drive root.");
                        foreach (var f in Directory.EnumerateFiles(path, "*", opt))
                            await host.Outbox.ShareAsync(f, Path.GetRelativePath(parent, Path.GetDirectoryName(f)!), ct);
                    }
                    else await host.Outbox.ShareAsync(path, "", ct);
                }
            }, ct);
            Log("Files available to paired phones.");
        }
        catch (OperationCanceledException) { }
        catch (Exception ex) { Log(ex.Message); }
        RenderFiles();
    }
    void AddFiles(object sender, RoutedEventArgs e) { var dlg = new OpenFileDialog { Multiselect = true }; if (dlg.ShowDialog(this) == true) Add(dlg.FileNames); }
    void AddFolder(object sender, RoutedEventArgs e) { var dlg = new OpenFolderDialog(); if (dlg.ShowDialog(this) == true) Add(new[] { dlg.FolderName }); }
    void Dropped(object sender, DragEventArgs e) { if (e.Data.GetData(DataFormats.FileDrop) is string[] paths) Add(paths); }
    void Dragging(object sender, DragEventArgs e) { e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) ? DragDropEffects.Copy : DragDropEffects.None; e.Handled = true; }
    void ClearFiles(object sender, RoutedEventArgs e) { work.Cancel(); work = new(); session?.Outbox.Clear(); RenderFiles(); }
    void OpenFolder(object sender, RoutedEventArgs e)
    {
        try { Directory.CreateDirectory(inbox); Process.Start(new ProcessStartInfo(inbox) { UseShellExecute = true }); } catch (Exception ex) { Log(ex.Message); }
    }
    void SendNote(object sender, RoutedEventArgs e)
    {
        if (session == null || !session.Allow.Notes || session.Clients.Length == 0) { Log("Pair a phone and enable text sharing first."); return; }
        foreach (var c in session.Clients) c.Note = Outgoing.Text;
        Log("Text shared with paired phones.");
    }
    void ClearNote(object sender, RoutedEventArgs e) { Outgoing.Clear(); if (session != null) foreach (var c in session.Clients) c.Note = ""; }
    void Copy(string text) { try { if (text.Length > 0) { Clipboard.SetText(text); Log("Copied to clipboard."); } } catch { Log("Clipboard busy. Try again."); } }
    void CopyInvite(object sender, RoutedEventArgs e) { if (string.IsNullOrEmpty(session?.Invite)) { Log("Start pairing in Overview to get an invitation."); return; } Copy(session.Invite); }
    void CopyNote(object sender, RoutedEventArgs e) => Copy(Received.Text);
}
