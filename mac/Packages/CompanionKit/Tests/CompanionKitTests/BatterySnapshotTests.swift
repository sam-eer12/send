import CompanionCoreBindings
import CompanionKit
import CompanionShared
import Darwin
import Foundation
import XCTest

private final class DummyListener: EngineEventListener, @unchecked Sendable {
    func onEvent(event: EngineEvent) {}
}

final class BatterySnapshotTests: XCTestCase {
    func testBatterySnapshotCodableAndStaleness() throws {
        let now = Date(timeIntervalSince1970: 1_727_300_000)
        let fresh = BatterySnapshot(
            deviceId: "abc",
            phoneName: "Pixel Phone",
            charge: 82,
            isCharging: true,
            isConnected: true,
            sampledAt: now,
            lastSeenAt: now
        )
        XCTAssertFalse(fresh.isStale(referenceDate: now.addingTimeInterval(60)))
        XCTAssertTrue(fresh.isStale(referenceDate: now.addingTimeInterval(1000)))
        XCTAssertEqual(fresh.statusSummary, "Charging")

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("companion-kit-tests-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let store = AppGroupStore(baseDirectoryURL: tempDir)
        let wrote = try store.save(fresh, requestWidgetReload: false)
        XCTAssertTrue(wrote)

        let wroteAgain = try store.save(fresh, requestWidgetReload: false)
        XCTAssertFalse(wroteAgain)

        let loaded = store.load()
        XCTAssertEqual(loaded, fresh)

        let dual = BatterySnapshot(
            deviceId: "abc",
            phoneName: "Pixel Phone",
            charge: 50,
            isCharging: false,
            isConnected: true,
            sampledAt: now,
            lastSeenAt: now,
            macName: "Sameer\u{2019}s MacBook Air",
            macCharge: 79,
            macIsCharging: true
        )
        XCTAssertTrue(try store.save(dual, requestWidgetReload: false))
        let loadedDual = store.load()
        XCTAssertEqual(loadedDual?.macName, "Sameer\u{2019}s MacBook Air")
        XCTAssertEqual(loadedDual?.macCharge, 79)
        XCTAssertEqual(loadedDual?.macIsCharging, true)
    }

    func testCompanionEngineUniFFILifecycle() throws {
        XCTAssertEqual(engineVersion(), "0.1.0")

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("companion-engine-tests-\(UUID().uuidString)", isDirectory: true)
        let dataDir = tempDir.appendingPathComponent("data", isDirectory: true)
        let downloadDir = tempDir.appendingPathComponent("downloads", isDirectory: true)
        try FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: downloadDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let engine = try CompanionEngine.start(
            config: EngineConfig(
                dataDir: dataDir.path,
                downloadDir: downloadDir.path,
                deviceName: "SwiftTestMac",
                enableSystemClipboard: false,
                discoveryLoopback: true,
                discoveryPort: freeLoopbackUdpPort()
            ),
            listener: DummyListener()
        )
        XCTAssertFalse(engine.localDeviceId().isEmpty)
        XCTAssertEqual(engine.localDeviceName(), "SwiftTestMac")
        XCTAssertEqual(try engine.listDevices(), [])
        try engine.announceDiscovery()
        XCTAssertThrowsError(try engine.connectAddress(address: "0.0.0.0")) { error in
            XCTAssertTrue("\(error)".contains("invalid_address"))
        }
        XCTAssertThrowsError(try engine.connectAddress(address: "nothing.invalid")) { error in
            XCTAssertTrue("\(error)".contains("unresolvable_address"))
        }
        XCTAssertThrowsError(try engine.setDeviceAddresses(deviceId: "missing", addresses: ["10.0.0.2"])) { error in
            XCTAssertTrue("\(error)".contains("device_not_found"))
        }
        try engine.shutdown()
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
