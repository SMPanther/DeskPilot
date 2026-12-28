# Privacy and device access

DeskPilot connects an Android device to a Windows computer you approve. There is no DeskPilot account or hosted file store. The Windows host listens on the private IPv4 address selected in Overview. If you use a private VPN, its software and network are separate from DeskPilot.

## Pairing and control

- Pairing shares the phone model and a six-digit comparison code with the PC. The invitation includes the PC address, port, a temporary certificate fingerprint and a one-use key. Treat the QR code and invitation as private.
- The PC checks the invitation and asks for confirmation. Android checks the PC certificate against the fingerprint and saves the approved session in encrypted app preferences using Android Keystore.
- Up to four paired phones share one set of permission switches. Each session lasts up to eight hours. Paired phones can see the computer name and activity metrics.
- When enabled, screen viewing sends frames from the selected monitor. PC audio sends the Windows output to one listening phone. Input lets a phone operate the unlocked Windows desktop. Anyone you authorize for input can interact with applications on that computer.
- Locking Windows pauses screen, sound and input. BlinkDrop can continue while the computer is locked. Use **Stop sharing** to end all access.

## Files and text

BlinkDrop sends offered filenames, relative folder paths, sizes and SHA-256 digests to paired devices. All paired phones with BlinkDrop enabled can access files offered by the PC. The phone uses Android’s document picker or share menu to select outgoing items. Files may be staged in local cache while transfers run. Completed downloads stay on the receiving device until deleted there.

Text is sent when you choose to send it. Windows sends shared text to all paired phones. On the receiving device you decide whether to copy the text. The Android camera is used for scanning the pairing code. Desktop audio comes from Windows playback.

## End a session

Choose **Revoke** next to a phone or **Stop sharing** in the Windows app. On Android use **Disconnect and forget**. If the PC is offline when you disconnect on the phone, revoke the phone on Windows as well. Previously saved files and clipboard copies must be removed separately.

For sensitive reports, use the [private reporting process](../SECURITY.md).
