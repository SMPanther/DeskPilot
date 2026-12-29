# Privacy and device access

DeskPilot connects an Android device to a Windows computer you approve. There is no DeskPilot account or hosted file store.

## Network modes

**Local network** uses the private IPv4 address you select. A private VPN is optional and separate. The Iroh network is only used in Internet mode.

**Internet · Beta** uses [Iroh](https://docs.rs/iroh/latest/iroh/) for discovery and encrypted transport. The Windows HTTPS service listens on loopback in this mode. A public discovery service can publish the PC’s stable endpoint identifier and routing information, including relay or network addresses. Infrastructure providers may see IP addresses, endpoint identifiers, timing and traffic volume. A direct connection can reveal a network address to the other device. [Public test relays](https://docs.iroh.computer/add-a-relay) may forward encrypted traffic. DeskPilot checks the pinned HTTPS certificate on both direct and relayed connections.

## Pairing and control

- Pairing shares the phone model and a six-digit comparison code with the PC. The invitation includes the connection information, a certificate fingerprint and a one-use key. Treat the QR code and invitation as private.
- The PC checks the invitation and asks for confirmation. Android checks the PC certificate against the fingerprint and saves the approved session in encrypted app preferences using Android Keystore.
- Up to four paired phones share one set of permission switches. The selected session length ranges from 15 minutes to 7 days. Paired phones can see the computer name and activity metrics.
- When enabled, screen viewing sends frames from the selected monitor. PC audio sends the Windows output to one listening phone. Input lets a phone operate the unlocked Windows desktop. Anyone you authorize for input can interact with applications on that computer.
- Locking Windows pauses screen, sound and input. BlinkDrop can continue while the computer is locked. Use **Stop sharing** to end all access.

## Files and text

BlinkDrop sends offered filenames, relative folder paths, sizes and SHA-256 digests to paired devices. All paired phones with BlinkDrop enabled can access files offered by the PC. The phone uses Android’s document picker or share menu to select outgoing items. Files may be staged in local cache while transfers run. Completed downloads stay on the receiving device until deleted there.

Text is sent when you choose to send it. Windows sends shared text to all paired phones. On the receiving device you decide whether to copy the text. The Android camera is used for scanning the pairing code. Desktop audio comes from Windows playback.

## Saved trust

Windows saves a connection identity, certificates, session length and approved devices in `%LOCALAPPDATA%\DeskPilot\pairing.v2`, protected for the current Windows user with DPAPI. Trusted entries contain a device name, identifier, public key, connection scope and expiry. Android signs a single-use challenge with an Android Keystore key on reconnect. Trust expires after 30 days. Expired records can remain in local storage until cleanup but cannot grant access. Stop sharing ends sessions and retains trust. New sessions require an unlocked PC and active sharing in the approved mode.

## End a session

Choose **Trusted phones → Forget** or **Revoke** to remove access permanently for that pairing. **Stop sharing** disconnects everyone. On Android use **Disconnect and forget**. If the PC is offline when you disconnect on the phone, revoke the phone on Windows as well. Previously saved files and clipboard copies must be removed separately.

For sensitive reports, use the [private reporting process](../SECURITY.md).
