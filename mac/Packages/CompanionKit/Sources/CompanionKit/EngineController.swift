@_exported import CompanionCoreBindings
import CompanionShared
import Foundation
import os

private final class ListenerBridge: EngineEventListener, @unchecked Sendable {
    private let onEventCallback: @Sendable (EngineEvent) -> Void

    init(onEventCallback: @escaping @Sendable (EngineEvent) -> Void) {
        self.onEventCallback = onEventCallback
    }

    func onEvent(event: EngineEvent) {
        onEventCallback(event)
    }
}

@MainActor
public final class EngineController: ObservableObject {
    private static let logger = Logger(subsystem: "com.androidmac.companion", category: "engine")

    @Published public private(set) var devices: [DeviceInfo] = []
    @Published public var selectedDeviceId: String? {
        didSet {
            if oldValue != selectedDeviceId, let primary = primaryDevice, primary.paired {
                syncBatteryWidget(for: primary)
            }
        }
    }
    @Published public private(set) var activePairings: [PairingInfo] = []
    @Published public private(set) var transfers: [TransferInfo] = []
    @Published public private(set) var notifications: [NotificationInfo] = []
    @Published public private(set) var clipboardSyncEnabled: Bool = false
    @Published public private(set) var lastError: String?
    @Published public private(set) var submittedReplyDeviceId: String?
    @Published public private(set) var isRunning: Bool = false
    @Published public private(set) var localDeviceName: String = Host.current().localizedName ?? "Mac"
    @Published public private(set) var localDeviceId: String = ""
    @Published public private(set) var missedCallAlert: (deviceId: String, caller: String?)?

    public let dataDirectoryURL: URL
    public let downloadDirectoryURL: URL
    public let appGroupStore: AppGroupStore

    private var engine: CompanionEngine?
    private var notificationBridge: NotificationBridge?
    private var eventTask: Task<Void, Never>?
    private var eventContinuation: AsyncStream<EngineEvent>.Continuation?

    public init(
        dataDirectoryURL: URL? = nil,
        downloadDirectoryURL: URL? = nil,
        appGroupStore: AppGroupStore = AppGroupStore()
    ) {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.temporaryDirectory
        self.dataDirectoryURL = dataDirectoryURL
            ?? appSupport.appendingPathComponent("AndroidMacCompanion", isDirectory: true)
        self.downloadDirectoryURL = downloadDirectoryURL
            ?? (fm.urls(for: .downloadsDirectory, in: .userDomainMask).first ?? fm.temporaryDirectory)
        self.appGroupStore = appGroupStore

        self.notificationBridge = NotificationBridge { [weak self] deviceId, notificationId, message in
            Task { @MainActor [weak self] in
                self?.replyNotification(deviceId: deviceId, notificationId: notificationId, message: message)
            }
        }
    }

    public var primaryDevice: DeviceInfo? {
        if let selectedDeviceId,
           let selected = devices.first(where: { $0.deviceId == selectedDeviceId }) {
            return selected
        }
        return devices.first(where: { $0.paired && $0.reachability == .connected })
            ?? devices.first(where: { $0.paired })
            ?? devices.first
    }

    public func start(
        deviceName: String? = nil,
        discoveryLoopback: Bool = false,
        discoveryPort: UInt16 = 1716,
        enableSystemClipboard: Bool = true
    ) {
        guard engine == nil else { return }

        do {
            try FileManager.default.createDirectory(at: dataDirectoryURL, withIntermediateDirectories: true)
            try FileManager.default.createDirectory(at: downloadDirectoryURL, withIntermediateDirectories: true)

            let config = EngineConfig(
                dataDir: dataDirectoryURL.path,
                downloadDir: downloadDirectoryURL.path,
                deviceName: deviceName,
                enableSystemClipboard: enableSystemClipboard,
                discoveryLoopback: discoveryLoopback,
                discoveryPort: discoveryPort
            )
            let (events, continuation) = AsyncStream.makeStream(
                of: EngineEvent.self,
                bufferingPolicy: .bufferingNewest(128)
            )
            let bridge = ListenerBridge { event in
                if case .dropped = continuation.yield(event) {
                    continuation.yield(.eventsLagged(dropped: 1))
                }
            }
            let started = try CompanionEngine.start(config: config, listener: bridge)
            self.engine = started
            eventContinuation = continuation
            eventTask = Task { @MainActor [weak self] in
                for await event in events {
                    self?.handle(event: event)
                }
            }
            self.isRunning = true
            self.localDeviceId = started.localDeviceId()
            self.localDeviceName = started.localDeviceName()
            self.clipboardSyncEnabled = (try? started.clipboardSyncEnabled()) ?? false
            self.lastError = nil
            notificationBridge?.requestAuthorizationIfNeeded()
            refreshSnapshots()
            Self.logger.info("Companion engine started")
        } catch {
            self.lastError = error.localizedDescription
            Self.logger.error("Failed to start companion engine: \(error.localizedDescription, privacy: .private)")
        }
    }

    public func stop() {
        guard let engine else { return }
        eventContinuation?.finish()
        eventContinuation = nil
        eventTask?.cancel()
        eventTask = nil
        do {
            try engine.shutdown()
            Self.logger.info("Companion engine stopped")
        } catch {
            Self.logger.error("Error stopping companion engine: \(error.localizedDescription, privacy: .private)")
        }
        self.engine = nil
        self.isRunning = false
    }

    public func refreshSnapshots() {
        guard let engine else { return }
        do {
            devices = try engine.listDevices()
            activePairings = try engine.listPairings().filter {
                $0.status == .requested || $0.status == .awaitingConfirmation
            }
            transfers = try engine.listTransfers()
            if let primary = primaryDevice {
                if selectedDeviceId == nil {
                    selectedDeviceId = primary.deviceId
                }
                if primary.paired && primary.reachability == .connected {
                    notifications = (try? engine.listNotifications(deviceId: primary.deviceId)) ?? []
                }
                syncBatteryWidget(for: primary)
            }
        } catch {
            lastError = error.localizedDescription
        }
    }

    public func startPairing(deviceId: String) {
        perform { engine in
            let pairing = try engine.startPairing(deviceId: deviceId)
            upsertPairing(pairing)
        }
    }

    public func acceptPairing(pairingId: String) {
        perform { engine in
            let pairing = try engine.acceptPairing(pairingId: pairingId)
            upsertPairing(pairing)
            refreshSnapshots()
        }
    }

    public func cancelPairing(pairingId: String) {
        perform { engine in
            let pairing = try engine.cancelPairing(pairingId: pairingId)
            upsertPairing(pairing)
            refreshSnapshots()
        }
    }

    public func forgetDevice(deviceId: String) {
        perform { engine in
            try engine.forgetDevice(deviceId: deviceId)
            devices.removeAll { $0.deviceId == deviceId }
            removeNotifications(for: deviceId)
            activePairings.removeAll { $0.deviceId == deviceId }
            if selectedDeviceId == deviceId {
                selectedDeviceId = devices.first?.deviceId
            }
            clearWidgetIfUnpaired(deviceId)
        }
    }

    public func sendFiles(deviceId: String, urls: [URL]) {
        guard let engine else { return }
        for url in urls {
            let scoped = url.startAccessingSecurityScopedResource()
            defer {
                if scoped { url.stopAccessingSecurityScopedResource() }
            }
            do {
                _ = try engine.sendFile(deviceId: deviceId, filePath: url.path)
            } catch {
                lastError = error.localizedDescription
                Self.logger.error("Failed to send file to \(deviceId, privacy: .public)")
            }
        }
        refreshSnapshots()
    }

    public func cancelTransfer(transferId: String) {
        perform { engine in
            let updated = try engine.cancelTransfer(transferId: transferId)
            upsertTransfer(updated)
        }
    }

    public func sendClipboard(deviceId: String, text: String) {
        perform { engine in
            try engine.sendClipboard(deviceId: deviceId, text: text)
        }
    }

    public func toggleClipboardSync(_ enabled: Bool) {
        perform { engine in
            try engine.setClipboardSyncEnabled(enabled: enabled)
            clipboardSyncEnabled = enabled
        }
    }

    public func setNotificationsEnabled(deviceId: String, enabled: Bool) {
        perform { engine in
            try engine.setNotificationsEnabled(deviceId: deviceId, enabled: enabled)
            refreshSnapshots()
        }
    }

    public func replyNotification(deviceId: String, notificationId: String, message: String) {
        submittedReplyDeviceId = nil
        perform { engine in
            try engine.replyNotification(deviceId: deviceId, notificationId: notificationId, message: message)
            submittedReplyDeviceId = deviceId
        }
    }

    public func dismissNotification(deviceId: String, notificationId: String) {
        perform { engine in
            try engine.dismissNotification(deviceId: deviceId, notificationId: notificationId)
            notifications.removeAll { $0.deviceId == deviceId && $0.id == notificationId }
        }
    }

    public func muteRinger(deviceId: String) {
        perform { engine in
            try engine.muteRinger(deviceId: deviceId)
        }
    }

    public func clearMissedCallAlert() {
        missedCallAlert = nil
    }

    private func perform(_ block: (CompanionEngine) throws -> Void) {
        guard let engine else {
            lastError = "Companion engine is not running."
            return
        }
        do {
            try block(engine)
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
    }

    private func handle(event: EngineEvent) {
        switch event {
        case .deviceDiscovered(let device),
             .deviceConnected(let device),
             .deviceUpdated(let device),
             .deviceDisconnected(let device):
            let previous = devices.first { $0.deviceId == device.deviceId }
            upsertDevice(device)
            if !device.paired {
                clearWidgetIfUnpaired(device.deviceId)
            }
            if !device.paired || device.reachability != .connected || !device.notificationsEnabled {
                removeNotifications(for: device.deviceId)
            }
            if device.paired, device.currentCall?.state == .ringing, previous?.currentCall?.state != .ringing {
                notificationBridge?.postCallAlert(
                    deviceId: device.deviceId,
                    title: "Incoming call",
                    subtitle: device.currentCall?.caller
                )
            }
            if device.deviceId == primaryDevice?.deviceId {
                syncBatteryWidget(for: device)
            }
        case .deviceForgotten(let device):
            devices.removeAll { $0.deviceId == device.deviceId }
            removeNotifications(for: device.deviceId)
            if selectedDeviceId == device.deviceId {
                selectedDeviceId = devices.first?.deviceId
            }
            clearWidgetIfUnpaired(device.deviceId)
        case .pairingRequested(let pairing),
             .pairingUpdated(let pairing):
            upsertPairing(pairing)
        case .transferStarted(let transfer),
             .transferProgress(let transfer),
             .transferCompleted(let transfer),
             .transferFailed(let transfer):
            upsertTransfer(transfer)
        case .notificationPosted(let notification):
            upsertNotification(notification)
            if notification.alert {
                notificationBridge?.postMirroredNotification(
                    id: notification.id,
                    deviceId: notification.deviceId,
                    appName: notification.appName,
                    title: notification.title,
                    body: notification.text,
                    repliable: notification.repliable
                )
            }
        case .notificationRemoved(let deviceId, let notificationId):
            notifications.removeAll { $0.deviceId == deviceId && $0.id == notificationId }
            notificationBridge?.removeMirroredNotification(id: notificationId, deviceId: deviceId)
        case .callMissed(let deviceId, let caller):
            missedCallAlert = (deviceId: deviceId, caller: caller)
            notificationBridge?.postCallAlert(
                deviceId: deviceId,
                title: "Missed call",
                subtitle: caller
            )
        case .clipboardUpdated:
            break
        case .eventsLagged(let dropped):
            Self.logger.warning("Engine event stream lagged; dropped=\(dropped, privacy: .public)")
            refreshSnapshots()
        }
    }

    private func removeNotifications(for deviceId: String) {
        for notification in notifications where notification.deviceId == deviceId {
            notificationBridge?.removeMirroredNotification(id: notification.id, deviceId: deviceId)
        }
        notifications.removeAll { $0.deviceId == deviceId }
        if submittedReplyDeviceId == deviceId {
            submittedReplyDeviceId = nil
        }
    }

    private func upsertDevice(_ device: DeviceInfo) {
        if let idx = devices.firstIndex(where: { $0.deviceId == device.deviceId }) {
            devices[idx] = device
        } else {
            devices.append(device)
        }
        if selectedDeviceId == nil {
            selectedDeviceId = device.deviceId
        }
    }

    private func upsertPairing(_ pairing: PairingInfo) {
        if pairing.status == .requested || pairing.status == .awaitingConfirmation {
            if let idx = activePairings.firstIndex(where: { $0.pairingId == pairing.pairingId }) {
                activePairings[idx] = pairing
            } else {
                activePairings.append(pairing)
            }
        } else {
            activePairings.removeAll { $0.pairingId == pairing.pairingId }
        }
    }

    private func upsertTransfer(_ transfer: TransferInfo) {
        if let idx = transfers.firstIndex(where: { $0.transferId == transfer.transferId }) {
            transfers[idx] = transfer
        } else {
            transfers.insert(transfer, at: 0)
        }
    }

    private func upsertNotification(_ notification: NotificationInfo) {
        if let idx = notifications.firstIndex(where: { $0.deviceId == notification.deviceId && $0.id == notification.id }) {
            notifications[idx] = notification
        } else {
            notifications.insert(notification, at: 0)
        }
    }

    private func syncBatteryWidget(for device: DeviceInfo) {
        guard device.paired else { return }
        let lastSeen = Date(timeIntervalSince1970: TimeInterval(device.lastSeenMs) / 1000.0)
        let cached = appGroupStore.load().flatMap { $0.deviceId == device.deviceId ? $0 : nil }
        let liveCharge = device.battery.map { Int($0.charge) }
        let charging = device.battery?.isCharging ?? cached?.isCharging ?? false
        let fresh = liveCharge != nil && (
            cached?.charge != liveCharge || cached?.isCharging != charging || cached?.isConnected != true
        )
        let snapshot = BatterySnapshot(
            deviceId: device.deviceId,
            phoneName: device.deviceName,
            charge: liveCharge ?? cached?.charge,
            isCharging: charging,
            isConnected: device.reachability == .connected,
            sampledAt: fresh ? Date() : cached?.sampledAt,
            lastSeenAt: lastSeen
        )
        do {
            _ = try appGroupStore.save(snapshot)
        } catch {
            Self.logger.error("Failed to save battery snapshot: \(error.localizedDescription, privacy: .private)")
        }
    }

    private func clearWidgetIfUnpaired(_ deviceId: String) {
        guard appGroupStore.load()?.deviceId == deviceId else { return }
        if let paired = devices.first(where: \.paired) {
            syncBatteryWidget(for: paired)
        } else {
            try? appGroupStore.clear()
        }
    }
}
