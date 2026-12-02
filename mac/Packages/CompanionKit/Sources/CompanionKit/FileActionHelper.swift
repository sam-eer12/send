import AppKit
import Foundation
import UniformTypeIdentifiers

public struct OpenWithApplication: Identifiable, Hashable, Sendable {
    public var id: String { url.standardizedFileURL.path }
    public let url: URL
    public let name: String
    public let isDefault: Bool

    public init(url: URL, name: String, isDefault: Bool) {
        self.url = url
        self.name = name
        self.isDefault = isDefault
    }
}

public enum FileActionHelper {
    @MainActor
    @discardableResult
    public static func copyFileToPasteboard(_ url: URL, pasteboard: NSPasteboard = .general) -> Bool {
        guard FileManager.default.fileExists(atPath: url.path) else { return false }
        pasteboard.clearContents()
        return pasteboard.writeObjects([url as NSURL])
    }

    @MainActor
    @discardableResult
    public static func openFile(_ url: URL) -> Bool {
        guard FileManager.default.fileExists(atPath: url.path) else { return false }
        return NSWorkspace.shared.open(url)
    }

    @MainActor
    public static func openFile(_ url: URL, withApplication appURL: URL) {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        let config = NSWorkspace.OpenConfiguration()
        NSWorkspace.shared.open([url], withApplicationAt: appURL, configuration: config)
    }

    @MainActor
    public static func availableApplications(for url: URL) -> [OpenWithApplication] {
        guard FileManager.default.fileExists(atPath: url.path) else { return [] }
        let defaultAppURL = NSWorkspace.shared.urlForApplication(toOpen: url)?.standardizedFileURL
        let candidateURLs = NSWorkspace.shared.urlsForApplications(toOpen: url)

        var seenPaths = Set<String>()
        var defaultEntry: OpenWithApplication?
        var others: [OpenWithApplication] = []

        func makeApp(_ appURL: URL, isDefault: Bool) -> OpenWithApplication {
            let rawName = FileManager.default.displayName(atPath: appURL.path)
            let name = rawName.hasSuffix(".app") ? String(rawName.dropLast(4)) : rawName
            return OpenWithApplication(url: appURL, name: name, isDefault: isDefault)
        }

        if let defaultAppURL {
            seenPaths.insert(defaultAppURL.path)
            defaultEntry = makeApp(defaultAppURL, isDefault: true)
        }

        for candidate in candidateURLs {
            let standardized = candidate.standardizedFileURL
            if seenPaths.insert(standardized.path).inserted {
                others.append(makeApp(standardized, isDefault: false))
            }
        }

        others.sort { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        return (defaultEntry.map { [$0] } ?? []) + others
    }

    @MainActor
    public static func revealInFinder(_ url: URL) {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    @MainActor
    public static func chooseApplicationAndOpen(_ url: URL) {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.application]
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.canChooseFiles = true
        panel.directoryURL = URL(fileURLWithPath: "/Applications", isDirectory: true)
        if panel.runModal() == .OK, let appURL = panel.url {
            openFile(url, withApplication: appURL)
        }
    }
}
