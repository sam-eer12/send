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
        let url = snapshotFileURL()
        guard let data = try? Data(contentsOf: url) else {
            return nil
        }
        return try? decoder.decode(BatterySnapshot.self, from: data)
    }

    @discardableResult
    public func save(_ snapshot: BatterySnapshot, requestWidgetReload: Bool = true) throws -> Bool {
        lock.lock()
        let unchanged = (lastSavedSnapshot == snapshot)
        lock.unlock()
        if unchanged {
            return false
        }

        let directory = containerURL()
        try fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        let data = try encoder.encode(snapshot)
        try data.write(to: snapshotFileURL(), options: [.atomic])

        var shouldReload = false
        let now = Date()
        lock.lock()
        lastSavedSnapshot = snapshot
        if requestWidgetReload, now.timeIntervalSince(lastReloadDate) >= reloadMinimumInterval {
            lastReloadDate = now
            shouldReload = true
        }
        lock.unlock()

        if shouldReload, Bundle.main.bundleIdentifier != nil {
            WidgetCenter.shared.reloadTimelines(ofKind: Self.widgetKind)
        }
        return true
    }
}
