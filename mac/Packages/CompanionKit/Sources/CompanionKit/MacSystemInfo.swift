import Darwin
import Foundation
import SystemConfiguration

public enum MacSystemInfo {
    private static let forbiddenChars = CharacterSet(charactersIn: "\"',;:.!?()[]<>")

    public static func friendlyComputerName() -> String {
        if let dynamic = SCDynamicStoreCopyComputerName(nil, nil) as String?,
           !dynamic.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return sanitizeKdeConnectDeviceName(dynamic, fallback: fallbackHardwareName())
        }
        if let host = Host.current().localizedName,
           !host.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return sanitizeKdeConnectDeviceName(host, fallback: fallbackHardwareName())
        }
        return fallbackHardwareName()
    }

    public static func hardwareModelMarketingName() -> String {
        var size: Int = 0
        sysctlbyname("hw.model", nil, &size, nil, 0)
        guard size > 0 else { return "Mac" }
        var buffer = [CChar](repeating: 0, count: size)
        guard sysctlbyname("hw.model", &buffer, &size, nil, 0) == 0 else {
            return "Mac"
        }
        let model = String(cString: buffer)
        if model.hasPrefix("MacBookAir") { return "MacBook Air" }
        if model.hasPrefix("MacBookPro") { return "MacBook Pro" }
        if model.hasPrefix("MacBook") { return "MacBook" }
        if model.hasPrefix("Macmini") { return "Mac mini" }
        if model.hasPrefix("MacStudio") { return "Mac Studio" }
        if model.hasPrefix("MacPro") { return "Mac Pro" }
        if model.hasPrefix("iMac") { return "iMac" }
        return "Mac"
    }

    private static func fallbackHardwareName() -> String {
        let model = hardwareModelMarketingName()
        let rawUser = NSFullUserName().trimmingCharacters(in: .whitespacesAndNewlines)
        let firstName = rawUser.split(separator: " ").first.map(String.init) ?? ""
        if firstName.isEmpty {
            return model
        }
        return sanitizeKdeConnectDeviceName("\(firstName)’s \(model)", fallback: model)
    }

    public static func sanitizeKdeConnectDeviceName(_ raw: String, fallback: String = "Mac") -> String {
        // KDE Connect rejects ASCII apostrophe ('), so normalize to typographic ’ (U+2019),
        // matching macOS's native SCDynamicStoreCopyComputerName format ("Sameer’s MacBook Air").
        let normalized = raw.replacingOccurrences(of: "'", with: "\u{2019}")
        var scalars: [UnicodeScalar] = []
        scalars.reserveCapacity(32)
        for scalar in normalized.unicodeScalars {
            if CharacterSet.controlCharacters.contains(scalar) { continue }
            if forbiddenChars.contains(scalar) { continue }
            scalars.append(scalar)
        }
        let cleaned = String(String.UnicodeScalarView(scalars))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else {
            return fallback
        }
        let clamped = String(cleaned.unicodeScalars.prefix(32))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return clamped.isEmpty ? fallback : clamped
    }
}
