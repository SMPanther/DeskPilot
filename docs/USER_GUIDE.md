# DeskPilot user guide

[Downloads](https://github.com/SMPanther/DeskPilot/releases/latest) · [Privacy and permissions](PRIVACY.md) · [Back to DeskPilot](../README.md)

## First connection

1. Run **DeskPilot-Windows-x64.exe** on a Windows 10 or 11 x64 PC. The portable build includes the .NET runtime. Run it as a regular user. The executable is unsigned, so Windows may show an unknown publisher warning.
2. Install **DeskPilot-Android.apk** on a phone running Android 10 or newer. The APK is signed with a project-specific release key. If prompted, allow installation from the app opening this APK.
3. On Windows, choose **Internet · Beta** for mobile data or **Local network** and a reachable adapter for home Wi-Fi. Select **Session duration**, then **Start pairing**. Confirm the Internet notice if shown. If Windows prompts for firewall access, allow it on the trusted private network you intend to use.
4. On the phone, optionally enable **Trust this phone for 30 days**, then tap **Scan pairing code** and scan the Windows QR code. You can also use **Connection → Copy active invitation** on Windows and **Paste invitation** on the phone. Anyone with the invitation can request pairing. Keep it private.
5. Check that the six digits shown on your phone match the Windows prompt before approving. Each invitation works once and expires after ten minutes. Generate a new one if a request was declined or interrupted.
6. Turn on only the features you need under **Phone permissions**. Use **Revoke** to disconnect one phone or **Stop sharing** to close the host and disconnect everyone. Closing the window also stops the host.

## Networks

| Situation | Choose on Windows |
| --- | --- |
| Home Wi-Fi or Ethernet | The private address on the network your phone can reach |
| Hotspot | The adapter connected to that hotspot, provided connected devices can communicate |
| Different networks or mobile data | **Internet · Beta** |
| Existing private VPN | **Local network** with its reachable VPN adapter |

**Internet · Beta** connects through Iroh. It can use a direct connection or forward encrypted traffic through a public relay. No VPN or router configuration is required. Public relays are [intended for testing](https://docs.iroh.computer/add-a-relay) and can be slow or unavailable. The PC and phone need internet access. If the picture lags, try a lower screen width. For repeat connections, pair in Internet mode before leaving home. Keep DeskPilot open on an awake PC with sharing on. New connections require an unlocked PC. Review the [privacy notes](PRIVACY.md) before enabling this mode.

**Local network** listens on the selected private IPv4 address on TCP port 47931. Private address ranges and 100.64.0.0/10 are supported. Do not forward this port to the public internet. If the PC address changes, stop sharing, refresh the adapter list in **Connection** and pair again. Guest Wi-Fi and some hotspots block device-to-device communication.

## Trusted phones and duration

- **Upgrading from 1.x or switching modes** — update both apps, use **Disconnect and forget** on Android if an old connection is saved, stop sharing on Windows and pair in the desired mode.
- **One session** — leave the trust option off. For a new session after expiry or a host restart, scan a new code and approve on the PC.
- **Remember a phone** — turn on **Trust this phone for 30 days** on Android before scanning. Confirm the trust request on Windows. The phone can now prove its identity and **Reconnect** without another scan while sharing is active in that mode. Local trust also requires the same PC address. One Android app remembers one PC at a time.
- **Set the session length** — before starting on Windows, choose 15 minutes, 1, 4 or 8 hours, or 1, 3 or 7 days. Windows remembers the choice. The default is 8 hours. Each session runs from approval or reconnection and ends no later than the trust expiry. A trusted phone can request a new session within the 30-day window.
- **End or revoke** — use **End session and keep trust** on Android to reconnect later. **Stop sharing** or closing the PC app ends all sessions and preserves trust. On Windows use **Trusted phones → Forget** to disconnect and remove a device, even when the phone is away. **Revoke** in Overview also removes trust for that session’s phone.

## Using DeskPilot

| Feature | How it works |
| --- | --- |
| Overview | See CPU, memory, disk, battery if available, and traffic on the selected adapter. Ring a connected phone with DeskPilot open. |
| Remote | Enable **View desktop** on Windows, then tap **View screen** on Android. Select a monitor and stream width. Expand, pinch to zoom, pan and double-tap to reset. |
| Mouse and keyboard | Enable input on Windows. Tap the desktop to click or use the touchpad. Scroll with two fingers and tap with two fingers to right-click. Text and navigation keys go to the active PC window. |
| Media and slides | Control playback and volume, start a presentation with F5, navigate slides, and leave with Escape. |
| PC audio | Enable PC audio and start playback in Remote. One phone at a time can listen to the Windows output in mono. Leaving Remote stops screen and audio. |
| Clipboard | Share text and links explicitly. On the receiving device tap Copy. Background clipboard contents are never polled. |
| Power | Enable requests on Windows. Each request to lock, sleep, hibernate, restart or shut down needs local approval. Save your work first. Windows hardware and power policy determine availability. |
| Phone lock | Enable **Require phone unlock** to prompt for phone credentials or biometrics on returning to the app. |

## BlinkDrop

- **PC to phone** — open BlinkDrop on Windows and drag files or folders onto the drop area, or select them using the picker. Tap Save beside a file or Save all on Android. Withdraw an offer to remove it from the list.
- **Phone to PC** — select one or more files or a folder, review your selection, and confirm the destination. You can also choose DeskPilot from another Android app’s Share menu.
- **Locations** — the PC saves into the user profile’s `Downloads\BlinkDrop`. Android saves through the system Downloads collection under `Download/BlinkDrop`.
- **Transfers** — the phone shows progress and offers pause, resume, retry and cancel. Active transfers use an Android foreground service. Give notification permission to see progress outside the app. Retries can resume during the same running session. After a process restart you may need to select files again.
- **Integrity** — transfers use SHA-256 verification. The PC adds a number to new files when names collide. Identical uploads to the same path in the same pairing reuse the completed transfer. The phone stages one file in cache during transfer. Leave enough space for the cached and final copies.
- **Limits** — up to 500 files per batch and 12 folder levels. Empty folders, Windows hidden or system entries and links are omitted during folder selection. Files must have names supported by both systems. Avoid editing an offered file during a transfer.

## Permission model

Windows asks before first pairing and can remember up to 20 trusted phones. Up to four phones can hold simultaneous sessions. The invitation contains a certificate fingerprint and a random one-time key. Android verifies the certificate fingerprint, validity and host address over HTTPS. Android saves the approved session using Android Keystore and excludes app data from backup.

Permission switches apply to **all paired phones**. BlinkDrop and text sharing start enabled for approved devices. Screen, input, PC audio and power requests start disabled. Input access can operate applications on the unlocked desktop. Grant it only to people you trust with that desktop. Locking Windows pauses remote control, viewing and audio. File transfers can continue while locked. Stop sharing to end all access.

Start sharing manually each time you open the Windows app. Revocation prevents future access. It cannot erase copies that have already been saved. Review received files before opening them.

## Troubleshooting

### No approval appears on the PC

For **Internet**, check both devices are online and using 2.0 or newer. Allow time for discovery. If the relay is unavailable, try again later or switch both devices to a reachable local network. A trusted reconnect skips the approval dialog.

1. In **Local network**, check the address on Windows. A VirtualBox host-only network usually cannot be reached from your phone. DeskPilot prefers Wi-Fi or Ethernet with a gateway.
2. If the wrong adapter is selected, click **Stop sharing** to unlock the selector. This ends existing sessions. Pick your Wi-Fi or Ethernet adapter, then click **Start pairing**.
3. Cancel the old Android request and scan the new code. The PC address on Android should match the selected address on Windows. If you use a private VPN, choose its address and keep both devices connected.
4. Check **Activity** in the Windows app. A pairing request is logged when it reaches the approval step. Android waits until it sends the request over a verified connection.

### Other connection problems

| Symptom | What to check |
| --- | --- |
| No adapter appears | Connect the PC to a network and choose **Connection → Refresh network list**. DeskPilot uses private IPv4 addresses. |
| QR code expired or the PC restarted | Reconnect a trusted phone or make a new invitation and pair again. For a camera-free connection use **Paste invitation**. |
| Paired but remote controls are unavailable | Check the corresponding switches on Windows, unlock the desktop and close any pending approval dialog. |
| A download stops | Make sure the file is still offered, unchanged and readable. Check free space on both devices, then retry in the same session. |
| PC audio is silent | Check the default Windows output device and the phone’s media volume. Only one phone can listen at a time. |

When reporting a problem, include your app version, device model and network type. Remove QR codes, private addresses, filenames and personal content first.
