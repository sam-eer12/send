@_exported import CompanionCoreBindings
import AppKit
import CompanionShared
import Foundation
import Network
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
    @Published public private(set) var isConnectingByAddress: Bool = false
    @Published public private(set) var downloadDirectoryPath: String
    @Published public private(set) var activeReceivePopups: [TransferInfo] = []
    @Published public private(set) var localBattery: LocalBatteryReading? = MacLocalBattery.current()

    public let dataDirectoryURL: URL
    public let appGroupStore: AppGroupStore
    public let permissions: PermissionManager
    public let preferences: MacPreferences

    public var downloadDirectoryURL: URL {
        URL(fileURLWithPath: downloadDirectoryPath, isDirectory: true)
    }

    public var defaultDownloadsDirectoryURL: URL {
        FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? dataDirectoryURL.appendingPathComponent("downloads", isDirectory: true)
    }

    public var isUsingDefaultDownloadsFolder: Bool {
        URL(fileURLWithPath: downloadDirectoryPath, isDirectory: true).standardizedFileURL.path ==
            defaultDownloadsDirectoryURL.standardizedFileURL.path
    }

    private let explicitDownloadDirectoryURL: URL?
    private var engine: CompanionEngine?
    private var notificationBridge: NotificationBridge?
    private var eventTask: Task<Void, Never>?
    private var eventContinuation: AsyncStream<EngineEvent>.Continuation?
    private var pathMonitor: NWPathMonitor?
    private let pathMonitorQueue = DispatchQueue(label: "com.androidmac.companion.nwpath")
    private var lastPathSignature: String?
    private var wakeObserver: NSObjectProtocol?
    private var discoveryBurstTask: Task<Void, Never>?
    private var connectByAddressTask: Task<Void, Never>?
    private var macBatteryMonitor: MacBatteryMonitor?

    public init(
        dataDirectoryURL: URL? = nil,
        downloadDirectoryURL: URL? = nil,
        appGroupStore: AppGroupStore = AppGroupStore(),
        permissions: PermissionManager? = nil,
        preferences: MacPreferences? = nil
    ) {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.temporaryDirectory
        self.dataDirectoryURL = dataDirectoryURL
            ?? appSupport.appendingPathComponent("AndroidMacCompanion", isDirectory: true)
        self.explicitDownloadDirectoryURL = downloadDirectoryURL
        let initialDownloads = downloadDirectoryURL
            ?? (fm.urls(for: .downloadsDirectory, in: .userDomainMask).first ?? fm.temporaryDirectory)
        self.downloadDirectoryPath = initialDownloads.path
        self.appGroupStore = appGroupStore
        self.permissions = permissions ?? PermissionManager()
        self.preferences = preferences ?? MacPreferences()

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
                downloadDir: explicitDownloadDirectoryURL?.path,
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
            if deviceName == nil && !preferences.hasInitializedFriendlyDeviceName {
                let friendly = MacSystemInfo.friendlyComputerName()
                if let updated = try? started.setDeviceName(name: friendly) {
                    self.localDeviceName = updated
                } else {
                    self.localDeviceName = started.localDeviceName()
                }
                preferences.hasInitializedFriendlyDeviceName = true
            } else {
                self.localDeviceName = started.localDeviceName()
            }
            self.downloadDirectoryPath = (try? started.downloadDir()) ?? self.downloadDirectoryPath
            self.clipboardSyncEnabled = (try? started.clipboardSyncEnabled()) ?? false
            self.lastError = nil
            startMacBatteryMonitor()
            notificationBridge?.requestAuthorizationIfNeeded()
            permissions.refreshAll(downloadFolderPath: self.downloadDirectoryPath)
            permissions.probeLocalNetwork()
            startNetworkAndWakeMonitors()
            refreshSnapshots()
            Self.logger.info("Companion engine started")
        } catch {
            self.lastError = error.localizedDescription
            Self.logger.error("Failed to start companion engine: \(error.localizedDescription, privacy: .private)")
        }
    }

    public func stop() {
        stopMacBatteryMonitor()
        stopNetworkAndWakeMonitors()
        discoveryBurstTask?.cancel()
        discoveryBurstTask = nil
        connectByAddressTask?.cancel()
        connectByAddressTask = nil
        isConnectingByAddress = false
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

    public func refreshDiscovery() {
        perform { engine in
            try engine.announceDiscovery()
        }
        refreshSnapshots()
    }

    public func connectByAddress(_ address: String) {
        let trimmed = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            lastError = "Enter an IPv4 address or hostname."
            return
        }
        guard let engine else {
            lastError = "Companion engine is not running."
            return
        }
        connectByAddressTask?.cancel()
        isConnectingByAddress = true
        lastError = nil
        connectByAddressTask = Task { [weak self] in
            let result = await Task.detached(priority: .userInitiated) {
                Result { try engine.connectAddress(address: trimmed) }
            }.value
            guard let self, !Task.isCancelled else { return }
            self.isConnectingByAddress = false
            switch result {
            case .success(let device):
                self.upsertDevice(device)
                self.selectedDeviceId = device.deviceId
                self.refreshSnapshots()
            case .failure(let error):
                self.lastError = error.localizedDescription
            }
        }
    }

    public func setDeviceAddresses(deviceId: String, addresses: [String]) {
        perform { engine in
            _ = try engine.setDeviceAddresses(deviceId: deviceId, addresses: addresses)
            refreshSnapshots()
        }
    }

    public func setDownloadDirectory(_ url: URL) {
        let standardized = url.standardizedFileURL
        guard permissions.verifyDownloadFolder(path: standardized.path) else {
            lastError = "Cannot write to the selected download folder. Check folder permissions."
            return
        }
        perform { engine in
            let updated = try engine.setDownloadDir(path: standardized.path)
            self.downloadDirectoryPath = updated
            _ = permissions.verifyDownloadFolder(path: updated)
        }
    }

    public func resetDownloadDirectoryToDefault() {
        perform { engine in
            let updated = try engine.setDownloadDir(path: nil)
            self.downloadDirectoryPath = updated
            _ = permissions.verifyDownloadFolder(path: updated)
        }
    }

    public func setDeviceName(_ name: String) {
        let sanitized = MacSystemInfo.sanitizeKdeConnectDeviceName(name, fallback: "")
        perform { engine in
            let updated = try engine.setDeviceName(name: sanitized.isEmpty ? nil : sanitized)
            self.localDeviceName = updated
            if let primary = primaryDevice, primary.paired {
                syncBatteryWidget(for: primary)
            }
        }
    }

    public func resetDeviceNameToMacDefault() {
        setDeviceName(MacSystemInfo.friendlyComputerName())
    }

    public func setShowReceivePopup(_ enabled: Bool) {
        preferences.showReceivePopup = enabled
        if !enabled {
            activeReceivePopups.removeAll()
        }
    }

    public func dismissReceivePopup(transferId: String) {
        activeReceivePopups.removeAll { $0.transferId == transferId }
    }

    @discardableResult
    public func copyReceivedFile(transferId: String) -> Bool {
        guard let url = receivedFileURL(transferId: transferId) else { return false }
        return FileActionHelper.copyFileToPasteboard(url)
    }

    public func openReceivedFile(transferId: String, withApplication appURL: URL? = nil) {
        guard let url = receivedFileURL(transferId: transferId) else { return }
        if let appURL {
            FileActionHelper.openFile(url, withApplication: appURL)
        } else {
            _ = FileActionHelper.openFile(url)
        }
    }

    public func availableAppsForReceivedFile(transferId: String) -> [OpenWithApplication] {
        guard let url = receivedFileURL(transferId: transferId) else { return [] }
        return FileActionHelper.availableApplications(for: url)
    }

    public func revealReceivedFile(transferId: String) {
        guard let url = receivedFileURL(transferId: transferId) else { return }
        FileActionHelper.revealInFinder(url)
    }

    public func chooseCustomAppAndOpenReceivedFile(transferId: String) {
        guard let url = receivedFileURL(transferId: transferId) else { return }
        FileActionHelper.chooseApplicationAndOpen(url)
    }

    private func receivedFileURL(transferId: String) -> URL? {
        let transfer = activeReceivePopups.first(where: { $0.transferId == transferId })
            ?? transfers.first(where: { $0.transferId == transferId })
        guard let savedPath = transfer?.savedPath, !savedPath.isEmpty else { return nil }
        return URL(fileURLWithPath: savedPath)
    }

    private func startNetworkAndWakeMonitors() {
        stopNetworkAndWakeMonitors()
        lastPathSignature = nil

        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            let interfaces = path.availableInterfaces
                .map { "\($0.name):\($0.type)" }
                .sorted()
                .joined(separator: ",")
            let signature = "\(path.status)|\(interfaces)"
            Task { @MainActor [weak self] in
                guard let self, self.isRunning else { return }
                let previous = self.lastPathSignature
                self.lastPathSignature = signature
                guard previous != nil, previous != signature, path.status == .satisfied else { return }
                self.scheduleDiscoveryBurst(initialDelaySeconds: 0.4)
            }
        }
        monitor.start(queue: pathMonitorQueue)
        pathMonitor = monitor

        wakeObserver = NSWorkspace.shared.notificationCenter.addObserver(
            forName: NSWorkspace.didWakeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.isRunning else { return }
                self.scheduleDiscoveryBurst(initialDelaySeconds: 0.8)
            }
        }
    }

    private func stopNetworkAndWakeMonitors() {
        pathMonitor?.cancel()
        pathMonitor = nil
        lastPathSignature = nil
        if let observer = wakeObserver {
            NSWorkspace.shared.notificationCenter.removeObserver(observer)
            wakeObserver = nil
        }
    }

    private func scheduleDiscoveryBurst(initialDelaySeconds: TimeInterval) {
        discoveryBurstTask?.cancel()
        discoveryBurstTask = Task { @MainActor [weak self] in
            if initialDelaySeconds > 0 {
                try? await Task.sleep(nanoseconds: UInt64(initialDelaySeconds * 1_000_000_000))
            }
            guard let self, !Task.isCancelled, let engine = self.engine else { return }
            try? engine.announceDiscovery()
            if let reading = self.localBattery {
                try? engine.publishLocalBattery(charge: UInt8(reading.charge), isCharging: reading.isCharging)
            }
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            guard !Task.isCancelled, let engine = self.engine else { return }
            let needsRetry = self.devices.contains { $0.paired && $0.reachability != .connected }
            if needsRetry {
                try? engine.announceDiscovery()
            }
        }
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
            permissions.markLocalNetworkGranted()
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
            if device.paired && device.reachability == .connected,
               previous?.reachability != .connected || previous?.paired != true,
               let reading = localBattery {
                try? engine?.sendLocalBattery(
                    deviceId: device.deviceId,
                    charge: UInt8(reading.charge),
                    isCharging: reading.isCharging
                )
            }
        case .deviceForgotten(let device):
            devices.removeAll { $0.deviceId == device.deviceId }
            removeNotifications(for: device.deviceId)
            if selectedDeviceId == device.deviceId {
                selectedDeviceId = devices.first?.deviceId
            }
            clearWidgetIfUnpaired(device.deviceId)
        case .pairingRequested(let pairing):
            upsertPairing(pairing)
            if pairing.direction == .incoming {
                preferences.playSound(.pairingRequested)
            }
        case .pairingUpdated(let pairing):
            upsertPairing(pairing)
            if pairing.status == .accepted {
                preferences.playSound(.pairingAccepted)
                if let reading = localBattery {
                    try? engine?.sendLocalBattery(
                        deviceId: pairing.deviceId,
                        charge: UInt8(reading.charge),
                        isCharging: reading.isCharging
                    )
                }
            }
        case .transferStarted(let transfer),
             .transferProgress(let transfer):
            upsertTransfer(transfer)
            if transfer.direction == .incoming && preferences.showReceivePopup {
                upsertReceivePopup(transfer)
            }
        case .transferCompleted(let transfer):
            upsertTransfer(transfer)
            if transfer.direction == .incoming {
                if preferences.showReceivePopup {
                    upsertReceivePopup(transfer)
                }
                preferences.playSound(.transferCompleted)
                if preferences.transferNotificationsEnabled {
                    let senderName = devices.first(where: { $0.deviceId == transfer.deviceId })?.deviceName ?? "Android"
                    notificationBridge?.postTransferCompleted(
                        transferId: transfer.transferId,
                        deviceName: senderName,
                        playSound: !preferences.soundEffectsEnabled
                    )
                }
            }
        case .transferFailed(let transfer):
            upsertTransfer(transfer)
            if transfer.direction == .incoming {
                if preferences.showReceivePopup {
                    upsertReceivePopup(transfer)
                }
                if transfer.status == .failed {
                    preferences.playSound(.transferFailed)
                }
            }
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
        case .settingsChanged(let deviceName, let downloadDir):
            localDeviceName = deviceName
            downloadDirectoryPath = downloadDir
            _ = permissions.verifyDownloadFolder(path: downloadDir)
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

    private func upsertReceivePopup(_ transfer: TransferInfo) {
        if let idx = activeReceivePopups.firstIndex(where: { $0.transferId == transfer.transferId }) {
            activeReceivePopups[idx] = transfer
        } else {
            activeReceivePopups.insert(transfer, at: 0)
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
            lastSeenAt: lastSeen,
            macName: localDeviceName,
            macCharge: localBattery?.charge,
            macIsCharging: localBattery?.isCharging
        )
        do {
            _ = try appGroupStore.save(snapshot)
        } catch {
            Self.logger.error("Failed to save battery snapshot: \(error.localizedDescription, privacy: .private)")
        }
    }

    private func startMacBatteryMonitor() {
        stopMacBatteryMonitor()
        let monitor = MacBatteryMonitor { [weak self] reading in
            guard let self else { return }
            self.localBattery = reading
            if let reading {
                try? self.engine?.publishLocalBattery(
                    charge: UInt8(reading.charge),
                    isCharging: reading.isCharging
                )
            }
            if let primary = self.primaryDevice, primary.paired {
                self.syncBatteryWidget(for: primary)
            }
        }
        macBatteryMonitor = monitor
        monitor.start()
    }

    private func stopMacBatteryMonitor() {
        macBatteryMonitor?.stop()
        macBatteryMonitor = nil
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
