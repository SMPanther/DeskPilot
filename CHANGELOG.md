# Changelog

## [2.0.0](https://github.com/SMPanther/DeskPilot/releases/tag/v2.0.0)

- Use Internet mode to connect across networks without a VPN. The built-in Iroh engine supports direct connections and encrypted relay fallback. Public relays are a beta dependency. Local network remains the default.
- Remember a phone for 30 days with explicit approval on Windows. Reconnect using a device key, review the expiry and forget trusted phones from Windows.
- Choose a session duration between 15 minutes and 7 days. Windows remembers the selection. Stop sharing at any time.
- Add Windows and Android tests for trust, reconnection and file transfers. Build native libraries for all four Android architectures in CI.

Update both apps and pair again for Internet and trusted access. Read the [upgrade and connection guide](docs/USER_GUIDE.md#trusted-phones-and-duration).

## [1.0.1](https://github.com/SMPanther/DeskPilot/releases/tag/v1.0.1)

- Prefer Wi-Fi and Ethernet with a gateway over virtual host-only adapters. Keep private VPN addresses selectable.
- Show the listening address and bring incoming approval requests to the front on Windows. The Activity tab records when a request arrives without recording the six digits.
- Show the Android comparison code only after sending the request over the verified connection. Distinguish unreachable addresses from expired invitations and declined requests.

## [1.0.0](https://github.com/SMPanther/DeskPilot/releases/tag/v1.0.0)

DeskPilot’s first public release pairs a Windows x64 computer with an Android phone or tablet.

- Pair by QR code or invitation, check the six digits on both devices and approve access on the PC.
- View a monitor, zoom in, use a touchpad and keyboard, navigate slides and control media playback.
- Send files and folders in either direction with BlinkDrop. Pause, resume or retry transfers in the same session and verify file contents with SHA-256.
- Share text and links, check PC activity, listen to PC audio and request power actions.
- Use a reachable local network, hotspot or private VPN. Revoke one device or end the entire session from Windows.

See [installation and limitations](docs/USER_GUIDE.md) and [release downloads](https://github.com/SMPanther/DeskPilot/releases/tag/v1.0.0).
