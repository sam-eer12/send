import Foundation
import IOKit.ps

public struct LocalBatteryReading: Codable, Equatable, Sendable {
    public let charge: Int
    public let isCharging: Bool
    public let isOnACPower: Bool

    public init(charge: Int, isCharging: Bool, isOnACPower: Bool) {
        self.charge = min(max(charge, 0), 100)
        self.isCharging = isCharging
        self.isOnACPower = isOnACPower
    }
}

public enum MacLocalBattery {
    public static func current() -> LocalBatteryReading? {
        guard let info = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(info)?.takeRetainedValue() as? [CFTypeRef] else {
            return nil
        }

        for source in list {
            guard let description = IOPSGetPowerSourceDescription(info, source)?.takeUnretainedValue() as? [String: Any] else {
                continue
            }
            if let isPresent = description[kIOPSIsPresentKey as String] as? Bool, !isPresent {
                continue
            }
            let type = description[kIOPSTypeKey as String] as? String
            if let type, type != (kIOPSInternalBatteryType as String) {
                continue
            }
            guard let currentCapacity = description[kIOPSCurrentCapacityKey as String] as? Int,
                  let maxCapacity = description[kIOPSMaxCapacityKey as String] as? Int,
                  maxCapacity > 0 else {
                continue
            }

            let charge = Int((Double(currentCapacity) / Double(maxCapacity) * 100.0).rounded())
            let isCharging = (description[kIOPSIsChargingKey as String] as? Bool) ?? false
            let powerSourceState = description[kIOPSPowerSourceStateKey as String] as? String
            let isOnACPower = powerSourceState == (kIOPSACPowerValue as String)

            return LocalBatteryReading(
                charge: charge,
                isCharging: isCharging,
                isOnACPower: isOnACPower
            )
        }
        return nil
    }
}
