# Android–Mac Companion Implementation Plan (v2)

This v2 plan updates [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md) and [`PRD.md`](PRD.md) to reflect completed LAN backend work, macOS self-signed distribution, dedicated permission handling, and the Blip-inspired macOS experience (split into **Phase A: backend, services, and packaging** and **Phase B: visual UI**, which waits for the user's UI design). Android-side refinements are deferred until further user input.

---

## Current Baseline (Completed)

1. **Rust Protocol Engine (`engine/companion-core` over `third_party/ferry` `v1.16.1`)**
   - UniFFI wrapper (`CompanionEngine`, `EngineEventListener`) exposing pairing, file transfers, clipboard sync, notifications + inline replies, battery, telephony/ringer mute, `announce_discovery`, `connect_address`, and `set_device_addresses`.
   - Built into `mac/Frameworks/CompanionCoreFFI.xcframework` with generated Swift bindings.
2. **Hardened Kotlin LAN Peer (`android/core-protocol` + `android/app`)**
   - `PeerTls` with pure-Kotlin ASN.1 DER Subject Common Name parsing (`extractSingleCommonName`), RSA & EC key support, and `PeerCertificateMismatchException`.
   - `ControlHandshake` with `minProtocolVersion` downgrade checks and strict UTF-8 single-frame discovery decoding.
   - `LanTransport` with dynamic IPv4 subnet broadcasts, unicast fallback to offline trusted peers and manual `announceTo`, `SO_KEEPALIVE`, atomic handshake deadlines, authenticated pinned stale-session takeover, exponential & cert-mismatch backoff, and `onNetworkChanged` / `onNetworkLost`.
   - Android `CompanionConnectionService` (`connectedDevice` foreground service) with `ConnectivityManager.NetworkCallback`, Keystore identity, and persisted `PeerTrustStore` metadata.
3. **macOS Network & Wake Recovery (`mac/Packages/CompanionKit`)**
   - `EngineController` with `NWPathMonitor`, `NSWorkspace.didWakeNotification` discovery bursts, manual **Refresh** & **Connect by IP…**, and WidgetKit `AppGroupStore` battery snapshot updates.
4. **Verified Cross-Runtime Interoperability**
   - Rust `companion_core` tests (`protocol_fixtures`, `lan_connection`), Kotlin `:core-protocol` tests (`ControlHandshakeTest`, `LanTransportTest`, `ProtocolFixturesTest`), Swift `CompanionKitTests`, and live Rust Ferry (`rustls`) ↔ Kotlin `LanTransport` (JSSE) interop (`scripts/test-lan-interop.sh`).

---

## macOS Signing & Distribution Strategy

Because distribution will use self-signed macOS builds (without a paid Apple Developer ID), the project maintains two explicit signing profiles:

| Profile | Usage | Entitlements & Widget | User Launch Behavior |
| --- | --- | --- | --- |
| **Profile 1 — Free Personal Team (Xcode local build)** | Developer's own Mac | `mac/CompanionApp/Companion.entitlements` + `CompanionWidget.entitlements` with `$(TeamIdentifierPrefix)com.androidmac.companion` App Group and `CompanionWidgetExtension.appex`. | Runs directly with sticky TCC permissions and live WidgetKit battery widget. |
| **Profile 2 — Self-Signed Distributable (`scripts/package-mac-selfsigned.sh`)** | Sharing `.dmg` / `.zip` builds | `mac/CompanionApp/CompanionSelfSigned.entitlements` (non-sandboxed, omitting restricted `com.apple.security.application-groups` and omitting `CompanionWidgetExtension.appex` so AMFI does not terminate the app without a provisioning profile). | Signed with Keychain self-signed identity (`SIGN_IDENTITY`) or ad-hoc `-`. First launch bypasses Gatekeeper via **System Settings → Privacy & Security → Open Anyway** or `xattr -dr com.apple.quarantine`. |

---

## Blip-Inspired macOS Experience

### Phase A — Backend, Permissions, File Actions, Preferences & Packaging
1. **Rust Live Settings (`engine/companion-core`)**
   - Default `download_dir` to `~/Downloads` when `EngineConfig.download_dir` is `None`, preserving user-chosen `core.downloadDir` across restarts.
   - Expose `download_dir()`, `set_download_dir(path: Option<String>)` (`None` resets to `~/Downloads`), `set_device_name(name: Option<String>)`, and `EngineEvent::SettingsChanged`.
2. **Permission Handling (`PermissionManager`)**
   - Track **Local Network**, **Notifications** (`UNUserNotificationCenter`), and **Download Folder** writability (`~/Downloads` or user-selected folder).
   - Auto-refresh statuses when the app regains focus (`NSApplication.didBecomeActiveNotification`), expose guided onboarding & live System Settings deep links for recovery when any permission is denied.
3. **Preferences & Sound Cues (`MacPreferences`)**
   - Persist **Show Received File Popup** (default `true`), **Sound Effects** (pairing & transfer cues, default `true`), **Transfer Completion Notifications** (default `true`), **Launch at Login** (`SMAppService.mainApp`), and onboarding completion flag.
4. **Auto-Save & Per-File Completion Actions (`FileActionHelper` & `EngineController`)**
   - Auto-save incoming files from paired devices straight to the configured download directory (default `~/Downloads`), with collision-safe naming and zero-PII logging.
   - Expose backend actions for **Copy** (copy file reference to `NSPasteboard`), **Open** (default app via `NSWorkspace`), **Open With…** (compatible `NSWorkspace` app list + custom app chooser), and **Reveal in Finder**.
   - Track `activeReceivePopups` for incoming transfers when the popup toggle is enabled.
5. **Self-Signed Packaging (`scripts/package-mac-selfsigned.sh`)**
   - Package verified `.app`, `.zip`, and `.dmg` artifacts into `dist/` (gitignored).

### Phase B — Visual SwiftUI & Popup UI *(Waits for User's UI Design)*
Once the user provides the UI design, Phase B will implement:
- **Top-left Settings icon** & Blip-inspired menu-bar popover with drag-and-drop file sending.
- **Floating Received-File Popup** (`NSPanel` HUD visible even when the main window is closed): live progress bar + Cancel during transfer, transitioning on completion to **Copy** and **Open ▾** split button (default app + down-arrow menu of compatible apps + "Other…").
- **First-run Permission Onboarding** & **Settings View** (Download folder picker + Reset to Downloads, Mac Device Name, Launch at Login, Receive Popup toggle, Sound Effects toggle, Transfer Notifications toggle, Clipboard Sync, Notification Mirroring, and live Permission status rows with **Open System Settings** recovery).

---

## Deferred & Ongoing Tracks

- **Android Companion Refinements:** Deferred until further Android specifications are provided.
- **Hardware & OS Matrix Verification:** Physical Mac (macOS 15+) ↔ Android (10+) pairing, sleep/wake & Wi‑Fi drop recovery, 1 GB bidirectional transfers, Android background survival, and settled Mac idle memory footprint (**< 75,000,000 bytes** via `footprint --format bytes` on a Release build).
- **Parallel Post-MVP Tracks:** Bluetooth HFP call controls and private Wi‑Fi audio prototype (outside core MVP release criteria).
