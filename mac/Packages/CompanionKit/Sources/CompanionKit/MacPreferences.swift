import AppKit
import Foundation
import ServiceManagement

public enum SoundCue: String, Sendable {
    case pairingRequested
    case pairingAccepted
    case transferCompleted
    case transferFailed
}

@MainActor
public final class MacPreferences: ObservableObject {
    private enum Keys {
        static let showReceivePopup = "companion.showReceivePopup"
        static let soundEffectsEnabled = "companion.soundEffectsEnabled"
        static let transferNotificationsEnabled = "companion.transferNotificationsEnabled"
        static let hasCompletedOnboarding = "companion.hasCompletedOnboarding"
        static let hasInitializedFriendlyDeviceName = "companion.hasInitializedFriendlyDeviceName"
    }

    private let defaults: UserDefaults
    private let enableLoginItemService: Bool

    @Published public var showReceivePopup: Bool {
        didSet { defaults.set(showReceivePopup, forKey: Keys.showReceivePopup) }
    }

    @Published public var soundEffectsEnabled: Bool {
        didSet { defaults.set(soundEffectsEnabled, forKey: Keys.soundEffectsEnabled) }
    }

    @Published public var transferNotificationsEnabled: Bool {
        didSet { defaults.set(transferNotificationsEnabled, forKey: Keys.transferNotificationsEnabled) }
    }

    @Published public var hasCompletedOnboarding: Bool {
        didSet { defaults.set(hasCompletedOnboarding, forKey: Keys.hasCompletedOnboarding) }
    }

    @Published public var hasInitializedFriendlyDeviceName: Bool {
        didSet { defaults.set(hasInitializedFriendlyDeviceName, forKey: Keys.hasInitializedFriendlyDeviceName) }
    }

    @Published public private(set) var launchAtLogin: Bool = false

    public init(
        defaults: UserDefaults = .standard,
        enableLoginItemService: Bool = Bundle.main.bundleURL.pathExtension == "app" && Bundle.main.bundleIdentifier != nil
    ) {
        self.defaults = defaults
        self.enableLoginItemService = enableLoginItemService
        self.showReceivePopup = defaults.object(forKey: Keys.showReceivePopup) as? Bool ?? true
        self.soundEffectsEnabled = defaults.object(forKey: Keys.soundEffectsEnabled) as? Bool ?? true
        self.transferNotificationsEnabled = defaults.object(forKey: Keys.transferNotificationsEnabled) as? Bool ?? true
        self.hasCompletedOnboarding = defaults.object(forKey: Keys.hasCompletedOnboarding) as? Bool ?? false
        self.hasInitializedFriendlyDeviceName = defaults.object(forKey: Keys.hasInitializedFriendlyDeviceName) as? Bool ?? false
        refreshLaunchAtLogin()
    }

    public func refreshLaunchAtLogin() {
        guard enableLoginItemService else { return }
        launchAtLogin = SMAppService.mainApp.status == .enabled
    }

    public func setLaunchAtLogin(_ enabled: Bool) throws {
        guard enableLoginItemService else {
            launchAtLogin = enabled
            return
        }
        if enabled {
            try SMAppService.mainApp.register()
        } else {
            try SMAppService.mainApp.unregister()
        }
        refreshLaunchAtLogin()
    }

    public func playSound(_ cue: SoundCue) {
        guard soundEffectsEnabled,
              Bundle.main.bundleURL.pathExtension == "app",
              Bundle.main.bundleIdentifier != nil else { return }
        let name: NSSound.Name = switch cue {
        case .pairingRequested: "Ping"
        case .pairingAccepted: "Hero"
        case .transferCompleted: "Glass"
        case .transferFailed: "Basso"
        }
        NSSound(named: name)?.play()
    }
}
