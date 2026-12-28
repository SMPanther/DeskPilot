using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace DeskPilot;

// Rank only private unicast addresses. Sharing always binds to a single user-visible address.
public static class NetworkPicker
{
    public enum Kind { Wifi, Lan, LocalOnly, Vpn, VirtualOnly }
    public record Option(NetworkInterface Adapter, IPAddress Address, Kind Type, bool Gateway)
    {
        public override string ToString()
        {
            string suffix = Type switch
            {
                Kind.VirtualOnly => "   ·   Virtual",
                Kind.Vpn => "   ·   VPN",
                _ => ""
            };
            return $"{Adapter.Name}   ·   {Address}{suffix}";
        }
    }

    public static Kind? Classify(NetworkInterfaceType type, string description, IPAddress address, bool gateway)
    {
        if (type == NetworkInterfaceType.Loopback || address.AddressFamily != AddressFamily.InterNetwork)
            return null;
        var b = address.GetAddressBytes();
        bool carrier = b[0] == 100 && b[1] >= 64 && b[1] < 128;
        if (!carrier && b[0] != 10 && !(b[0] == 192 && b[1] == 168) &&
            !(b[0] == 172 && b[1] >= 16 && b[1] <= 31)) return null;

        bool Has(string text) => description.Contains(text, StringComparison.OrdinalIgnoreCase);
        if (carrier || type is NetworkInterfaceType.Tunnel or NetworkInterfaceType.Ppp ||
            Has("Tailscale") || Has("WireGuard") || Has("ZeroTier") || Has("VPN")) return Kind.Vpn;
        if (Has("host-only") || Has("host only") || Has("VirtualBox") ||
            !gateway && (Has("VMware") || Has("Hyper-V") || Has("vEthernet") || Has("WSL")))
            return Kind.VirtualOnly;
        if (type == NetworkInterfaceType.Wireless80211) return Kind.Wifi;
        return gateway ? Kind.Lan : Kind.LocalOnly;
    }

    public static int Priority(Kind type, bool gateway) => type switch
    {
        Kind.Wifi when gateway => 0,
        Kind.Lan => 1,
        Kind.Wifi => 2,
        Kind.LocalOnly => 3,
        Kind.Vpn => 4,
        _ => 5
    };

    private static uint Bits(IPAddress ip) =>
        System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(ip.GetAddressBytes());

    public static Option[] Available()
    {
        List<Option> choices = new();
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up) continue;
            try
            {
                var properties = adapter.GetIPProperties();
                var gateways = properties.GatewayAddresses.Select(g => g.Address)
                    .Where(a => a.AddressFamily == AddressFamily.InterNetwork && !a.Equals(IPAddress.Any)).ToArray();
                foreach (var entry in properties.UnicastAddresses)
                {
                    var address = entry.Address;
                    if (address.AddressFamily != AddressFamily.InterNetwork ||
                        entry.DuplicateAddressDetectionState is DuplicateAddressDetectionState.Duplicate or
                        DuplicateAddressDetectionState.Invalid or DuplicateAddressDetectionState.Tentative) continue;
                    uint mask = Bits(entry.IPv4Mask);
                    bool gateway = gateways.Any(g => (Bits(g) & mask) == (Bits(address) & mask));
                    var type = Classify(adapter.NetworkInterfaceType, adapter.Name + " " + adapter.Description, address, gateway);
                    if (type.HasValue) choices.Add(new Option(adapter, address, type.Value, gateway));
                }
            }
            catch (NetworkInformationException) { /* Adapter was disconnected during enumeration. */ }
        }
        return choices.OrderBy(x => Priority(x.Type, x.Gateway)).ThenBy(x => x.Adapter.Name)
            .ThenBy(x => x.Address.ToString()).ToArray();
    }
}
