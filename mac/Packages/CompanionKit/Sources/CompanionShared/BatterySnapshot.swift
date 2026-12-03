import Foundation

public struct BatterySnapshot: Codable, Equatable, Sendable {
    public let schemaVersion: Int
    public let deviceId: String
    public let phoneName: String
    public let charge: Int?
    public let isCharging: Bool
    public let isConnected: Bool
    public let sampledAt: Date?
    public let lastSeenAt: Date
    public let macName: String?
    public let macCharge: Int?
    public let macIsCharging: Bool?

    public init(
        schemaVersion: Int = 1,
        deviceId: String,
        phoneName: String,
        charge: Int?,
        isCharging: Bool,
        isConnected: Bool,
        sampledAt: Date?,
        lastSeenAt: Date,
        macName: String? = nil,
        macCharge: Int? = nil,
        macIsCharging: Bool? = nil
    ) {
        self.schemaVersion = schemaVersion
        self.deviceId = deviceId
        self.phoneName = phoneName
        self.charge = charge
        self.isCharging = isCharging
        self.isConnected = isConnected
        self.sampledAt = sampledAt
        self.lastSeenAt = lastSeenAt
        self.macName = macName
        self.macCharge = macCharge
        self.macIsCharging = macIsCharging
    }

    public func isStale(referenceDate: Date = Date(), maxAge: TimeInterval = 900) -> Bool {
        guard isConnected else { return true }
        guard let sampledAt else { return true }
        return referenceDate.timeIntervalSince(sampledAt) > maxAge
    }

    public var statusSummary: String {
        if !isConnected {
            return "Offline"
        }
        if isCharging {
            return "Charging"
        }
        return "Connected"
    }
}
