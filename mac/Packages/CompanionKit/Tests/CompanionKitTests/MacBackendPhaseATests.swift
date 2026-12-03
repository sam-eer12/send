import AppKit
import CompanionKit
import CompanionShared
import Darwin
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
            discoveryPort: freeLoopbackUdpPort(),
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

    func testPermissionManagerRefreshesDownloadFolderOnAppActivation() async throws {
        let center = NotificationCenter()
        let manager = PermissionManager(
            isBundledApp: false,
            observeAppActivation: true,
            notificationCenter: center
        )
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("perm-focus-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let targetPath = tempDir.appendingPathComponent("target", isDirectory: true)
        try Data("blocker".utf8).write(to: targetPath)
        XCTAssertFalse(manager.verifyDownloadFolder(path: targetPath.path))
        XCTAssertEqual(manager.downloadFolderStatus, .denied)

        try FileManager.default.removeItem(at: targetPath)
        try FileManager.default.createDirectory(at: targetPath, withIntermediateDirectories: true)

        center.post(name: NSApplication.didBecomeActiveNotification, object: nil)

        for _ in 0..<50 {
            if manager.downloadFolderStatus == .granted {
                break
            }
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTAssertEqual(manager.downloadFolderStatus, .granted)
    }

    func testFileActionHelperHandlesMissingFileGracefully() {
        let missing = FileManager.default.temporaryDirectory
            .appendingPathComponent("nonexistent-\(UUID().uuidString).txt")
        let pasteboard = NSPasteboard.withUniqueName()
        defer { pasteboard.releaseGlobally() }

        XCTAssertFalse(FileActionHelper.copyFileToPasteboard(missing, pasteboard: pasteboard))
        XCTAssertFalse(FileActionHelper.openFile(missing))
        XCTAssertTrue(FileActionHelper.availableApplications(for: missing).isEmpty)
    }

    func testMacSystemInfoSanitizesFriendlyDeviceName() {
        XCTAssertEqual(
            MacSystemInfo.sanitizeKdeConnectDeviceName("Sameer's MacBook Pro"),
            "Sameer\u{2019}s MacBook Pro"
        )
        XCTAssertEqual(
            MacSystemInfo.sanitizeKdeConnectDeviceName("My:Mac!(v2).local"),
            "MyMacv2local"
        )
        let longName = String(repeating: "A", count: 40)
        XCTAssertEqual(MacSystemInfo.sanitizeKdeConnectDeviceName(longName).count, 32)
        XCTAssertEqual(MacSystemInfo.sanitizeKdeConnectDeviceName("...!!", fallback: "Mac"), "Mac")
    }

    private func freeLoopbackUdpPort() -> UInt16 {
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, 0)
        precondition(fd >= 0, "Failed to create UDP socket")
        defer { Darwin.close(fd) }

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = 0
        addr.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))

        let bindResult = withUnsafePointer(to: &addr) { ptr in
            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                Darwin.bind(fd, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        precondition(bindResult == 0, "Failed to bind ephemeral UDP port")

        var boundAddr = sockaddr_in()
        var len = socklen_t(MemoryLayout<sockaddr_in>.size)
        let nameResult = withUnsafeMutablePointer(to: &boundAddr) { ptr in
            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                Darwin.getsockname(fd, sa, &len)
            }
        }
        precondition(nameResult == 0, "Failed to read bound UDP port")
        return UInt16(bigEndian: boundAddr.sin_port)
    }
}
