# DeskPilot dependencies

The Windows executable includes the .NET runtime. Android uses its system file picker and Downloads collection. The following projects provide the main libraries and development tools.

| Project | Role |
| --- | --- |
| [.NET](https://github.com/dotnet/runtime), [ASP.NET Core](https://github.com/dotnet/aspnetcore) and [WPF](https://github.com/dotnet/wpf) | Windows runtime, HTTPS server and user interface |
| [Iroh](https://github.com/n0-computer/iroh) and [Tokio](https://tokio.rs/) | Internet discovery, encrypted transport and local stream handling on both platforms |
| [QRCoder](https://github.com/codebude/QRCoder) | Pairing QR codes |
| [NAudio](https://github.com/naudio/NAudio) | Windows audio capture |
| [AndroidX](https://android.googlesource.com/platform/frameworks/support/) | Android compatibility |
| [ZXing](https://github.com/zxing/zxing) and [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) | QR scanning |
| [OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio) | Network and stream handling |
| [Robolectric](https://robolectric.org/) and [JUnit](https://junit.org/) | Android layout and protocol tests |
| [Gradle](https://gradle.org/) | Android build tooling |

See the [host package lock](../Host/packages.lock.json), [Rust package lock](../Link/Cargo.lock) and [Android build file](../android/app/build.gradle) for dependency versions. The links above lead to the upstream projects and their notices. A private VPN such as Tailscale is an optional separate service.
