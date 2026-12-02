# Android–Mac Companion implementation plan

> [!NOTE]
> **Superseded by [`IMPLEMENTATION_PLAN_V2.md`](IMPLEMENTATION_PLAN_V2.md)**, which tracks completed LAN backend work, macOS self-signed distribution, permission handling, and the Blip-inspired macOS Phase A / Phase B rollout.

This plan implements the [PRD](PRD.md). Start with a Mac alpha paired to the existing KDE Connect Android app. Use that build to validate feature interoperability, widget signing, and memory before completing the standalone Android companion.

## Architecture

| Component | Approach |
| --- | --- |
| Rust protocol engine | Start from Ferry’s MIT-licensed Rust library with its desktop UI feature disabled. Pin an audited commit and preserve the MIT notice and dependency notices. Reuse KDE Connect v8 discovery, pairing, TLS, and feature packets where the library supports them. Verify behavior against the Android release selected for testing. [Ferry source](https://github.com/cloudwalkerlabs/ferryapp) · [Ferry build features](https://github.com/cloudwalkerlabs/ferryapp/blob/main/Cargo.toml) · [KDE protocol reference](https://github.com/KDE/kdeconnect-meta/blob/work/protocol-schemas/protocol.md) |
| Mac app | SwiftUI window and menu bar UI backed by AppKit and UserNotifications. Embed the Rust engine in the app process through a small UniFFI wrapper. Keep one engine instance while the app is running. Open the full window on demand. [UniFFI Swift bindings](https://mozilla.github.io/uniffi-rs/latest/swift/overview.html) |
| Android app | Kotlin and Jetpack Compose for onboarding and settings. Use Kotlin platform adapters for network permissions, files, notification actions, clipboard, and battery. Make Android support for the portable Rust transport subset a prototype gate. If Ferry’s desktop assumptions block the Android build or background operation, retain the Rust engine on Mac and implement the Android peer in Kotlin against the same protocol fixtures. [UniFFI Kotlin bindings](https://mozilla.github.io/uniffi-rs/latest/tutorial/foreign_language_bindings.html) |
| Mac widget | Bundle a WidgetKit extension that reads a small, versioned battery snapshot through a macOS App Group. The main app owns the connection, writes the snapshot, and requests a refresh when the displayed state changes. [App Groups on macOS](https://developer.apple.com/documentation/xcode/accessing-app-group-containers) · [Widget timelines](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date/) |
| Calls | Keep call events and eligible commands on the existing connection. Evaluate HFP as a separate module for call control. Investigate Wi‑Fi audio in a private prototype that runs independently of the sync engine. [Ferry](https://github.com/cloudwalkerlabs/ferryapp) · [PhoneBridge](https://github.com/AbinMadathil07/PhoneBridge) |

The Rust boundary exposes device snapshots, connection and pairing events, transfer state, clipboard text, notification events, and supported actions. Swift and Kotlin own OS permissions and UI. Keep event delivery bounded and give each transfer and reply a stable operation identifier. Pass file handles, paths, or a streaming adapter across the boundary so file contents stay off the UI event channel.

## Milestone 0 — Prove the design on hardware

1. Build Ferry’s library without its desktop UI for Apple Silicon. Review the macOS feature dependencies, licensing notices, and whether it can run without its optional control socket. Produce a minimal Swift build that subscribes to battery and connection events.
2. Pair with the stock KDE Connect Android app over LAN. Record the Android version, KDE Connect build, macOS version, and both peers’ advertised feature capabilities. Prove reconnect after Mac sleep and phone Wi‑Fi reconnect, plus a file transfer and a real notification reply.
3. Compile the portable transport for Android and exercise discovery and one encrypted exchange. Record which platform adapters and dependencies need to change. If this path fails, proceed with the Kotlin peer and share protocol fixtures between the clients.
4. Sign the Mac app and widget targets with a free Personal Team. Test the team-prefixed macOS App Group and a battery snapshot in the desktop gallery. Exercise the Mac Local Network permission on the installed build. [Apple local network privacy](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy) · [Free-account WidgetKit build example](https://github.com/Mohit-Sharma-ML/voltio#build--run)
5. Measure the release engine harness and Swift shell at idle using the procedure below. Record the baseline as measured data for the target build.

**Exit criteria.** The Mac proof of concept pairs, reconnects, and displays battery in the widget. At least one real notification reply works. A baseline and the Android transport choice are recorded. Resolve a baseline over budget before investing in full UI polish.

## Milestone 1 — Ship the Mac alpha

- **Engine lifecycle and trust.** Keep discovery and reconnection event-driven with bounded retry backoff. Confirm peer verification during pairing, persist each authorized certificate, require fresh pairing on certificate mismatch, and remove the pin on unpair. Store private identity material in platform-protected storage and restrict peer state to the app’s data directory.
- **File transfer.** Use the existing share packets and separate TLS payload streams. Publish progress at a bounded rate. Stage received files before committing them, sanitize incoming filenames, and handle collisions, cancellation, disconnection, disk exhaustion, and permission denial. Keep partial data out of the completed-file list.
- **Clipboard.** Use the system pasteboard for text and expose a per-device toggle. Read changes with a bounded watcher while linked, suppress echoes, and respect the OS clipboard access decision. Preserve the Android user-initiated send flow.
- **Notifications.** Post authorized Android notifications as local Mac notifications. Keep the Android reply identifier bound to its source device and notification. Send replies only when the source advertises text input and the action is still valid. Label a reply as submitted once it is sent to the peer. Report known failures and avoid automatic resends, since the wire protocol may give no confirmation that the originating app delivered the message. [Mac text notification action](https://developer.apple.com/documentation/usernotifications/untextinputnotificationaction)
- **Status and widget.** Write a snapshot with phone name, battery percentage, charging flag, connection state, and the times the battery was sampled and the peer was last seen. Refresh battery on reconnect when supported. Coalesce timeline reloads and show the cached reading with its age while offline or when the reading is stale. Keep status in the menu bar even when the widget is unavailable.
- **Call alerts.** Render capability-gated ringing, missed-call, and optional mute events from the supported peer. Verify that milestone completion is independent of the call-control and audio experiments.

**Exit criteria.** Users can install the Mac alpha and complete the PRD flows against stock Android on the local network. Both machines recover from a drop and memory returns below budget after use.

## Milestone 2 — Ship the Android companion

- Build onboarding with device discovery, matching pairing confirmation, configuration, and unpair. Support denial and later re-enablement of local-network access. On Android versions and target SDKs that gate LAN sockets, use the platform’s device picker where compatible with discovery or request the runtime permission. [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission)
- Feed send intents and the document picker into the transfer stream through `ContentResolver`. Use Android’s supported storage APIs for downloads. Implement explicit **Send clipboard** while the app has focus and accept text shared from other apps. Send battery percentage and charging state on changes and reconnect.
- Use a user-authorized `NotificationListenerService` with per-app filtering. Store reply handles locally for active notifications and invoke the original `RemoteInput` action when the paired Mac sends a valid reply. Respect OS-only or redacted content, and invalidate handles when notifications disappear or the peer is unpaired. [Android notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService) · [Sensitive notification behavior](https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction)
- Validate a supported background connection strategy on stock Android, including a user-started `connectedDevice` foreground service if eligible. Test notification delivery and reconnect with the phone locked, during battery saver, and on at least two Android manufacturers. Show a disconnected state and a recovery action whenever Android stops the connection. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device)
- Verify call alerts from permitted Android data, with a generic alert if caller details are unavailable. Keep call control capability flags off until the separate track passes.

**Exit criteria.** The standalone Android app completes the full MVP flows with the Mac app. Both devices keep private content out of logs. The test matrix covers revoked permissions, pairing removal, Android background limits, and interruptions.

## Parallel track — Call controls and Wi‑Fi audio

1. **HFP controls.** On the supported Mac releases, pair through the OS and test ring, answer, decline, hang up, reconnection, and coexistence with a wireless headset. Require two Android models to pass before enabling controls for the tested combinations. Tie each command to the correct Bluetooth device when multiple phones are known.
2. **Wi‑Fi audio experiment.** Use PhoneBridge on developer-owned hardware with explicit debugging authorization. Check downlink and uplink separately, whether audio can move between phone and Mac mid-call, echo, dropouts, latency, and Bluetooth coexistence. Record which phone and macOS builds work and how the call recovers if the Wi‑Fi link drops. [PhoneBridge’s audio design](https://github.com/AbinMadathil07/PhoneBridge#how-it-works)
3. **Release decision.** Keep ADB and the experimental helper out of public builds. Revisit customer-facing call audio only when there is a supported way to route both directions of a regular phone call on the intended devices and a validated way to hand control back to the phone. [Android call-audio policy](https://developer.android.com/media/platform/sharing-audio-input#voice-call-ordinary-app)

## Performance and verification

### Mac idle memory budget

Use an Apple Silicon Mac and a signed release build without the debugger. Pair and connect one Android phone, close the app window, and let the app settle for five minutes with no transfer active. Use macOS `footprint` to capture physical footprint for the app and any running app-owned helpers. Measure an active widget extension separately when WidgetKit starts it and record the combined footprint for that sample. Set the threshold at **less than 75,000,000 bytes**.

```sh
footprint --format bytes --pid "$APP_PID"
# Include each running helper or extension in the same capture when present.
footprint --format bytes --pid "$APP_PID" --pid "$WIDGET_PID"
```

Repeat three times from a cold launch and three times after opening and closing the UI, mirroring notifications, and transferring a 1 GB file. Record the settled readings and the interaction peak. Every settled sample must stay below budget, including the widget whenever it is resident during the sample. Profile any overage with Instruments Allocations and VM Tracker. Start with idle tasks, caches, UI objects retained after closing the window, and transfer buffers retained after completion. [Apple memory profiling](https://developer.apple.com/documentation/xcode/gathering-information-about-memory-use)

### Release verification

| Area | Checks |
| --- | --- |
| Interoperability | Test the current stock KDE Connect Android release for the Mac alpha. Test the two standalone apps together on the oldest and newest supported OS versions and at least two Android manufacturers. |
| Network and trust | Exercise LAN permission denial, client isolation, subnet changes, Mac sleep and wake, stale file addresses, rejected pairing, certificate changes, and revoked pair access. Confirm that a paired phone reconnects without a second prompt when its identity is unchanged. |
| Transfers and clipboard | Check a 1 GB transfer each way, hash equality, duplicate filenames, cancellation, insufficient storage, and Unicode. Verify clipboard echo suppression and that revoking clipboard access leaves other features usable. |
| Notifications and widget | Test inline reply, withdrawn reply actions, disallowed apps, duplicate notification events, Android notification permission revocation, and widget state while offline. Validate on an installed build outside Xcode debugging. |
| Packaging | Test first launch and permissions on a clean Mac login. Exercise local Personal Team signing and signed Android APK installation. Verify the public Mac archive with Developer ID and notarization once that release channel is funded. [Apple notarization](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution) |

## Milestone 3 — Package the two-app MVP

Publish a versioned Mac bundle with its widget and a signed Android package for the selected channel. Include third-party license notices and brief setup instructions covering permissions, reconnecting, and the Android clipboard send action. Record supported devices, the measured Mac footprint, and the call capabilities available in this release. Require the PRD’s core criteria and the clean-install checks to pass before publishing.
