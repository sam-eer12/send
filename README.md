# Android–Mac Companion

Local-network companion between Android (10+) and Apple Silicon Macs (macOS 15+) built on KDE Connect protocol v8 (`third_party/ferry` on macOS, Kotlin `:core-protocol` on Android).

See [`PRD.md`](PRD.md), [`IMPLEMENTATION_PLAN_V2.md`](IMPLEMENTATION_PLAN_V2.md) (and [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md)), and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for product requirements, milestone gates, and licensing notices.

## Architecture mind map

```mermaid
mindmap
  root((Android–Mac Companion))
    Local network
      UDP discovery
      KDE Connect v8 identity exchange
      Mutual TLS and pinned peer certificates
      Separate TLS streams for file contents
    macOS
      Ferry Rust engine and UniFFI
      SwiftUI menu bar and settings
      Native notifications and inline replies
      App Group battery snapshot and WidgetKit
    Android
      Kotlin protocol peer
      Connected-device foreground service
      Android Keystore identity
      Share sheet and Downloads
      Notification listener and RemoteInput
    On-device data
      Pairing and reconnect state
      Battery and call alerts
      Text clipboard
      File transfer progress
    Verification
      Shared packet fixtures
      TLS loopback and certificate pin checks
      Rust engine and Swift widget tests
```

## Repository Layout

- `third_party/ferry/` — Pinned MIT-licensed Ferry KDE Connect v8 Rust library (`gui` feature disabled).
- `engine/companion-core/` — Rust Cargo workspace exposing Ferry core & plugins via UniFFI (`CompanionEngine`, `EngineEventListener`) with bounded event delivery and zero-PII logging.
- `protocol-fixtures/` — Shared KDE Connect v8 JSON packet fixtures verified by both Rust (`engine/companion-core/tests/protocol_fixtures.rs`) and Kotlin (`android/core-protocol`).
- `mac/` — Native macOS SwiftUI menu-bar app (`CompanionApp/`), isolated WidgetKit battery extension (`CompanionWidget/`), local Swift Package (`Packages/CompanionKit/`), and Xcode project (`Companion.xcodeproj`).
- `android/` — Jetpack Compose app (`:app`) with a foreground LAN service, Android Keystore identity, certificate pinning, and platform adapters. The pure-Kotlin `:core-protocol` module handles packet framing, identity exchange, and TLS.
- `scripts/` — Build and verification scripts (`build-rust-macos.sh`, `check-android-rust-gate.sh`).

## Prerequisites

- **macOS:** Xcode 16+ / Swift toolchain, Apple Silicon (`aarch64-apple-darwin`), Rust (`cargo`, `rustup`).
- **Android:** Android Studio (JBR) or JDK 17+, Android SDK (`platforms;android-36`, `build-tools;36.1.0`).

## Build & Test

### 1. Rust Engine & Shared Protocol Fixtures
```sh
cargo test --manifest-path engine/Cargo.toml
```

### 2. Generate Swift UniFFI Bindings & XCFramework
```sh
./scripts/build-rust-macos.sh --debug   # or --release for idle memory / alpha testing
```

### 3. Swift Package Tests (`CompanionShared` & `CompanionKit`)
```sh
swift test --package-path mac/Packages/CompanionKit
```

### 4. macOS App + WidgetKit Extension
Unsigned CLI build:
```sh
xcodebuild -project mac/Companion.xcodeproj -scheme Companion -configuration Debug -destination 'platform=macOS,arch=arm64' CODE_SIGNING_ALLOWED=NO build
```
For **Free Personal Team** signing and the live macOS App Group widget container:
1. Open `mac/Companion.xcodeproj` in Xcode.
2. Select your free Apple Account Personal Team on both **Companion** and **CompanionWidgetExtension** targets (`Signing & Capabilities`).
3. Both `Info.plist` and `.entitlements` files use `$(TeamIdentifierPrefix)com.androidmac.companion` so the App Group matches your Personal Team automatically.

For **Self-Signed macOS Distribution** (`.app` / `.zip` / `.dmg` in `dist/`):
```sh
# Optional: SIGN_IDENTITY="My Self-Signed Cert" ./scripts/package-mac-selfsigned.sh
./scripts/package-mac-selfsigned.sh
```
> Self-signed builds use `mac/CompanionApp/CompanionSelfSigned.entitlements` (without the Apple-profile-restricted `application-groups` entitlement and widget extension) so macOS launches the app cleanly. Recipients bypass Gatekeeper on first launch via **System Settings → Privacy & Security → Open Anyway** (or `xattr -dr com.apple.quarantine /Applications/Companion.app`).

### 5. Android Companion (`:core-protocol` Tests & Debug APK)
```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" android/gradlew -p android :core-protocol:test :app:assembleDebug
```
Or open `android/` directly in Android Studio.

### 6. Milestone 0 Android Rust Transport Gate Check
```sh
./scripts/check-android-rust-gate.sh
```

## Pair the apps

1. Put the Mac and Android phone on the same local network. Open the Mac app and tap **Start Link** in the Android app.
2. Select **Pair** on either device, compare the displayed verification codes, and accept on the other device.
3. Select **Send Files** or use the Android share sheet. Accept incoming files on Android while the offer is visible.
4. Enable automatic clipboard sync in the Mac app’s settings to receive phone clipboard text. On Android, use **Send Clipboard** or share text from an app.
5. For notification mirroring, grant Android notification access and choose apps under **Notification Apps**. Grant the separate phone-state permission for generic incoming call alerts. A missed-call alert requires an allowed phone app that exposes a missed-call notification.

The debug builds and loopback tests cover the software paths. The [implementation plan](IMPLEMENTATION_PLAN.md#performance-and-verification) tracks installed-device interoperability, widget signing, and footprint measurements.
