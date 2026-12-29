using System.Net.NetworkInformation;
using System.Security.Cryptography.X509Certificates;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.Extensions.Logging;
using System.Collections.Concurrent;
using System.Text.RegularExpressions;

namespace DeskPilot;

public record PairRequest(string Key, string Name, string Code, string? PublicKey = null);
public record PairReply(string Token, string Name, long Expires, string? DeviceId, long TrustedUntil);
public record TextNote(string Text);
public record Rights(bool Screen = false, bool Input = false, bool Audio = false, bool Files = true, bool Notes = true, bool Power = false);
public sealed class Client
{
    public required string Name { get; init; }
    public required string Token { get; init; }
    public DateTimeOffset Expires { get; init; }
    public long Seen = Environment.TickCount64;
    public string? DeviceId { get; init; }
    public int Bell;
    public readonly CancellationTokenSource Ended = new();
    public volatile string Note = "";
    public BlinkDrop Inbox = null!;
}
public sealed class Session : IAsyncDisposable
{
    private readonly StartOptions? options;
    private InternetLink? internet;
    public bool Internet => options?.Internet == true;
    public string Scope => Internet ? "Internet" : address.ToString();
    public int Minutes => options?.Minutes ?? 480;
    private readonly Dictionary<string,(string Text, DateTimeOffset Until)> challenges = new();
    public const int DefaultPort = 47931;
    private readonly WebApplication server;
    private readonly Func<string, string, Task<bool>> consent;
    private readonly Action<string> log;
    private readonly Action<string, string> receive;
    private readonly IPAddress address;
    private readonly X509Certificate2 certificate;
    private readonly string root, cache;
    private readonly Hardware stats;
    private readonly SemaphoreSlim frames = new(1), audio = new(1);
    private readonly object gate = new();
    private readonly ConcurrentDictionary<string, Client> clients = new();
    private string key = "";
    private int confirming, stopped;
    private long lastPower;
    public volatile bool Locked;
    private volatile Rights allow = new();
    private CancellationTokenSource filesOn = new();
    public Rights Allow
    {
        get => allow;
        set
        {
            var previous = allow; allow = value;
            if (previous.Files && !value.Files) Interlocked.Exchange(ref filesOn, new CancellationTokenSource()).Cancel();
        }
    }
    public BlinkDrop Outbox { get; }
    public DateTimeOffset Until { get; private set; }
    public string Invite { get; private set; } = "";
    public string Pin { get; }
    public int Port { get; private set; }
    public Client[] Clients => clients.Values.OrderBy(c => c.Expires).ToArray();
    public Hardware Monitor => stats;
    public Session(IPAddress ip, NetworkInterface? nic, string folder, string temporary, Func<string, string, Task<bool>> consent, Action<string> log, Action<string, string> receive, int port = DefaultPort, StartOptions? settings = null)
    {
        address = ip; stats = new(nic); root = folder; cache = temporary; this.receive = receive;
        this.consent = consent; this.log = log;
        Outbox = new(folder, cache, log);
        options = settings;
        if (Internet && (!ip.Equals(IPAddress.Loopback) || port != 0)) throw new ArgumentException("Internet mode needs an isolated local listener.");
        if (!DeviceStore.Durations.Contains(Minutes)) throw new ArgumentOutOfRangeException(nameof(settings));
        if (settings == null)
        {
            using var generated = DeviceStore.CreateCertificate(ip);
            string pass = Secret();
            byte[] pfx = generated.Export(X509ContentType.Pfx, pass);
            try { certificate = new X509Certificate2(pfx, pass, X509KeyStorageFlags.UserKeySet); }
            finally { CryptographicOperations.ZeroMemory(pfx); }
        }
        else certificate = settings.Store.GetCertificate(Scope, ip);
        Pin = Convert.ToHexString(SHA256.HashData(certificate.RawData)).ToLowerInvariant();
        var builder = WebApplication.CreateSlimBuilder(new WebApplicationOptions { Args = Array.Empty<string>(), ContentRootPath = AppContext.BaseDirectory });
        builder.Logging.ClearProviders();
        builder.WebHost.ConfigureKestrel(o =>
        {
            o.AddServerHeader = false;
            o.Limits.MaxConcurrentConnections = 36;
            o.Limits.MaxRequestBodySize = 2097152;
            o.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(10);
            o.Listen(ip, port, listen => listen.UseHttps(certificate));
        });
        server = builder.Build();
        Routes();
    }
    public async Task StartAsync()
    {
        await server.StartAsync();
        Port = new Uri(server.Urls.First()).Port;
        if (Internet)
        {
            var seed = options!.Store.Seed;
            try { internet = await InternetLink.StartAsync(seed, Port); }
            finally { CryptographicOperations.ZeroMemory(seed); }
        }
        Rotate();
    }
    public void Rotate()
    {
        lock (gate)
        {
            key = Secret();
            Until = DateTimeOffset.UtcNow.AddMinutes(10);
            Invite = $"deskpilot://pair?ip={address}&port={(Internet ? DefaultPort : Port)}&pin={Pin}&key={key}" +
                (internet == null ? "" : "&peer=" + internet.Peer);
        }
    }
    public void CancelInvite()
    {
        lock (gate) { key = ""; Invite = ""; Until = DateTimeOffset.MinValue; }
    }
    public void Revoke(Client c)
    {
        if (c.DeviceId != null) Forget(c.DeviceId);
        else Disconnect(c);
    }
    public void Forget(string id)
    {
        lock (gate)
        {
            options?.Store.Remove(id);
            challenges.Remove(id);
            foreach (var client in Clients.Where(item => item.DeviceId == id)) Disconnect(client);
        }
    }
    private void Disconnect(Client c)
    {
        if (!clients.TryRemove(c.Token, out _)) return;
        c.Ended.Cancel();
        _ = c.Inbox.CloseAsync();
        log("Disconnected " + c.Name);
    }
    public void Expire()
    {
        foreach (var c in Clients) if (c.Expires <= DateTimeOffset.UtcNow) Disconnect(c);
        if (Until <= DateTimeOffset.UtcNow && Invite.Length > 0) CancelInvite();
    }
    static string Secret() => Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();
    bool Connected(Client c) => stopped == 0 && c.Expires > DateTimeOffset.UtcNow && clients.ContainsKey(c.Token);
    public bool Available => stopped == 0 && !Locked && Volatile.Read(ref confirming) == 0;
    private async Task<IResult> Pair(PairRequest req, HttpContext ctx)
    {
        if (req.PublicKey != null && (options == null || !DeviceStore.ValidKey(req.PublicKey))) return Results.BadRequest();
        if (req.Key?.Length != 64 || req.Code == null || !Regex.IsMatch(req.Code, "^[0-9]{6}$")) return Results.BadRequest();
        if (!Available || clients.Count >= 4) return Results.StatusCode(409);
        lock (gate)
        {
            if (Until <= DateTimeOffset.UtcNow || key.Length == 0 || !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(key), Encoding.UTF8.GetBytes(req.Key)))
                return Results.Unauthorized();
            if (Interlocked.CompareExchange(ref confirming, 1, 0) != 0) return Results.Conflict();
            CancelInvite();
        }
        try
        {
            var name = Regex.Replace(req.Name ?? "", @"[^\p{L}\p{N} _-]", "").Trim();
            if (name.Length == 0) name = "Android";
            name = name[..Math.Min(name.Length, 40)];
            log("Pairing request received from " + name + ". Compare the six digits on both devices.");
            bool trusted = req.PublicKey != null;
            string details = trusted
                ? "Trust this phone for 30 days? It can start new sessions without another code while you are sharing on this connection. Use Forget to revoke access."
                : "This is a one-time session. To return later, the phone will need a new code.";
            bool yes = await consent((trusted ? "Trust " : "Pair ") + name + "?",
                "Check that both devices show the same number.\n\n" + req.Code +
                "\n\n" + details + "\n\nSession limit  ·  " + DurationLabel(Minutes) + "\nConnection  ·  " + Scope);
            if (!yes || stopped != 0 || Locked || ctx.RequestAborted.IsCancellationRequested)
            {
                log("Pairing ended. Use New pairing code to try again.");
                return Results.StatusCode(403);
            }
            lock (gate)
            {
                if (stopped != 0 || Locked || clients.Count >= 4) return Results.Conflict();
                var entry = trusted ? options!.Store.Trust(name, Scope, req.PublicKey!) : null;
                log((trusted ? "Trusted and paired " : "Paired ") + name);
                return Issue(name, entry);
            }
        }
        finally { Interlocked.Exchange(ref confirming, 0); }
    }
    public static string DurationLabel(int minutes) => minutes < 60 ? minutes + " minutes" :
        minutes == 60 ? "1 hour" : minutes < 1440 ? (minutes / 60) + " hours" :
        minutes == 1440 ? "1 day" : (minutes / 1440) + " days";
    private IResult Issue(string name, TrustedDevice? entry)
    {
        var expiry = DateTimeOffset.UtcNow.AddMinutes(Minutes);
        if (entry != null && entry.Until < expiry) expiry = entry.Until;
        var c = new Client { Name = name, Token = Secret(), Expires = expiry, DeviceId = entry?.Id, Inbox = new(root, cache, log) };
        clients[c.Token] = c;
        return Results.Ok(new PairReply(c.Token, Environment.MachineName, expiry.ToUnixTimeMilliseconds(), entry?.Id, entry?.Until.ToUnixTimeMilliseconds() ?? 0));
    }
    private TrustedDevice? FindDevice(string? id) =>
        id?.Length == 32 ? options?.Store.Devices.FirstOrDefault(x => x.Id == id && x.Scope == Scope) : null;

    private IResult Challenge(ChallengeRequest request)
    {
        lock (gate)
        {
            if (!Available) return Results.Conflict();
            var entry = FindDevice(request.Id);
            if (entry == null) return Results.Unauthorized();
            string challenge = "DeskPilot-v2/" + Pin + "/" + entry.Id + "/" + Secret();
            challenges[entry.Id] = (challenge, DateTimeOffset.UtcNow.AddSeconds(60));
            return Results.Ok(new { challenge });
        }
    }

    private IResult Resume(ReconnectRequest request)
    {
        lock (gate)
        {
            if (!Available) return Results.Conflict();
            var entry = FindDevice(request.Id);
            if (entry == null || !challenges.Remove(entry.Id, out var challenge) || challenge.Until <= DateTimeOffset.UtcNow ||
                !DeviceStore.Verify(entry, challenge.Text, request.Signature)) return Results.Unauthorized();
            foreach (var old in Clients.Where(c => c.DeviceId == entry.Id)) Disconnect(old);
            if (clients.Count >= 4) return Results.Conflict();
            log("Trusted phone reconnected · " + entry.Name);
            return Issue(entry.Name, entry);
        }
    }

    static Client Who(HttpContext ctx) => (Client)ctx.Items["client"]!;
    void Routes()
    {
        server.Use(async (ctx, next) =>
        {
            ctx.Response.Headers.CacheControl = "no-store";
            if (ctx.Request.Headers.ContainsKey("Origin") || stopped != 0) { ctx.Response.StatusCode = 403; return; }
            if (!ctx.Request.Path.Equals("/pair") && !ctx.Request.Path.Equals("/trusted/challenge") && !ctx.Request.Path.Equals("/trusted/resume"))
            {
                var auth = ctx.Request.Headers.Authorization.ToString();
                if (auth.Length != 71 || !auth.StartsWith("Bearer ", StringComparison.Ordinal) || !clients.TryGetValue(auth[7..], out var client) || !Connected(client))
                {
                    ctx.Response.StatusCode = 401; return;
                }
                ctx.Items["client"] = client; Interlocked.Exchange(ref client.Seen, Environment.TickCount64);
                if (ctx.Request.Path.StartsWithSegments("/files") || ctx.Request.Path.StartsWithSegments("/uploads"))
                {
                    var signal = Volatile.Read(ref filesOn).Token;
                    if (!Allow.Files) { ctx.Response.StatusCode = 403; return; }
                    ctx.Response.RegisterForDispose(client.Ended.Token.Register(ctx.Abort));
                    ctx.Response.RegisterForDispose(signal.Register(ctx.Abort));
                }
            }
            try { await next(); }
            catch (OperationCanceledException) when (ctx.RequestAborted.IsCancellationRequested) { }
            catch (Exception e) when (!ctx.Response.HasStarted)
            {
                ctx.Response.StatusCode = e is InvalidDataException or BadHttpRequestException ? 400 : 503;
                await ctx.Response.WriteAsJsonAsync(new { message = e is InvalidDataException ? e.Message : "Request could not be completed." });
            }
        });
        server.MapPost("/pair", Pair);
        server.MapPost("/trusted/challenge", Challenge);
        server.MapPost("/trusted/resume", Resume);
        server.MapPost("/end", (HttpContext h) => { Disconnect(Who(h)); return Results.Ok(new { ok = true }); });
        server.MapPost("/leave", (HttpContext h) => { Revoke(Who(h)); return Results.Ok(new { ok = true }); });
        server.MapGet("/state", (HttpContext h) =>
        {
            var c = Who(h);
            return Results.Ok(new
            {
                name = Environment.MachineName,
                stats = stats.Sample(),
                rights = Allow,
                available = Available,
                displays = Allow.Screen && Available ? Hardware.Displays() : Array.Empty<object>(),
                offers = Allow.Files ? Outbox.Offers : Array.Empty<Offer>(),
                note = Allow.Notes ? c.Note : "",
                bell = c.Bell
            });
        });
        server.MapGet("/frame", async (HttpContext h, int display, int width, int quality) =>
        {
            if (!Available || !Allow.Screen) return Results.StatusCode(403);
            if (!frames.Wait(0)) return Results.StatusCode(429);
            try
            {
                var bytes = await Task.Run(() => Hardware.Snapshot(display, width, quality), h.RequestAborted);
                return Available && Allow.Screen && Connected(Who(h)) ? Results.File(bytes, "image/jpeg") : Results.StatusCode(403);
            }
            finally { frames.Release(); }
        });
        server.MapGet("/sound", async (HttpContext h) =>
        {
            var c = Who(h);
            bool Can() => Available && Allow.Audio && Connected(c);
            if (!Can() || !audio.Wait(0)) { h.Response.StatusCode = 403; return; }
            try { await Hardware.Audio(h, Can); } finally { audio.Release(); }
        });
        server.MapPost("/control", (Command cmd, HttpContext h) =>
        {
            if (!Allow.Input || !Available || !Connected(Who(h))) return Results.StatusCode(403);
            Hardware.Control(cmd);
            return Results.Ok(new { ok = true });
        });
        server.MapPost("/power", async (Command cmd, HttpContext h) =>
        {
            if (!Allow.Power || !Available || cmd.Action is not ("lock" or "restart" or "shutdown" or "sleep" or "hibernate")) return Results.StatusCode(403);
            if (lastPower > 0 && Environment.TickCount64 - lastPower < 30000) return Results.StatusCode(429);
            if (Interlocked.CompareExchange(ref confirming, 1, 0) != 0) return Results.Conflict();
            try
            {
                lastPower = Environment.TickCount64;
                var c = Who(h);
                if (!await consent("Allow " + cmd.Action + "?", c.Name + " requested this power action. Save your work before approving.") ||
                    !Allow.Power || !Connected(c) || Locked || h.RequestAborted.IsCancellationRequested) return Results.StatusCode(403);
                log("Approved " + cmd.Action);
                return Results.Ok(new { ok = Hardware.Power(cmd.Action) });
            }
            finally { Interlocked.Exchange(ref confirming, 0); }
        });
        server.MapPost("/note", (TextNote note, HttpContext h) =>
        {
            if (!Allow.Notes || !Available) return Results.StatusCode(403);
            if (note.Text == null || note.Text.Length > 8192) return Results.BadRequest();
            receive(Who(h).Name, note.Text); return Results.Ok(new { ok = true });
        });
        server.MapGet("/files/{id}", (string id, HttpContext ctx) => Allow.Files ? Outbox.Fetch(id, ctx) : Results.StatusCode(403));
        server.MapPost("/uploads", async (Incoming info, HttpContext h) =>
        {
            if (!Allow.Files) return Results.StatusCode(403);
            return Results.Ok(await Who(h).Inbox.BeginAsync(info, h.RequestAborted));
        });
        server.MapPost("/uploads/{id}", async (string id, long offset, HttpContext h) =>
        {
            if (!Allow.Files) return Results.StatusCode(403);
            return Results.Ok(await Who(h).Inbox.AppendAsync(id, offset, h.Request.Body, h.Request.ContentLength, h.RequestAborted));
        });
    }
    public async ValueTask DisposeAsync()
    {
        if (Interlocked.Exchange(ref stopped, 1) != 0) return;
        internet?.Dispose();
        CancelInvite();
        var all = Clients;
        clients.Clear();
        foreach (var c in all) c.Ended.Cancel();
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(2));
        try { await server.StopAsync(timeout.Token); } catch (OperationCanceledException) { }
        await server.DisposeAsync();
        foreach (var c in all) await c.Inbox.CloseAsync();
        await Outbox.CloseAsync();
        certificate.Dispose();
    }
}
