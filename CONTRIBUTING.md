# Contributing to DeskPilot

Use a [bug report](https://github.com/SMPanther/DeskPilot/issues/new?template=bug.yml) for reproducible problems and a [feature request](https://github.com/SMPanther/DeskPilot/issues/new?template=feature.yml) for improvements. Send security concerns [privately](SECURITY.md).

## Development

1. Fork the repository and branch from `main`.
2. Follow the [build guide](docs/BUILDING.md). The host lives in `Host/`, the Android app in `android/app/` with the internet engine in `Link/` and Windows fixtures in `Tests/`.
3. Make a focused change. Include tests for changes to pairing, permissions, file handling or network messages. Check both app versions whenever the protocol changes.
4. Run the relevant checks and describe what you tested. Separate simulator results from physical-device results.
5. Open a pull request. Include screenshots for visible changes, using sample data only.

Keep the current opt-in model. Avoid sending private data in logs, screenshots, test fixtures and issues. Do not include release signing material, build outputs, temporary pairing invitations or local configuration.
