# Android–Mac Companion

Local-network companion between Android (10+) and Apple Silicon Macs (macOS 15+) built on KDE Connect protocol v8 (`third_party/ferry` on macOS, Kotlin `:core-protocol` on Android).

See [`PRD.md`](PRD.md), [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md), and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for product requirements, milestone gates, and licensing notices.

## Repository Layout

- `third_party/ferry/` — Pinned MIT-licensed Ferry KDE Connect v8 Rust library (`gui` feature disabled).
- `engine/companion-core/` — Rust Cargo workspace exposing Ferry core & plugins via UniFFI (`CompanionEngine`, `EngineEventListener`) with bounded event delivery and zero-PII logging.
- `protocol-fixtures/` — Shared KDE Connect v8 JSON packet fixtures verified by both Rust (`engine/companion-core/tests/protocol_fixtures.rs`) and Kotlin (`android/core-protocol`).
- `mac/` — Native macOS SwiftUI menu-bar app (`CompanionApp/`), isolated WidgetKit battery extension (`CompanionWidget/`), local Swift Package (`Packages/CompanionKit/`), and Xcode project (`Companion.xcodeproj`).
- `android/` — Kotlin + Jetpack Compose Android companion (`:app`) and pure-Kotlin KDE Connect v8 protocol module (`:core-protocol`) configured for Android Studio and Gradle 8.14.6.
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
For Personal Team signing and the macOS App Group widget container:
1. Open `mac/Companion.xcodeproj` in Xcode.
2. Select your free Apple Account Personal Team on both **Companion** and **CompanionWidgetExtension** targets (`Signing & Capabilities`).
3. Both `Info.plist` and `.entitlements` files use `$(TeamIdentifierPrefix)com.androidmac.companion` so the App Group matches your Personal Team automatically.

### 5. Android Companion (`:core-protocol` Tests & Debug APK)
```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" android/gradlew -p android :core-protocol:test :app:assembleDebug
```
Or open `android/` directly in Android Studio.

### 6. Milestone 0 Android Rust Transport Gate Check
```sh
./scripts/check-android-rust-gate.sh
```
