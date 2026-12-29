<p align="center">
  <img src="docs/logo.png" width="88" height="88" alt="DeskPilot paper plane">
</p>
<h1 align="center">DeskPilot</h1>
<p align="center">
  Control Windows from Android over Wi-Fi or the internet. Move files in either direction with <strong>BlinkDrop</strong>.
</p>
<p align="center">
  <a href="https://github.com/SMPanther/DeskPilot/actions/workflows/ci.yml"><img src="https://github.com/SMPanther/DeskPilot/actions/workflows/ci.yml/badge.svg" alt="Build and test"></a>
  <a href="https://github.com/SMPanther/DeskPilot/releases/latest"><img src="https://img.shields.io/github/v/release/SMPanther/DeskPilot?color=4663ea" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Windows-10%20%2F%2011%20x64-3354c5" alt="Windows 10 or 11 x64">
  <img src="https://img.shields.io/badge/Android-10%2B-087b64" alt="Android 10 or newer">
</p>

## Download

You need both apps. Start DeskPilot on the PC and use your phone to scan the pairing code. Sharing starts off and Windows asks you to approve each device.

| Device | Latest build | Before you install |
| --- | --- | --- |
| Windows 10 or 11 x64 | **[Download the portable EXE](https://github.com/SMPanther/DeskPilot/releases/latest/download/DeskPilot-Windows-x64.exe)** | Includes .NET. The EXE is unsigned, so Windows may show an unknown publisher warning. |
| Android 10 or newer | **[Download the signed APK](https://github.com/SMPanther/DeskPilot/releases/latest/download/DeskPilot-Android.apk)** | One APK for supported phones and tablets. |

[Latest release](https://github.com/SMPanther/DeskPilot/releases/latest) · [SHA-256 checksums](https://github.com/SMPanther/DeskPilot/releases/latest/download/SHA256SUMS.txt) · [Source ZIP](https://github.com/SMPanther/DeskPilot/releases/latest/download/DeskPilot-source.zip) · [Changelog](CHANGELOG.md)

<p align="center">
  <img src="docs/desktop.png" alt="DeskPilot showing the pairing panel and permission switches on Windows" width="100%">
</p>
<p align="center">
  <img src="docs/android-pair.png" alt="Pairing on Android" width="23%">
  <img src="docs/android.png" alt="System activity and playback controls" width="23%">
  <img src="docs/remote.png" alt="Remote desktop and touchpad" width="23%">
  <img src="docs/blinkdrop.png" alt="BlinkDrop file transfer" width="23%">
</p>

## Pair your phone

1. Install 2.0 on both devices. On Windows choose **Local network** for home Wi-Fi or **Internet · Beta** for another network or mobile data.
2. Pick **Session duration** and click **Start pairing**. Confirm the Internet prompt if shown.
3. On Android leave trust off for a single session, or select **Trust this phone for 30 days**. Tap **Scan pairing code**.
4. Compare the six digits and approve the request on Windows. Enable only the permissions you need in **Overview**.

**Away from home?** Pair in Internet mode before leaving. Keep the PC awake with sharing on. Internet mode uses [Iroh](https://docs.iroh.computer/add-a-relay) for discovery and encrypted connections. Direct connections can fall back to public test relays. Availability and speed vary, especially for screen sharing and large files. No VPN, account or port forwarding is needed. See [networks and privacy](docs/PRIVACY.md).

**Returning to a PC?** Choose **Reconnect** on a trusted phone while the PC is sharing in the same mode and unlocked. Change session lengths from 15 minutes to 7 days before starting sharing. **Stop sharing** ends all sessions. **Trusted phones → Forget** removes a phone’s ability to reconnect.

**No approval window?** Scan a fresh code for the selected mode. For Local network, check that you selected the right Wi-Fi or Ethernet adapter. [Troubleshoot pairing](docs/USER_GUIDE.md#no-approval-appears-on-the-pc).

**Windows runtime** — Internet mode uses the x64 Visual C++ v14 runtime. If Windows reports a missing VCRUNTIME140.dll, use the [official Microsoft redistributable](https://learn.microsoft.com/en-us/cpp/windows/latest-supported-vc-redist?view=msvc-170).

## What you can do

- **Use your PC from the couch.** Choose a monitor, zoom in, tap to click, scroll with two fingers and type into the active window.
- **Present or play media.** Navigate slides, pause playback, adjust volume or listen to PC audio on the phone.
- **Send files with BlinkDrop.** Drag a folder onto the Windows app or share files from Android. Pause, resume and retry within a running session. DeskPilot verifies file contents with SHA-256.
- **Share text and links.** Choose what to send and when to copy it. The apps leave the rest of the clipboard alone.
- **Check system activity.** View CPU, RAM, storage and network traffic. Power requests require confirmation at the PC.

## Access and limits

The Windows permission switches apply to every paired phone. Desktop viewing, input, audio and power requests start disabled. BlinkDrop and text sharing are enabled after approval. **Input access lets someone operate applications on your unlocked PC.** Pair only devices you trust. Revoke individual phones from Overview.

The 2.0 tests covered local and relay-only connections with a Windows host, the Android protocol client, generated files and simulated phone layouts. Physical Android camera pairing, live input, audio and mobile network changes still need field testing.

## Guides and support

[User guide](docs/USER_GUIDE.md) · [Privacy](docs/PRIVACY.md) · [Build and test](docs/BUILDING.md) · [Dependencies](docs/THIRD_PARTY.md) · [Contributing](CONTRIBUTING.md)

[Report a bug](https://github.com/SMPanther/DeskPilot/issues/new?template=bug.yml) · [Suggest a feature](https://github.com/SMPanther/DeskPilot/issues/new?template=feature.yml) · [Report a security issue privately](SECURITY.md)
