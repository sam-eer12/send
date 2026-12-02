import Foundation
import WidgetKit

public final class AppGroupStore: @unchecked Sendable {
    public static let widgetKind = "BatteryStatusWidget"
    public static let snapshotFileName = "battery_snapshot_v1.json"

    private let baseDirectoryURL: URL?
    private let fileManager: FileManager
    private let encoder: JSONEncoder
    private let decoder: JSONDecoder
    private let lock = NSLock()
    private var lastSavedSnapshot: BatterySnapshot?
    private var lastReloadDate: Date = .distantPast
    private var reloadScheduled = false
    private let reloadMinimumInterval: TimeInterval

    public init(
        baseDirectoryURL: URL? = nil,
        fileManager: FileManager = .default,
        reloadMinimumInterval: TimeInterval = 15
    ) {
        self.baseDirectoryURL = baseDirectoryURL
        self.fileManager = fileManager
        self.reloadMinimumInterval = reloadMinimumInterval

        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        encoder.outputFormatting = [.sortedKeys]
        self.encoder = encoder

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        self.decoder = decoder
    }

    public static func resolvedAppGroupIdentifier(bundle: Bundle = .main) -> String? {
        guard let raw = bundle.object(forInfoDictionaryKey: "CompanionAppGroupIdentifier") as? String else {
            return nil
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !trimmed.contains("$(") else {
            return nil
        }
        return trimmed
    }

    public func containerURL() -> URL {
        if let baseDirectoryURL {
            return baseDirectoryURL
        }
        if let groupID = Self.resolvedAppGroupIdentifier(),
           let url = fileManager.containerURL(forSecurityApplicationGroupIdentifier: groupID) {
            return url
        }
        let appSupport = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fileManager.temporaryDirectory
        return appSupport.appendingPathComponent("AndroidMacCompanion/shared", isDirectory: true)
    }

    public func snapshotFileURL() -> URL {
        containerURL().appendingPathComponent(Self.snapshotFileName, isDirectory: false)
    }

    public func load() -> BatterySnapshot? {
        lock.lock()
        defer { lock.unlock() }
        let url = snapshotFileURL()
        guard let data = try? Data(contentsOf: url) else {
            return nil
        }
        return try? decoder.decode(BatterySnapshot.self, from: data)
    }

    @discardableResult
    public func save(_ snapshot: BatterySnapshot, requestWidgetReload: Bool = true) throws -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if lastSavedSnapshot == snapshot {
            return false
        }

        let directory = containerURL()
        try fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        let data = try encoder.encode(snapshot)
        try data.write(to: snapshotFileURL(), options: [.atomic])

        lastSavedSnapshot = snapshot
        if requestWidgetReload {
            scheduleWidgetReload()
        }
        return true
    }

    public func clear() throws {
        lock.lock()
        defer { lock.unlock() }
        do {
            try fileManager.removeItem(at: snapshotFileURL())
        } catch let error as NSError where error.domain == NSCocoaErrorDomain && error.code == NSFileNoSuchFileError {
            lastSavedSnapshot = nil
            return
        }
        lastSavedSnapshot = nil
        scheduleWidgetReload()
    }

    private func scheduleWidgetReload() {
        guard !reloadScheduled, Bundle.main.bundleIdentifier != nil else { return }
        reloadScheduled = true
        let delay = max(0, reloadMinimumInterval - Date().timeIntervalSince(lastReloadDate))
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            guard let self else { return }
            self.lock.lock()
            self.reloadScheduled = false
            self.lastReloadDate = Date()
            self.lock.unlock()
            WidgetCenter.shared.reloadTimelines(ofKind: Self.widgetKind)
        }
    }
}
