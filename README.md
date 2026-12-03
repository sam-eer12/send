<div align="center">
  <img src="assets/Icon-iOS-Default-1024@1x.png" width="128" height="128" alt="Kin app icon" />

  # Kin

  **Local-network Android–Mac companion built on KDE Connect protocol v8**

  [![CI](https://github.com/sam-eer12/send/actions/workflows/ci.yml/badge.svg)](https://github.com/sam-eer12/send/actions/workflows/ci.yml)
  ![macOS 15+](https://img.shields.io/badge/macOS-15%2B%20Apple%20Silicon-0F2C92)
  ![Android 10+](https://img.shields.io/badge/Android-10%2B-0F2C92)
  ![Protocol](https://img.shields.io/badge/KDE%20Connect-v8-00D8FF)
  ![Stack](https://img.shields.io/badge/Rust%20%C2%B7%20SwiftUI%20%C2%B7%20Compose-1B45C9)

  [PRD](PRD.md) · [Implementation Plan v2](IMPLEMENTATION_PLAN_V2.md) · [Original Plan](IMPLEMENTATION_PLAN.md) · [Third-Party Notices](THIRD_PARTY_NOTICES.md)
</div>

---

Kin links Android (10+) phones and Apple Silicon Macs (macOS 15+) over local Wi-Fi with mutual TLS, pinned peer certificates, file transfers, clipboard sync, mirrored notifications with inline replies, battery status, and call alerts (`third_party/ferry` on macOS, pure-Kotlin `:core-protocol` on Android).

## Look & Feel

Kin pairs a deep cobalt-to-navy glass palette with interlocking white and cyan links representing the direct local-network bridge between Mac and Android.

- **Iconography & Surface:** Exported from Apple Icon Composer ([`Icon-iOS-Default-1024@1x.png`](assets/Icon-iOS-Default-1024@1x.png) / [`Logo-Vector.svg`](assets/Logo-Vector.svg)) and rendered for both platforms via [`scripts/generate-app-icons.swift`](scripts/generate-app-icons.swift).
- **macOS (`Kin.app`):** Lightweight menu-bar companion (`LSUIElement`) with live battery percentage, native SwiftUI split-view device window, drag-and-drop file sending, `UNUserNotificationCenter` inline replies, WidgetKit battery widget (Personal Team builds), and self-signed `.app` / `.zip` / `.dmg` packaging.
- **Android (`Kin`):** Material 3 Jetpack Compose UI, edge-to-edge adaptive launcher icons (zero white margins across Circle, Squircle, Rounded Square, and Teardrop masks), monochrome notification & themed-icon vectors, and a `connectedDevice` foreground service.

<p align="center">
  <img src="assets/previews/mac-icon-preview.png" width="760" alt="Kin macOS AppIcon preview in Light and Dark Finder and Dock" />
</p>

<p align="center">
  <img src="assets/previews/android-icon-preview.png" width="760" alt="Kin Android Adaptive Icon preview across Circle, Squircle, Rounded Square, and Teardrop launcher masks" />
</p>

Regenerate all macOS `.appiconset` and Android `mipmap-*` / `drawable/` icons from [`assets/`](assets):
```sh
./scripts/generate-app-icons.swift
```

## Architecture mind map

```mermaid
mindmap
  root((Kin))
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
      Rust, Swift, and live Kotlin-Rust interop tests
```

## Repository Layout

- `assets/` — Source Icon Composer bundle (`Untitled.icon`), vector mark (`Logo-Vector.svg`), exported 1024px icon (`Icon-iOS-Default-1024@1x.png`), and README previews (`previews/`).
- `third_party/ferry/` — Pinned MIT-licensed Ferry KDE Connect v8 Rust library (`gui` feature disabled).
- `engine/companion-core/` — Rust Cargo workspace exposing Ferry core & plugins via UniFFI (`CompanionEngine`, `EngineEventListener`) with bounded event delivery and zero-PII logging.
- `protocol-fixtures/` — Shared KDE Connect v8 JSON packet fixtures verified by both Rust (`engine/companion-core/tests/protocol_fixtures.rs`) and Kotlin (`android/core-protocol`).
- `mac/` — Native macOS SwiftUI menu-bar app (`CompanionApp/`), isolated WidgetKit battery extension (`CompanionWidget/`), local Swift Package (`Packages/CompanionKit/`), and Xcode project (`Companion.xcodeproj`).
- `android/` — Jetpack Compose app (`:app`) with a foreground LAN service, Android Keystore identity, certificate pinning, and platform adapters. The pure-Kotlin `:core-protocol` module handles packet framing, identity exchange, and TLS.
- `scripts/` — Build, icon generation, packaging, and verification scripts (`build-rust-macos.sh`, `check-android-rust-gate.sh`, `generate-app-icons.swift`, `package-mac-selfsigned.sh`, `test-lan-interop.sh`).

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
> Self-signed builds use `mac/CompanionApp/CompanionSelfSigned.entitlements` (without the Apple-profile-restricted `application-groups` entitlement and widget extension) so macOS launches the app cleanly. Recipients bypass Gatekeeper on first launch via **System Settings → Privacy & Security → Open Anyway** (or `xattr -dr com.apple.quarantine /Applications/Kin.app`).

### 5. Android Companion (`:core-protocol` Tests & Debug APK)
```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" android/gradlew -p android :core-protocol:test :app:assembleDebug
```
Or open `android/` directly in Android Studio.

### 6. Live Kotlin ↔ Rust Ferry LAN Interop
```sh
./scripts/test-lan-interop.sh
```

### 7. Milestone 0 Android Rust Transport Gate Check
```sh
./scripts/check-android-rust-gate.sh
```

## Pair the apps

1. Put the Mac and Android phone on the same local network. Open **Kin** on your Mac and tap **Start Link** in **Kin** on Android.
2. Select **Pair** on either device, compare the displayed verification codes, and accept on the other device.
3. Select **Send Files…** (or drop files onto the Mac window) or use the Android share sheet. Accept incoming files on Android while the offer is visible.
4. Enable automatic clipboard sync in Kin’s Mac settings to receive phone clipboard text. On Android, use **Send Clipboard** or share text from an app.
5. For notification mirroring, grant Android notification access and choose apps under **Notification Apps**. Grant the separate phone-state permission for generic incoming call alerts. A missed-call alert requires an allowed phone app that exposes a missed-call notification.

The debug builds and loopback tests cover the software paths. The [implementation plan](IMPLEMENTATION_PLAN.md#performance-and-verification) tracks installed-device interoperability, widget signing, and footprint measurements.
