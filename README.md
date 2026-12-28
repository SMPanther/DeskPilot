<p align="center">
  <img src="docs/logo.png" width="88" height="88" alt="DeskPilot paper plane">
</p>
<h1 align="center">DeskPilot</h1>
<p align="center">
  Control Windows from Android. Move files in either direction with <strong>BlinkDrop</strong>.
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

1. Open the Windows app and select the Wi-Fi, Ethernet, hotspot or private VPN address your phone can reach.
2. Select **Start pairing** on the PC. In the Android app, tap **Scan pairing code**.
3. Compare the six digits on both devices before approving. Enable only the permissions you need in **Overview**.
4. Open **Remote** for desktop controls or **BlinkDrop** to send and receive files. Click **Stop sharing** on Windows when you finish.

**No approval window?** In Windows Overview, click **Stop sharing**, select the Wi-Fi or Ethernet adapter your phone can reach and start pairing again. Scan the new code. [Troubleshoot pairing](docs/USER_GUIDE.md#no-approval-appears-on-the-pc).

**Away from home?** Connect both devices to the same private VPN, select the VPN address on Windows, then pair before leaving. Keep the PC awake and DeskPilot open. Each pairing lasts up to eight hours. See the [connection guide](docs/USER_GUIDE.md#networks).

## What you can do

- **Use your PC from the couch.** Choose a monitor, zoom in, tap to click, scroll with two fingers and type into the active window.
- **Present or play media.** Navigate slides, pause playback, adjust volume or listen to PC audio on the phone.
- **Send files with BlinkDrop.** Drag a folder onto the Windows app or share files from Android. Pause, resume and retry within a running session. DeskPilot verifies file contents with SHA-256.
- **Share text and links.** Choose what to send and when to copy it. The apps leave the rest of the clipboard alone.
- **Check system activity.** View CPU, RAM, storage and network traffic. Power requests require confirmation at the PC.

## Access and limits

The Windows permission switches apply to every paired phone. Desktop viewing, input, audio and power requests start disabled. BlinkDrop and text sharing are enabled after approval. **Input access lets someone operate applications on your unlocked PC.** Pair only devices you trust. Revoke individual phones from Overview.

The first release was checked with a local Windows host, Android protocol tests and simulated phone layouts. Physical-device camera pairing, live input, streaming audio and cross-network VPN connections still need field testing.

## Guides and support

[User guide](docs/USER_GUIDE.md) · [Privacy](docs/PRIVACY.md) · [Build and test](docs/BUILDING.md) · [Dependencies](docs/THIRD_PARTY.md) · [Contributing](CONTRIBUTING.md)

[Report a bug](https://github.com/SMPanther/DeskPilot/issues/new?template=bug.yml) · [Suggest a feature](https://github.com/SMPanther/DeskPilot/issues/new?template=feature.yml) · [Report a security issue privately](SECURITY.md)
