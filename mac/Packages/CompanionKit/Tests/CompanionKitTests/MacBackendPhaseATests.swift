import AppKit
import CompanionKit
import CompanionShared
import Foundation
import XCTest

@MainActor
final class MacBackendPhaseATests: XCTestCase {
    func testMacPreferencesDefaultsAndPersistence() throws {
        let suiteName = "com.androidmac.companion.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let prefs = MacPreferences(defaults: defaults, enableLoginItemService: false)
        XCTAssertTrue(prefs.showReceivePopup)
        XCTAssertTrue(prefs.soundEffectsEnabled)
        XCTAssertTrue(prefs.transferNotificationsEnabled)
        XCTAssertFalse(prefs.hasCompletedOnboarding)
        XCTAssertFalse(prefs.launchAtLogin)

        prefs.showReceivePopup = false
        prefs.soundEffectsEnabled = false
        prefs.transferNotificationsEnabled = false
        prefs.hasCompletedOnboarding = true
        try prefs.setLaunchAtLogin(true)
        XCTAssertTrue(prefs.launchAtLogin)

        let reloaded = MacPreferences(defaults: defaults, enableLoginItemService: false)
        XCTAssertFalse(reloaded.showReceivePopup)
        XCTAssertFalse(reloaded.soundEffectsEnabled)
        XCTAssertFalse(reloaded.transferNotificationsEnabled)
        XCTAssertTrue(reloaded.hasCompletedOnboarding)
    }

    func testPermissionManagerVerifyDownloadFolder() throws {
        let manager = PermissionManager(isBundledApp: false)
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("perm-folder-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        XCTAssertTrue(manager.verifyDownloadFolder(path: tempDir.path))
        XCTAssertEqual(manager.downloadFolderStatus, .granted)

        // Attempting to write to a path under a regular file must report .denied.
        let blockingFile = tempDir.appendingPathComponent("file.txt")
        try Data("x".utf8).write(to: blockingFile)
        let invalidDir = blockingFile.appendingPathComponent("subdir")
        XCTAssertFalse(manager.verifyDownloadFolder(path: invalidDir.path))
        XCTAssertEqual(manager.downloadFolderStatus, .denied)
    }

    func testFileActionHelperCopyToPasteboardAndAvailableApps() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("file-action-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let fileURL = tempDir.appendingPathComponent("hello.txt")
        try Data("hello companion".utf8).write(to: fileURL)

        let pasteboard = NSPasteboard.withUniqueName()
        defer { pasteboard.releaseGlobally() }

        XCTAssertTrue(FileActionHelper.copyFileToPasteboard(fileURL, pasteboard: pasteboard))
        let copied = pasteboard.readObjects(forClasses: [NSURL.self]) as? [URL]
        XCTAssertEqual(copied?.first?.standardizedFileURL, fileURL.standardizedFileURL)

        let apps = FileActionHelper.availableApplications(for: fileURL)
        XCTAssertFalse(apps.isEmpty)
        XCTAssertTrue(apps.first?.isDefault == true)
    }

    func testEngineControllerDownloadDirAndDeviceNameSettings() throws {
        let suiteName = "com.androidmac.companion.ctrl.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("controller-settings-\(UUID().uuidString)", isDirectory: true)
        let dataDir = tempDir.appendingPathComponent("data", isDirectory: true)
        let initialDir = tempDir.appendingPathComponent("initial_downloads", isDirectory: true)
        let customDir = tempDir.appendingPathComponent("custom_downloads", isDirectory: true)
        try FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: initialDir, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: customDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let controller = EngineController(
            dataDirectoryURL: dataDir,
            downloadDirectoryURL: initialDir,
            appGroupStore: AppGroupStore(baseDirectoryURL: tempDir),
            permissions: PermissionManager(isBundledApp: false),
            preferences: MacPreferences(defaults: defaults, enableLoginItemService: false)
        )
        controller.start(
            deviceName: "TestMac",
            discoveryLoopback: true,
            discoveryPort: 25189,
            enableSystemClipboard: false
        )
        XCTAssertTrue(controller.isRunning)
        XCTAssertEqual(controller.downloadDirectoryURL.standardizedFileURL, initialDir.standardizedFileURL)

        controller.setDownloadDirectory(customDir)
        XCTAssertNil(controller.lastError)
        XCTAssertEqual(controller.downloadDirectoryURL.standardizedFileURL, customDir.standardizedFileURL)
        XCTAssertEqual(controller.permissions.downloadFolderStatus, .granted)

        controller.setDeviceName("Blip Mac")
        XCTAssertNil(controller.lastError)
        XCTAssertEqual(controller.localDeviceName, "Blip Mac")

        controller.setShowReceivePopup(false)
        XCTAssertFalse(controller.preferences.showReceivePopup)
        XCTAssertTrue(controller.activeReceivePopups.isEmpty)

        controller.stop()
    }
}
