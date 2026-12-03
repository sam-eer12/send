import AppKit
import CompanionKit
import CompanionShared
import SwiftUI

struct SettingsView: View {
    @ObservedObject var controller: EngineController

    var body: some View {
        TabView {
            GeneralSettingsTab(controller: controller)
                .tabItem {
                    Label("General", systemImage: "gearshape")
                }

            PermissionsSettingsTab(controller: controller)
                .tabItem {
                    Label("Permissions", systemImage: "person.crop.circle")
                }

            DevicesSettingsTab(controller: controller)
                .tabItem {
                    Label("Devices", systemImage: "laptopcomputer.and.iphone")
                }

            AboutSettingsTab(controller: controller)
                .tabItem {
                    Label("About", systemImage: "lifepreserver")
                }
        }
        .frame(width: 520, height: 420)
    }
}

private struct GeneralSettingsTab: View {
    @ObservedObject var controller: EngineController
    @ObservedObject var preferences: MacPreferences
    @State private var launchError: String?

    init(controller: EngineController) {
        self.controller = controller
        self.preferences = controller.preferences
    }

    var body: some View {
        Form {
            Section {
                Toggle("Launch at Login", isOn: Binding(
                    get: { preferences.launchAtLogin },
                    set: { enabled in
                        do {
                            try preferences.setLaunchAtLogin(enabled)
                            launchError = nil
                        } catch {
                            launchError = error.localizedDescription
                        }
                    }
                ))

                Toggle("Play Sound Effects", isOn: $preferences.soundEffectsEnabled)

                Toggle("Show Received File Popup", isOn: Binding(
                    get: { preferences.showReceivePopup },
                    set: { controller.setShowReceivePopup($0) }
                ))

                Toggle("Transfer Completion Notifications", isOn: $preferences.transferNotificationsEnabled)
            }

            if let launchError {
                Section {
                    Text(launchError)
                        .font(.caption)
                        .foregroundStyle(KinPalette.amber)
                }
            }

            Section("Downloads & Sync") {
                HStack {
                    Text("Save Files to")
                    Spacer()
                    Text(controller.downloadDirectoryURL.lastPathComponent)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Button("Choose…") {
                        pickDownloadFolder()
                    }
                    if !controller.isUsingDefaultDownloadsFolder {
                        Button("Reset") {
                            controller.resetDownloadDirectoryToDefault()
                        }
                    }
                }

                Toggle("Automatically Sync Text Clipboard", isOn: Binding(
                    get: { controller.clipboardSyncEnabled },
                    set: { controller.toggleClipboardSync($0) }
                ))

                if let device = controller.primaryDevice, device.paired {
                    Toggle("Mirror Notifications from \(device.deviceName)", isOn: Binding(
                        get: { device.notificationsEnabled },
                        set: { controller.setNotificationsEnabled(deviceId: device.deviceId, enabled: $0) }
                    ))
                }
            }
        }
        .formStyle(.grouped)
    }

    private func pickDownloadFolder() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.directoryURL = controller.downloadDirectoryURL
        if panel.runModal() == .OK, let url = panel.url {
            controller.setDownloadDirectory(url)
        }
    }
}

private struct PermissionsSettingsTab: View {
    @ObservedObject var controller: EngineController
    @ObservedObject var permissions: PermissionManager
    @State private var showingRenameSheet = false
    @State private var draftName = ""

    init(controller: EngineController) {
        self.controller = controller
        self.permissions = controller.permissions
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                VStack(spacing: 10) {
                    ZStack {
                        Circle()
                            .fill(KinPalette.avatarGradient)
                            .frame(width: 64, height: 64)
                        Image("ms_computer")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 30, height: 30)
                            .foregroundStyle(.white)
                    }

                    Text(controller.localDeviceName)
                        .font(.title3.bold())

                    Text(controller.localDeviceId.isEmpty ? "Starting engine…" : controller.localDeviceId)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)

                    HStack(spacing: 10) {
                        Button("Edit Name") {
                            draftName = controller.localDeviceName
                            showingRenameSheet = true
                        }
                        Button("Reset to Mac Name") {
                            controller.resetDeviceNameToMacDefault()
                        }
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(16)
                .kinGlassSurface(cornerRadius: 16)

                VStack(spacing: 10) {
                    PermissionStatusRow(
                        title: "Local Network",
                        subtitle: "Discovers and pairs with your Android phone on local Wi-Fi.",
                        icon: "wifi",
                        status: permissions.localNetworkStatus,
                        actionTitle: "System Settings",
                        onAction: { permissions.openLocalNetworkSettings() }
                    )

                    PermissionStatusRow(
                        title: "Notifications",
                        subtitle: "Displays mirrored Android notifications and transfer alerts.",
                        icon: "bell.badge",
                        status: permissions.notificationStatus,
                        actionTitle: permissions.notificationStatus == .notDetermined ? "Allow" : "System Settings",
                        onAction: {
                            if permissions.notificationStatus == .notDetermined {
                                permissions.requestNotifications()
                            } else {
                                permissions.openNotificationSettings()
                            }
                        }
                    )

                    PermissionStatusRow(
                        title: "Downloads Folder",
                        subtitle: controller.downloadDirectoryURL.path,
                        icon: "folder",
                        status: permissions.downloadFolderStatus,
                        actionTitle: "System Settings",
                        onAction: { permissions.openFilesAndFoldersSettings() }
                    )
                }
            }
            .padding(18)
        }
        .sheet(isPresented: $showingRenameSheet) {
            RenameDeviceSheet(
                currentName: $draftName,
                onCancel: { showingRenameSheet = false },
                onSave: {
                    controller.setDeviceName(draftName)
                    showingRenameSheet = false
                }
            )
        }
        .onAppear {
            permissions.refreshAll(downloadFolderPath: controller.downloadDirectoryPath)
            permissions.probeLocalNetwork()
        }
    }
}

private struct DevicesSettingsTab: View {
    @ObservedObject var controller: EngineController
    @State private var showingRenameSheet = false
    @State private var draftName = ""
    @State private var showingSetupGuide = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(spacing: 0) {
                    // This computer row
                    HStack(spacing: 12) {
                        ZStack {
                            Circle()
                                .fill(KinPalette.avatarGradient)
                                .frame(width: 40, height: 40)
                            Image("ms_computer")
                                .renderingMode(.template)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 19, height: 19)
                                .foregroundStyle(.white)
                        }

                        VStack(alignment: .leading, spacing: 2) {
                            Text(controller.localDeviceName)
                                .font(.headline)
                            HStack(spacing: 4) {
                                Text("This computer")
                                if let bat = controller.localBattery {
                                    Text("·")
                                    Text("\(bat.charge)%")
                                    if bat.isCharging {
                                        Image(systemName: "bolt.fill")
                                            .font(.caption2)
                                            .foregroundStyle(KinPalette.emerald)
                                    }
                                }
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }

                        Spacer()

                        Button("Rename") {
                            draftName = controller.localDeviceName
                            showingRenameSheet = true
                        }
                    }
                    .padding(14)

                    ForEach(controller.devices, id: \.deviceId) { device in
                        Divider()
                            .padding(.horizontal, 14)
                        HStack(spacing: 12) {
                            ZStack {
                                Circle()
                                    .fill(device.paired ? AnyShapeStyle(KinPalette.avatarGradient) : AnyShapeStyle(Color.secondary.opacity(0.25)))
                                    .frame(width: 40, height: 40)
                                Image(systemName: device.reachability == .connected ? "iphone" : "iphone.slash")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(.white)
                            }

                            VStack(alignment: .leading, spacing: 2) {
                                Text(device.deviceName)
                                    .font(.headline)
                                HStack(spacing: 4) {
                                    Text(device.paired ? (device.reachability == .connected ? "Phone · Connected" : "Phone · Offline") : "Phone · Nearby")
                                    if let bat = device.battery {
                                        Text("· \(bat.charge)%")
                                    }
                                }
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            }

                            Spacer()

                            if device.paired {
                                Button {
                                    controller.forgetDevice(deviceId: device.deviceId)
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.plain)
                                .help("Unpair device")
                            } else {
                                Button("Pair") {
                                    controller.startPairing(deviceId: device.deviceId)
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(KinPalette.cobalt)
                                .controlSize(.small)
                                .disabled(device.reachability != .connected)
                            }
                        }
                        .padding(14)
                    }
                }
                .kinGlassSurface(cornerRadius: 16)

                HStack {
                    Button("Set Up Another Device…") {
                        showingSetupGuide = true
                    }
                    Spacer()
                    Button("Refresh") {
                        controller.refreshDiscovery()
                    }
                }
            }
            .padding(18)
        }
        .sheet(isPresented: $showingRenameSheet) {
            RenameDeviceSheet(
                currentName: $draftName,
                onCancel: { showingRenameSheet = false },
                onSave: {
                    controller.setDeviceName(draftName)
                    showingRenameSheet = false
                }
            )
        }
        .sheet(isPresented: $showingSetupGuide) {
            SetupAnotherDeviceSheet(
                controller: controller,
                onClose: { showingSetupGuide = false }
            )
        }
    }
}

private struct AboutSettingsTab: View {
    @ObservedObject var controller: EngineController

    var body: some View {
        Form {
            Section("Kin for macOS") {
                LabeledContent("Version", value: appVersion())
                LabeledContent("Engine", value: "companion-core \(engineVersion()) (KDE Connect v8)")
                LabeledContent("Mac Name", value: controller.localDeviceName)
                LabeledContent(
                    "App Group Widget",
                    value: AppGroupStore.resolvedAppGroupIdentifier() ?? "Local fallback (unsigned build)"
                )
            }

            Section("Diagnostics") {
                HStack {
                    Text("Local-Network Discovery")
                    Spacer()
                    Button("Refresh Discovery") {
                        controller.refreshDiscovery()
                    }
                }
            }
        }
        .formStyle(.grouped)
    }

    private func appVersion() -> String {
        let short = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.1.0"
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
        return "\(short) (\(build))"
    }
}

private struct RenameDeviceSheet: View {
    @Binding var currentName: String
    let onCancel: () -> Void
    let onSave: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Rename This Mac")
                .font(.headline)
            Text("This name is shown on your paired Android phone when sharing files or viewing battery status.")
                .font(.caption)
                .foregroundStyle(.secondary)
            TextField("Mac Name", text: $currentName)
                .textFieldStyle(.roundedBorder)
                .onSubmit { onSave() }
            HStack {
                Spacer()
                Button("Cancel", action: onCancel)
                Button("Save", action: onSave)
                    .buttonStyle(.borderedProminent)
                    .tint(KinPalette.cobalt)
                    .disabled(currentName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
        .padding(20)
        .frame(width: 360)
    }
}

private struct SetupAnotherDeviceSheet: View {
    @ObservedObject var controller: EngineController
    let onClose: () -> Void
    @State private var ipAddress = ""

    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: "laptopcomputer.and.iphone")
                .font(.system(size: 40))
                .foregroundStyle(.secondary)

            VStack(spacing: 6) {
                Text("Pair another device on local Wi-Fi")
                    .font(.title2.bold())
                    .multilineTextAlignment(.center)
                Text("Set up Kin on your Android phone to send photos, videos, files, and battery updates directly over Wi-Fi.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }

            VStack(alignment: .leading, spacing: 12) {
                stepRow(number: "1", text: "Open Kin on your Android phone on the same Wi-Fi network.")
                stepRow(number: "2", text: "Tap Start Link so your phone announces itself to \(controller.localDeviceName).")
                stepRow(number: "3", text: "Tap Pair on either device and confirm the matching 8-character code.")
            }
            .padding(16)
            .kinGlassSurface(cornerRadius: 16)

            HStack(spacing: 8) {
                TextField("Or connect directly by IP (e.g. 192.168.1.42)", text: $ipAddress)
                    .textFieldStyle(.roundedBorder)
                Button("Connect") {
                    let trimmed = ipAddress.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !trimmed.isEmpty {
                        controller.connectByAddress(trimmed)
                        ipAddress = ""
                    }
                }
                .disabled(ipAddress.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || controller.isConnectingByAddress)
            }

            HStack {
                Button("Refresh Discovery") {
                    controller.refreshDiscovery()
                }
                Spacer()
                Button("Done", action: onClose)
                    .buttonStyle(.borderedProminent)
                    .tint(KinPalette.cobalt)
            }
        }
        .padding(22)
        .frame(width: 440)
    }

    private func stepRow(number: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(number)
                .font(.caption.bold())
                .foregroundStyle(.white)
                .frame(width: 24, height: 24)
                .background(KinPalette.avatarGradient, in: Circle())
            Text(text)
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
