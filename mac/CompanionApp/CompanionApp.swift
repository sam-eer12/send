import AppKit
import CompanionKit
import SwiftUI
import UniformTypeIdentifiers

@main
struct CompanionApp: App {
    @StateObject private var controller = EngineController()
    @Environment(\.openWindow) private var openWindow

    var body: some Scene {
        MenuBarExtra {
            menuBarContent
        } label: {
            menuBarLabel
        }

        Window("Android–Mac Companion", id: "main") {
            ContentView(controller: controller)
                .frame(minWidth: 740, minHeight: 500)
                .onAppear {
                    if !controller.isRunning {
                        controller.start()
                    }
                }
        }
        .defaultSize(width: 860, height: 560)

        Settings {
            SettingsView(controller: controller)
        }
    }

    @ViewBuilder
    private var menuBarLabel: some View {
        HStack(spacing: 4) {
            if let device = controller.primaryDevice,
               device.paired,
               device.reachability == .connected,
               let battery = device.battery {
                Image(systemName: battery.isCharging ? "battery.100.bolt" : "iphone")
                Text("\(battery.charge)%")
            } else if controller.primaryDevice?.reachability == .connected {
                Image(systemName: "iphone.radiowaves.left.and.right")
            } else {
                Image(systemName: "iphone.slash")
            }
        }
        .onAppear {
            if !controller.isRunning {
                controller.start()
            }
        }
    }

    @ViewBuilder
    private var menuBarContent: some View {
        if let device = controller.primaryDevice {
            Text("\(device.deviceName) · \(statusText(for: device))")
            if let battery = device.battery {
                Text("Battery: \(battery.charge)%\(battery.isCharging ? " (Charging)" : "")")
            }
            if device.paired, device.lastSeenMs > 0 {
                Text("Last seen \(Date(timeIntervalSince1970: Double(device.lastSeenMs) / 1000), style: .relative) ago")
            }
            Divider()

            if device.paired && device.reachability == .connected {
                Button("Send Files…") {
                    openFilePicker(for: device.deviceId)
                }
                Button("Send Clipboard") {
                    if let text = NSPasteboard.general.string(forType: .string), !text.isEmpty {
                        controller.sendClipboard(deviceId: device.deviceId, text: text)
                    }
                }
                Divider()
            }
        } else {
            Text("Searching on local network…")
            Divider()
        }

        Button("Open Companion Window") {
            NSApp.activate(ignoringOtherApps: true)
            openWindow(id: "main")
        }

        SettingsLink {
            Text("Settings…")
        }

        Divider()

        Button("Quit Android–Mac Companion") {
            controller.stop()
            NSApp.terminate(nil)
        }
        .keyboardShortcut("q")
    }

    private func statusText(for device: DeviceInfo) -> String {
        switch device.reachability {
        case .connected: return device.paired ? "Connected" : "Nearby"
        case .discovered: return "Discovered"
        case .unavailable: return "Offline"
        }
    }

    private func openFilePicker(for deviceId: String) {
        NSApp.activate(ignoringOtherApps: true)
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        panel.canChooseFiles = true
        if panel.runModal() == .OK {
            controller.sendFiles(deviceId: deviceId, urls: panel.urls)
        }
    }
}
