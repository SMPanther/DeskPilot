using System.Collections.Concurrent;

namespace DeskPilot;

public sealed record Offer(string Id, string Name, string Folder, long Bytes, string Sha256);
public sealed record Incoming(string Name, string? Folder, long Bytes, string Sha256);
public sealed record ProgressInfo(string Id, long Next, bool Done, string Name);

/// A phone can only fetch an offered snapshot or append to a pending transfer it started.
public sealed class BlinkDrop
{
    private record Shared(Offer Info, string Path, DateTime Modified) { public readonly CancellationTokenSource Removed = new(); }
    private readonly ConcurrentDictionary<string, Shared> shared = new();
    private readonly Dictionary<string, Pending> pending = new();
    private readonly SemaphoreSlim serial = new(1, 1);
    private readonly Action<string> log;
    private readonly string temporary;
    public string Folder { get; }
    public BlinkDrop(string folder, string temp, Action<string> log)
    {
        Folder = Path.GetFullPath(folder);
        this.log = log;
        temporary = Path.Combine(temp, "session-" + Guid.NewGuid().ToString("N"));
    }
    private sealed class Pending(Incoming info, string key, string file)
    {
        public Incoming Info = info;
        public string Key = key, File = file, Id = Guid.NewGuid().ToString("N"), Name = info.Name;
        public long Offset;
        public bool Done;
        public ProgressInfo Status => new(Id, Offset, Done, Name);
    }
    public Offer[] Offers => shared.Values.Select(s => s.Info).OrderBy(o => o.Folder).ThenBy(o => o.Name).ToArray();
    public void Withdraw(string id) { if (shared.TryRemove(id, out var entry)) entry.Removed.Cancel(); }
    public void Clear() { foreach (var id in shared.Keys) Withdraw(id); }
    public static string SafeName(string? value)
    {
        string n = (value ?? "").Trim().Normalize();
        if (n.Length is < 1 or > 180 || n is "." or ".." || n.EndsWith('.') ||
          n.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 || n.Any(char.IsControl) ||
          System.Text.RegularExpressions.Regex.IsMatch(n, @"^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\.|$)", System.Text.RegularExpressions.RegexOptions.IgnoreCase))
            throw new InvalidDataException("Choose a compatible filename.");
        return n;
    }
    public static string[] Parts(string? folder)
    {
        if (string.IsNullOrWhiteSpace(folder)) return Array.Empty<string>();
        string[] parts = folder.Replace('\\', '/').Split('/');
        if (parts.Length > 12) throw new InvalidDataException("Folder nesting exceeds 12 levels.");
        return parts.Select(SafeName).ToArray();
    }
    private static async Task<string> Digest(string file, CancellationToken ct)
    {
        await using var input = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.Read, 131072, true);
        return Convert.ToHexString(await SHA256.HashDataAsync(input, ct)).ToLowerInvariant();
    }
    public async Task<Offer> ShareAsync(string path, string relative = "", CancellationToken ct = default)
    {
        var info = new FileInfo(path);
        if (!info.Exists || info.Attributes.HasFlag(FileAttributes.ReparsePoint) || shared.Count >= 500)
            throw new InvalidDataException("Use regular files, up to 500.");
        var stamp = info.LastWriteTimeUtc;
        var offer = new Offer(Guid.NewGuid().ToString("N"), SafeName(info.Name), string.Join('/', Parts(relative)), info.Length, await Digest(info.FullName, ct));
        ct.ThrowIfCancellationRequested();
        shared[offer.Id] = new(offer, info.FullName, stamp);
        return offer;
    }
    public IResult Fetch(string id, HttpContext ctx)
    {
        if (!shared.TryGetValue(id, out var src)) return Results.NotFound();
        var meta = new FileInfo(src.Path);
        if (!meta.Exists || meta.LastWriteTimeUtc != src.Modified || meta.Length != src.Info.Bytes || meta.Attributes.HasFlag(FileAttributes.ReparsePoint))
            return Results.Conflict();
        ctx.Response.RegisterForDispose(src.Removed.Token.Register(ctx.Abort));
        return Results.File(src.Path, "application/octet-stream", enableRangeProcessing: true);
    }
    public async Task<ProgressInfo> BeginAsync(Incoming info, CancellationToken ct)
    {
        var name = SafeName(info.Name);
        var folder = string.Join('/', Parts(info.Folder));
        if (info.Bytes < 0 || info.Sha256?.Length != 64 || !info.Sha256.All(Uri.IsHexDigit)) throw new InvalidDataException("Invalid file details.");
        await serial.WaitAsync(ct);
        try
        {
            string key = folder + "\n" + name + "\n" + info.Sha256 + "\n" + info.Bytes;
            var found = pending.Values.FirstOrDefault(j => j.Key == key);
            if (found != null) return found.Status;
            if (pending.Count >= 1000 || pending.Values.Count(j => !j.Done) >= 16) throw new InvalidDataException("Finish outstanding transfers first.");
            Directory.CreateDirectory(temporary);
            var drive = new DriveInfo(Path.GetPathRoot(temporary)!);
            if (info.Bytes > drive.AvailableFreeSpace - 67108864) throw new InvalidDataException("Insufficient free space.");
            var job = new Pending(info, key, Path.Combine(temporary, Guid.NewGuid().ToString("N") + ".part"));
            using (File.Create(job.File)) { }
            pending[job.Id] = job;
            if (info.Bytes == 0) await FinishAsync(job, ct);
            return job.Status;
        }
        finally { serial.Release(); }
    }
    public async Task<ProgressInfo> AppendAsync(string id, long at, Stream source, long? length, CancellationToken ct)
    {
        if (length is null or <= 0 or > 2097152) throw new InvalidDataException("Invalid chunk.");
        await serial.WaitAsync(ct);
        try
        {
            if (!pending.TryGetValue(id, out var job)) throw new InvalidDataException("Unknown transfer.");
            if (job.Done || at != job.Offset) return job.Status;
            if (length > job.Info.Bytes - job.Offset) throw new InvalidDataException("Unexpected length.");
            byte[] bytes = new byte[(int)length.Value];
            await source.ReadExactlyAsync(bytes, ct);
            await using (var output = new FileStream(job.File, FileMode.Open, FileAccess.Write, FileShare.None, 65536, true))
            {
                output.Position = job.Offset;
                await output.WriteAsync(bytes, ct);
                output.SetLength(output.Position);
            }
            job.Offset += length.Value;
            if (job.Offset == job.Info.Bytes) await FinishAsync(job, ct);
            return job.Status;
        }
        finally { serial.Release(); }
    }
    private async Task FinishAsync(Pending job, CancellationToken ct)
    {
        try
        {
            if (!string.Equals(await Digest(job.File, ct), job.Info.Sha256, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("Integrity check failed.");
            string dest = Folder;
            foreach (string piece in new[] { "" }.Concat(Parts(job.Info.Folder)))
            {
                dest = Path.Combine(dest, piece);
                var dir = Directory.CreateDirectory(dest);
                if (dir.Attributes.HasFlag(FileAttributes.ReparsePoint)) throw new InvalidDataException("Choose a regular destination folder.");
            }
            var name = SafeName(job.Info.Name);
            for (int n = 0; n < 10000; n++)
            {
                ct.ThrowIfCancellationRequested();
                var candidate = n == 0 ? name : Path.GetFileNameWithoutExtension(name) + " (" + n + ")" + Path.GetExtension(name);
                var target = Path.Combine(dest, candidate);
                try
                {
                    File.Move(job.File, target, false);
                    job.Done = true; job.Name = candidate;
                    log("Received " + candidate);
                    return;
                }
                catch (IOException) when (File.Exists(target)) { }
            }
            throw new IOException("Too many copies.");
        }
        catch { pending.Remove(job.Id); File.Delete(job.File); throw; }
    }
    public async Task CloseAsync()
    {
        await serial.WaitAsync();
        try
        {
            Clear();
            foreach (var p in pending.Values) if (!p.Done) try { File.Delete(p.File); } catch (IOException) { }
            pending.Clear();
            if (Directory.Exists(temporary)) try { Directory.Delete(temporary, false); } catch (IOException) { }
        }
        finally { serial.Release(); }
    }
}
