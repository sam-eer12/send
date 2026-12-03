import CompanionShared
import Foundation
import IOKit.ps

@MainActor
final class MacBatteryMonitor {
    private let onChange: (LocalBatteryReading?) -> Void
    private var lastReading: LocalBatteryReading?
    private var runLoopSource: CFRunLoopSource?
    private var fallbackTimer: Timer?

    init(onChange: @escaping (LocalBatteryReading?) -> Void) {
        self.onChange = onChange
    }

    func start() {
        poll(forceEmit: true)

        let context = UnsafeMutableRawPointer(Unmanaged.passUnretained(self).toOpaque())
        if let source = IOPSNotificationCreateRunLoopSource({ context in
            guard let context else { return }
            let monitor = Unmanaged<MacBatteryMonitor>.fromOpaque(context).takeUnretainedValue()
            Task { @MainActor in
                monitor.poll(forceEmit: false)
            }
        }, context)?.takeRetainedValue() {
            runLoopSource = source
            CFRunLoopAddSource(CFRunLoopGetMain(), source, .defaultMode)
        }

        fallbackTimer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.poll(forceEmit: false)
            }
        }
    }

    func stop() {
        fallbackTimer?.invalidate()
        fallbackTimer = nil
        if let source = runLoopSource {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), source, .defaultMode)
            runLoopSource = nil
        }
    }

    private func poll(forceEmit: Bool) {
        let current = MacLocalBattery.current()
        if forceEmit || current != lastReading {
            lastReading = current
            onChange(current)
        }
    }
}
