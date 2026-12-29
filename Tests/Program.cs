using System.Net;
using System.Net.Http.Json;
using System.Security.Cryptography;
using DeskPilot;
using System.Text.Json;

if (args.Contains("--check-network"))
{
    var selected = NetworkPicker.Available().FirstOrDefault();
    Console.WriteLine("Preferred adapter type: " + selected?.Type);
    Console.WriteLine("Has local gateway: " + selected?.Gateway);
    return;
}
var root = Directory.CreateTempSubdirectory("DeskPilot-tests-").FullName;
var folder = Path.Combine(root, "received");
void Check(bool ok, string label)
{
    if (!ok) throw new Exception(label);
    Console.WriteLine("PASS  " + label);
}
void CheckNetworkOrder()
{
    const System.Net.NetworkInformation.NetworkInterfaceType wifi = System.Net.NetworkInformation.NetworkInterfaceType.Wireless80211;
    const System.Net.NetworkInformation.NetworkInterfaceType ethernet = System.Net.NetworkInformation.NetworkInterfaceType.Ethernet;
    var physical = NetworkPicker.Classify(wifi, "Wireless LAN", IPAddress.Parse("192.168.10.12"), true);
    var hostOnly = NetworkPicker.Classify(ethernet, "VirtualBox Host-Only Ethernet Adapter", IPAddress.Parse("192.168.88.1"), false);
    var vpn = NetworkPicker.Classify(ethernet, "Tailscale", IPAddress.Parse("100.88.1.2"), false);
    Check(physical == NetworkPicker.Kind.Wifi && hostOnly == NetworkPicker.Kind.VirtualOnly &&
        NetworkPicker.Priority(physical.Value, true) < NetworkPicker.Priority(hostOnly.Value, false),
        "Routed Wi-Fi takes priority over a host-only adapter");
    Check(NetworkPicker.Priority(NetworkPicker.Kind.Lan, true) < NetworkPicker.Priority(NetworkPicker.Kind.Wifi, false),
        "Routed Ethernet takes priority over disconnected Wi-Fi routes");
    Check(vpn == NetworkPicker.Kind.Vpn && NetworkPicker.Priority(vpn.Value, false) < NetworkPicker.Priority(hostOnly!.Value, false),
        "VPN stays selectable before virtual-only networks");
    Check(NetworkPicker.Classify(wifi, "Wireless LAN", IPAddress.Parse("203.0.113.9"), true) == null,
        "No public address added");
}
CheckNetworkOrder();
var approved = false;
string note = "";
var activity = new System.Collections.Concurrent.ConcurrentQueue<string>();
var directory = Path.Combine(root, "profile");
var store = new DeviceStore(directory);
store.Minutes = 15;
Check(new DeviceStore(directory).Minutes == 15, "Session duration persists");
bool relayTest = args.Contains("--relay");
await using var host = new Session(IPAddress.Loopback, null, folder, root,
    (title, detail) => Task.FromResult(approved && detail.Contains("806502")), activity.Enqueue, (_, msg) => note = msg, 0, new StartOptions(store, relayTest, 15));
await host.StartAsync();
using var handler = new HttpClientHandler();
handler.ServerCertificateCustomValidationCallback = (_, cert, _, _) => cert != null &&
   cert.GetCertHashString(HashAlgorithmName.SHA256).Equals(host.Pin, StringComparison.OrdinalIgnoreCase);
using var receiver = relayTest ? InternetLink.TestClient(host.Invite.Split("peer=")[1], true) : null;
if (relayTest) Console.WriteLine("Waiting for the relay-only HTTPS test.");
using var client = new HttpClient(handler) { BaseAddress = new Uri("https://127.0.0.1:" + (receiver?.LocalPort ?? host.Port)) };
if (relayTest)
{
    for (var attempt = 0; attempt < 4; attempt++)
    {
        try { using var result = await client.GetAsync("/state"); Check(result.StatusCode == HttpStatusCode.Unauthorized, "Relay reached the private HTTPS fixture"); break; }
        catch (HttpRequestException) when (attempt < 3) { await Task.Delay(2500); }
    }
}
Task<HttpResponseMessage> Pair(string key) => client.PostAsJsonAsync("/pair", new PairRequest(key, "DeskPilot test", "806502"));
Check((await client.GetAsync("/state")).StatusCode == HttpStatusCode.Unauthorized, "Unpaired requests require authorization");
Check((await Pair(host.Invite.Split("key=")[1].Split('&')[0])).StatusCode == HttpStatusCode.Forbidden, "Host denial respected");
Check(activity.Any(s => s.StartsWith("Pairing request received")) && activity.All(s => !s.Contains("806502")),
    "Request arrival is recorded without the six digits");
host.Rotate(); approved = true;
var key = host.Invite.Split("key=")[1].Split('&')[0];
var res = await Pair(key);
var login = (await res.Content.ReadFromJsonAsync<PairReply>())!;
Check(login.Token.Length == 64 && login.Expires > DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), "Approved one-time QR pairing over HTTPS");
Check(login.DeviceId == null && store.Devices.Length == 0 && Math.Abs(login.Expires - DateTimeOffset.UtcNow.AddMinutes(15).ToUnixTimeMilliseconds()) < 20000, "Temporary session uses the configured expiry");
Check((await Pair(key)).StatusCode == HttpStatusCode.Unauthorized, "Invite consumed");
client.DefaultRequestHeaders.Authorization = new("Bearer", login.Token);
Check((await client.GetAsync("/state")).IsSuccessStatusCode, "Dashboard");
Check((await client.GetAsync("/frame?display=0&width=640&quality=50")).StatusCode == HttpStatusCode.Forbidden, "Screen disabled by default");
Check((await client.PostAsJsonAsync("/control", new Command("test"))).StatusCode == HttpStatusCode.Forbidden, "Input permission gate");
Check((await client.PostAsJsonAsync("/note", new TextNote("A note"))).IsSuccessStatusCode && note == "A note", "Text handoff");
var data = RandomNumberGenerator.GetBytes(relayTest ? 1100000 : 3400123);
var file = Path.Combine(root, "report.bin");
await File.WriteAllBytesAsync(file, data);
var offer = await host.Outbox.ShareAsync(file, "Trip");
var request = new HttpRequestMessage(HttpMethod.Get, "/files/" + offer.Id);
request.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(1048576, null);
var response = await client.SendAsync(request);
Check(response.StatusCode == HttpStatusCode.PartialContent && (await response.Content.ReadAsByteArrayAsync()).SequenceEqual(data.Skip(1048576)), "PC to phone range resume");
var info = new Incoming(offer.Name, "Trip", offer.Bytes, offer.Sha256);
var dest = Directory.CreateDirectory(Path.Combine(folder, "Trip")).FullName;
File.WriteAllText(Path.Combine(dest, offer.Name), "existing");
async Task<ProgressInfo> Begin() => (await (await client.PostAsJsonAsync("/uploads", info)).Content.ReadFromJsonAsync<ProgressInfo>())!;
var status = await Begin();
while (!status.Done)
{
    int at = (int)status.Next, size = Math.Min(1048576, data.Length - at);
    var chunk = await client.PostAsync("/uploads/" + status.Id + "?offset=" + at, new ByteArrayContent(data, at, size));
    chunk.EnsureSuccessStatusCode();
    status = (await chunk.Content.ReadFromJsonAsync<ProgressInfo>())!;
    if (at == 0) Check((await Begin()).Next == size, "Phone to PC resume cursor");
}
Check(data.SequenceEqual(File.ReadAllBytes(Path.Combine(dest, status.Name))), "Large file hash and bytes");
Check(File.ReadAllText(Path.Combine(dest, "report.bin")) == "existing", "Existing file preserved");
var empty = new Incoming("empty.txt", "", 0, Convert.ToHexString(SHA256.HashData(Array.Empty<byte>())));
Check((await client.PostAsJsonAsync("/uploads", empty)).IsSuccessStatusCode, "Zero-byte transfer");
host.Allow = new Rights(Files: false);
Check((await client.GetAsync("/files/" + offer.Id)).StatusCode == HttpStatusCode.Forbidden, "File permission gate");
host.Revoke(host.Clients.Single());
Check((await client.GetAsync("/state")).StatusCode == HttpStatusCode.Unauthorized, "Device revoked");
client.DefaultRequestHeaders.Authorization = null;
host.Rotate();
using var signer = ECDsa.Create(ECCurve.NamedCurves.nistP256);
var trustRequest = new PairRequest(host.Invite.Split("key=")[1].Split('&')[0], "Personal phone", "806502", Convert.ToBase64String(signer.ExportSubjectPublicKeyInfo()));
var approvedReply = await client.PostAsJsonAsync("/pair", trustRequest);
var trusted = (await approvedReply.Content.ReadFromJsonAsync<PairReply>())!;
var registration = new ChallengeRequest(trusted.DeviceId!);
Check(trusted.DeviceId != null && new DeviceStore(directory).Devices.Single().Id == trusted.DeviceId, "Trusted phone survives store reload");
using (var persisted = new DeviceStore(directory).GetCertificate(host.Scope, IPAddress.Loopback))
    Check(persisted.GetCertHashString(HashAlgorithmName.SHA256).Equals(host.Pin, StringComparison.OrdinalIgnoreCase), "Certificate pin survives restart");
Check(activity.Any(s => s.StartsWith("Trusted and paired")), "Trust is explicit");
host.Locked = true;
Check((await client.PostAsJsonAsync("/trusted/challenge", registration)).StatusCode == HttpStatusCode.Conflict, "New sessions paused while locked");
host.Locked = false;
var challengeResponse = await client.PostAsJsonAsync("/trusted/challenge", registration);
var challenge = (await challengeResponse.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("challenge").GetString()!;
var proof = new ReconnectRequest(trusted.DeviceId!, Convert.ToBase64String(signer.SignData(System.Text.Encoding.UTF8.GetBytes(challenge), HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence)));
var resumed = await client.PostAsJsonAsync("/trusted/resume", proof);
Check(resumed.IsSuccessStatusCode && host.Clients.Length == 1 && host.Clients[0].Token != trusted.Token, "Trusted reconnect issues a fresh session");
Check((await client.PostAsJsonAsync("/trusted/resume", proof)).StatusCode == HttpStatusCode.Unauthorized, "Each challenge is single use");
host.Forget(trusted.DeviceId!);
Check(host.Clients.Length == 0 && new DeviceStore(directory).Devices.Length == 0 &&
    (await client.PostAsJsonAsync("/trusted/challenge", registration)).StatusCode == HttpStatusCode.Unauthorized, "Forget disconnects and removes trust");
if (args.Contains("--android"))
{
    // Loopback only. This fixture never enables desktop access.
    host.Allow = new Rights();
    host.Rotate();
    Directory.CreateDirectory(".work");
    var ticket = ".work/interop.invite";
    try
    {
        var invitation = host.Invite;
        if (receiver != null) invitation = invitation.Split("&peer=")[0].Replace("port=47931", "port=" + receiver.LocalPort);
        await File.WriteAllTextAsync(ticket, invitation);
        for (int i = 0; i < 2400 && note != "Android finished"; i++) await Task.Delay(100);
        Check(note == "Android finished", "Android client integration");
        Check(File.ReadAllBytes(Path.Combine(folder, "phone.bin")).SequenceEqual(data), "Android client file contents");
        await Task.Delay(500);
    }
    finally { File.Delete(ticket); }
}
await host.DisposeAsync();
Directory.Delete(root, true);
Console.WriteLine("All local checks passed.");
