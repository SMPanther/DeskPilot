using System.Security.Cryptography.X509Certificates;
using System.Text.Json;

namespace DeskPilot;

public sealed record TrustedDevice(string Id, string Name, string Scope, string PublicKey, DateTimeOffset Until);
public sealed record StartOptions(DeviceStore Store, bool Internet, int Minutes);
public sealed record ChallengeRequest(string Id);
public sealed record ReconnectRequest(string Id, string Signature);

// Contains no Windows login credentials or active session tokens. Each set of keys
// belongs to the interactive Windows user and never goes into a release archive.
public sealed class DeviceStore
{
    private sealed class Data
    {
        public byte[] Seed { get; set; } = RandomNumberGenerator.GetBytes(32);
        public Dictionary<string, byte[]> Certificates { get; set; } = new();
        public List<TrustedDevice> Devices { get; set; } = new();
        public int Minutes { get; set; } = 480;
    }
    private readonly string path;
    private readonly object gate = new();
    private Data data;
    public static readonly int[] Durations = { 15, 60, 240, 480, 1440, 4320, 10080 };
    public DeviceStore(string directory)
    {
        Directory.CreateDirectory(directory);
        path = Path.Combine(directory, "pairing.v2");
        data = Read();
    }
    private Data Read()
    {
        if (!File.Exists(path)) return new Data();
        var bytes = ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
        try { return JsonSerializer.Deserialize<Data>(bytes) ?? throw new InvalidDataException("Invalid pairing store."); }
        finally { CryptographicOperations.ZeroMemory(bytes); }
    }
    private void Save()
    {
        var tmp = path + "." + Guid.NewGuid().ToString("N");
        var bytes = JsonSerializer.SerializeToUtf8Bytes(data);
        try
        {
            File.WriteAllBytes(tmp, ProtectedData.Protect(bytes, null, DataProtectionScope.CurrentUser));
            File.Move(tmp, path, true);
        }
        catch { data = Read(); throw; }
        finally { CryptographicOperations.ZeroMemory(bytes); File.Delete(tmp); }
    }

    public byte[] Seed { get { lock (gate) return data.Seed.ToArray(); } }
    public int Minutes
    {
        get { lock (gate) return Durations.Contains(data.Minutes) ? data.Minutes : 480; }
        set
        {
            if (!Durations.Contains(value)) throw new ArgumentOutOfRangeException(nameof(value));
            lock (gate) { if (data.Minutes != value) { data.Minutes = value; Save(); } }
        }
    }
    public TrustedDevice[] Devices
    {
        get { lock (gate) return data.Devices.Where(d => d.Until > DateTimeOffset.UtcNow).OrderByDescending(d => d.Until).ToArray(); }
    }
    public void Remove(string id)
    {
        lock (gate) { if (data.Devices.RemoveAll(d => d.Id == id) > 0) Save(); }
    }
    public TrustedDevice Trust(string name, string scope, string publicKey)
    {
        lock (gate)
        {
            data.Devices.RemoveAll(d => d.Until <= DateTimeOffset.UtcNow || (d.Scope == scope && d.PublicKey == publicKey));
            if (data.Devices.Count >= 20) throw new InvalidDataException("Remove an old trusted phone before adding another.");
            var entry = new TrustedDevice(Guid.NewGuid().ToString("N"), name, scope, publicKey, DateTimeOffset.UtcNow.AddDays(30));
            data.Devices.Add(entry); Save(); return entry;
        }
    }
    public static bool ValidKey(string value)
    {
        if (value.Length is < 80 or > 240) return false;
        try
        {
            using var key = ECDsa.Create();
            var raw = Convert.FromBase64String(value);
            key.ImportSubjectPublicKeyInfo(raw, out var read);
            return read == raw.Length && key.ExportParameters(false).Curve.Oid.Value == ECCurve.NamedCurves.nistP256.Oid.Value;
        }
        catch (Exception ex) when (ex is FormatException or CryptographicException or ArgumentException) { return false; }
    }
    public static bool Verify(TrustedDevice device, string challenge, string signature)
    {
        if (string.IsNullOrEmpty(signature) || signature.Length > 160) return false;
        try
        {
            using var key = ECDsa.Create();
            key.ImportSubjectPublicKeyInfo(Convert.FromBase64String(device.PublicKey), out _);
            return key.VerifyData(Encoding.UTF8.GetBytes(challenge), Convert.FromBase64String(signature),
                HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
        }
        catch (Exception ex) when (ex is FormatException or CryptographicException or ArgumentException) { return false; }
    }

    public X509Certificate2 GetCertificate(string scope, IPAddress address)
    {
        lock (gate)
        {
            if (data.Certificates.TryGetValue(scope, out var raw))
            {
                var current = new X509Certificate2(raw, "", X509KeyStorageFlags.UserKeySet);
                if (current.NotAfter.ToUniversalTime() > DateTime.UtcNow.AddDays(31)) return current;
                current.Dispose(); data.Devices.RemoveAll(x => x.Scope == scope);
            }
            using var fresh = CreateCertificate(address);
            var pfx = fresh.Export(X509ContentType.Pfx, "");
            data.Certificates[scope] = pfx;
            Save();
            return new X509Certificate2(pfx, "", X509KeyStorageFlags.UserKeySet);
        }
    }

    public static X509Certificate2 CreateCertificate(IPAddress ip)
    {
        using var pair = RSA.Create(2048);
        var cert = new CertificateRequest("CN=DeskPilot", pair, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        var names = new SubjectAlternativeNameBuilder();
        names.AddIpAddress(ip);
        cert.CertificateExtensions.Add(names.Build());
        cert.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        cert.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection { new Oid("1.3.6.1.5.5.7.3.1") }, false));
        return cert.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-5), DateTimeOffset.UtcNow.AddYears(2));
    }
}
