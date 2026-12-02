import CompanionKit
import CompanionShared
import SwiftUI

struct SettingsView: View {
    @ObservedObject var controller: EngineController

    var body: some View {
        Form {
            Section("This Mac") {
                LabeledContent("Device Name", value: controller.localDeviceName)
                LabeledContent("Device ID", value: controller.localDeviceId.isEmpty ? "Starting…" : controller.localDeviceId)
                LabeledContent("Downloads Folder", value: controller.downloadDirectoryURL.path)
            }

            Section("Sync") {
                Toggle("Automatically sync text clipboard", isOn: Binding(
                    get: { controller.clipboardSyncEnabled },
                    set: { controller.toggleClipboardSync($0) }
                ))

                if let device = controller.primaryDevice, device.paired {
                    Toggle("Mirror notifications from \(device.deviceName)", isOn: Binding(
                        get: { device.notificationsEnabled },
                        set: { controller.setNotificationsEnabled(deviceId: device.deviceId, enabled: $0) }
                    ))
                }
            }

            Section("Widget & App Group") {
                LabeledContent(
                    "App Group",
                    value: AppGroupStore.resolvedAppGroupIdentifier() ?? "Local fallback (unsigned build)"
                )
            }
        }
        .formStyle(.grouped)
        .frame(width: 460, height: 320)
    }
}
