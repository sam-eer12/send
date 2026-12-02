# Android–Mac Companion PRD

## Product goal

Make it possible to send files, paste text, read and reply to notifications, and see an Android phone’s battery from a Mac. Pair once on the local network and keep the Mac experience available from the menu bar. A desktop widget shows battery at a glance, and call alerts tell the user when they need to pick up their phone.

The first audience is people who use an Android phone and a Mac on the same home or work network. The working product name is **Android–Mac Companion**.

## Release scope

- **Mac alpha.** Pair the Mac app with the existing KDE Connect Android app to validate the transport and core workflows on real hardware.
- **Two-app MVP.** Ship a native macOS app and our own Android companion. Users can complete onboarding and use the core features with those two apps alone. Target Apple Silicon Macs on macOS 15 or later and Android phones on Android 10 or later. Confirm the supported OS and device matrix during the prototype.
- **Follow-up work.** Evaluate cross-network transfers, rich clipboard formats, file-transfer resume, and additional platforms after the local experience is reliable. Bluetooth call controls and Wi‑Fi call audio have independent validation gates.

## Requirements

| Feature | MVP behavior | Acceptance criteria |
| --- | --- | --- |
| Pairing and connection | Discover a nearby phone or Mac on the same LAN. Confirm pairing on both devices, then reconnect automatically when the peer becomes reachable. | A user can pair without an account. On disconnect, the UI shows the device as offline. Removing a pair revokes access, and a changed device certificate requires a new pairing confirmation. |
| File transfer | Send one or several files in either direction. Use a file picker or drag and drop on Mac and the share sheet on Android. Accept or decline incoming transfers and show progress, completion, and errors. | Transfer a multi-file batch and a 1 GB file in each direction. Received bytes match the originals. Canceling or losing the connection leaves no partial file presented as complete. The user can retry a failed transfer. |
| Text clipboard | Offer opt-in Mac → Android text sync while connected. Provide an explicit **Send clipboard** action and an Android share target for Android → Mac. | Plain text and Unicode round-trip correctly. A received item does not echo back. Android → Mac works through user action on Android 10 and later. [Android clipboard access](https://developer.android.com/about/versions/10/privacy/changes#clipboard-data) |
| Notifications and replies | Let the user grant notification access on Android and choose which apps to mirror. Display notifications on Mac and show Reply when the source notification exposes text input. | A reply reaches the original Android conversation. A stale, removed, or non-replyable notification produces a clear result. The user can turn off mirroring without affecting other sync features. [Android notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService) · [Android reply actions](https://developer.android.com/reference/android/app/RemoteInput) |
| Phone status | Show battery percentage, charging state, connection, and last seen in the Mac menu bar. Offer a companion desktop and Notification Center widget with a battery ring. | The menu bar updates when fresh status arrives. The widget shows the last known reading and distinguishes an old reading from a current one. The widget is added from the Mac widget gallery. Apple controls its refresh cadence. [WidgetKit](https://developer.apple.com/documentation/widgetkit/) · [Widget refresh behavior](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date/) |
| Call awareness | Show incoming and missed call alerts when the Android device exposes the necessary events. Offer ringer mute on peers that advertise it. | The Mac shows a single alert per call event. Caller details follow the Android permission and privacy settings. Unsupported actions are hidden. [Ferry call support](https://github.com/cloudwalkerlabs/ferryapp#desktop-app) |

The Mac menu bar is the primary place to check connection and battery, send files, and open settings. Android onboarding explains the local connection first and requests notification access when the user turns on mirroring. Battery and file transfer remain available when notification access is declined.

## Call transfer

- **Answer, decline, and hang up.** Evaluate Bluetooth Hands-Free Profile (HFP) on supported Mac and Android combinations. Ship these buttons only if the tested combinations can complete and recover from the expected call flows. Audio stays on the phone when only controls are available. [PhoneBridge call control](https://github.com/AbinMadathil07/PhoneBridge#how-it-works)
- **Talk through the Mac over Wi‑Fi.** Run a private experiment using PhoneBridge as the reference. The phone retains the SIM call and sends audio in both directions over a separate Wi‑Fi connection. The published prototype uses Android debugging and reports results on one model. This experiment is outside the MVP release criteria. A customer-facing feature would need a supported Android audio source and route on the devices we claim to support. [PhoneBridge audio and device requirements](https://github.com/AbinMadathil07/PhoneBridge#what-you-need) · [Android voice-call audio access](https://developer.android.com/media/platform/sharing-audio-input#voice-call-ordinary-app)

## Privacy and performance

- Authenticate paired devices, encrypt local traffic, and give users controls for clipboard sync, mirroring, and removing a pair. Pairing prompts show which device is requesting access.
- Keep notification content, replies, clipboard text, filenames, and caller details out of diagnostic logs. Retain current notification state only as needed for mirroring and replies. The widget receives battery and device status data only.
- Set a **strictly under 75 MB** steady-state idle target for the full Mac app. Measure the app and its running helpers together while a phone is paired and connected, the window is closed, and no transfer is active. The implementation plan defines cold and warm measurements.
- Deliver core features over the local network with no account or backend service. Use the Mac’s local notifications and the Android companion’s background connection to deliver events while the main windows are closed.

## Distribution and release criteria

- Build and test with a free Apple Account. Use the same Personal Team to sign the local Mac app and its widget. For a small Mac beta, support source builds or a manually approved direct download where the Mac permits it. Budget for paid Apple membership when shipping a Developer ID-signed, notarized public Mac release. [Apple membership](https://developer.apple.com/help/account/membership/programs-overview) · [Developer ID](https://developer.apple.com/developer-id/) · [Gatekeeper](https://support.apple.com/en-us/102445)
- Use signed Android builds for device testing. Choose the public Android distribution channel after checking its current target SDK, signing, and developer requirements.
- Release the two-app MVP after the core requirements pass on the supported matrix and the Mac idle memory target is met. The core release can proceed independently of optional call controls and the Wi‑Fi audio experiment.

See the [implementation plan](IMPLEMENTATION_PLAN.md) for architecture, milestone gates, and verification.
