import AppKit
import Foundation
import Network
import UserNotifications

public enum PermissionStatus: String, Equatable, Sendable {
    case unknown
    case notDetermined
    case granted
    case denied
}

@MainActor
public final class PermissionManager: ObservableObject {
    @Published public private(set) var localNetworkStatus: PermissionStatus = .unknown
    @Published public private(set) var notificationStatus: PermissionStatus = .notDetermined
    @Published public private(set) var downloadFolderStatus: PermissionStatus = .unknown

    private let isBundledApp: Bool
    private let notificationCenter: NotificationCenter
    private var activeObserver: NSObjectProtocol?
    private var localNetworkProbe: NWListener?
    private var probeTimeoutTask: Task<Void, Never>?
    private var lastObservedDownloadPath: String?

    public init(
        isBundledApp: Bool = Bundle.main.bundleURL.pathExtension == "app" && Bundle.main.bundleIdentifier != nil,
        observeAppActivation: Bool? = nil,
        notificationCenter: NotificationCenter = .default
    ) {
        self.isBundledApp = isBundledApp
        self.notificationCenter = notificationCenter

        let shouldObserve = observeAppActivation ?? isBundledApp
        if shouldObserve {
            activeObserver = notificationCenter.addObserver(
                forName: NSApplication.didBecomeActiveNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    self.refreshAll(downloadFolderPath: self.lastObservedDownloadPath)
                    if self.localNetworkStatus != .granted {
                        self.probeLocalNetwork()
                    }
                }
            }
        }
    }

    deinit {
        if let observer = activeObserver {
            notificationCenter.removeObserver(observer)
        }
    }

    public var allCorePermissionsGranted: Bool {
        localNetworkStatus == .granted &&
            notificationStatus == .granted &&
            downloadFolderStatus == .granted
    }

    public func refreshAll(downloadFolderPath: String? = nil) {
        if let downloadFolderPath {
            lastObservedDownloadPath = downloadFolderPath
            _ = verifyDownloadFolder(path: downloadFolderPath)
        }
        refreshNotifications()
    }

    public func refreshNotifications() {
        guard isBundledApp else { return }
        UNUserNotificationCenter.current().getNotificationSettings { [weak self] settings in
            let mapped: PermissionStatus = switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral: .granted
            case .denied: .denied
            case .notDetermined: .notDetermined
            @unknown default: .unknown
            }
            Task { @MainActor [weak self] in
                self?.notificationStatus = mapped
            }
        }
    }

    public func requestNotifications() {
        guard isBundledApp else { return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] granted, _ in
            Task { @MainActor [weak self] in
                self?.notificationStatus = granted ? .granted : .denied
                self?.refreshNotifications()
            }
        }
    }

    public func probeLocalNetwork() {
        localNetworkProbe?.cancel()
        localNetworkProbe = nil
        probeTimeoutTask?.cancel()
        probeTimeoutTask = nil

        guard isBundledApp else { return }
        do {
            let listener = try NWListener(using: .tcp)
            localNetworkProbe = listener
            listener.newConnectionHandler = { connection in
                connection.cancel()
            }
            listener.stateUpdateHandler = { [weak self] state in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    switch state {
                    case .ready:
                        self.localNetworkStatus = .granted
                        self.stopLocalNetworkProbe()
                    case .waiting(let error), .failed(let error):
                        if Self.isLocalNetworkPolicyDenied(error) {
                            self.localNetworkStatus = .denied
                            self.stopLocalNetworkProbe()
                        }
                    default:
                        break
                    }
                }
            }
            listener.start(queue: DispatchQueue(label: "com.androidmac.companion.localnetworkprobe"))
            probeTimeoutTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 2_500_000_000)
                guard !Task.isCancelled else { return }
                self?.stopLocalNetworkProbe()
            }
        } catch {
            localNetworkStatus = .denied
        }
    }

    public func markLocalNetworkGranted() {
        if localNetworkStatus != .granted {
            localNetworkStatus = .granted
        }
    }

    public func markLocalNetworkDenied() {
        localNetworkStatus = .denied
    }

    @discardableResult
    public func verifyDownloadFolder(path: String) -> Bool {
        lastObservedDownloadPath = path
        let url = URL(fileURLWithPath: path, isDirectory: true)
        let fm = FileManager.default
        do {
            try fm.createDirectory(at: url, withIntermediateDirectories: true)
            let probe = url.appendingPathComponent(".companion-write-check-\(UUID().uuidString)")
            try Data().write(to: probe, options: .atomic)
            try? fm.removeItem(at: probe)
            downloadFolderStatus = .granted
            return true
        } catch {
            downloadFolderStatus = .denied
            return false
        }
    }

    public func openLocalNetworkSettings() {
        openSystemSettings("x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork")
    }

    public func openNotificationSettings() {
        openSystemSettings("x-apple.systempreferences:com.apple.Notifications-Settings.extension")
    }

    public func openFilesAndFoldersSettings() {
        openSystemSettings("x-apple.systempreferences:com.apple.preference.security?Privacy_FilesAndFolders")
    }

    private func openSystemSettings(_ urlString: String) {
        guard let url = URL(string: urlString) else { return }
        NSWorkspace.shared.open(url)
    }

    private func stopLocalNetworkProbe() {
        probeTimeoutTask?.cancel()
        probeTimeoutTask = nil
        localNetworkProbe?.cancel()
        localNetworkProbe = nil
    }

    private static func isLocalNetworkPolicyDenied(_ error: NWError) -> Bool {
        switch error {
        case .posix(let code):
            return code == .EHOSTUNREACH || code == .EACCES || code == .EPERM
        case .dns(let code):
            return code == -65570 // kDNSServiceErr_PolicyDenied
        default:
            return false
        }
    }
}
