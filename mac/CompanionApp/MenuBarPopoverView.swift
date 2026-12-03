import AppKit
import CompanionKit
import SwiftUI
import UniformTypeIdentifiers

struct MenuBarPopoverView: View {
    @ObservedObject var controller: EngineController
    let onOpenMainWindow: () -> Void
    let onOpenPermissions: () -> Void

    @Environment(\.openSettings) private var openSettings
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var searchText = ""
    @State private var showingConnectByIP = false
    @State private var addressInput = ""
    @FocusState private var searchFocused: Bool

    private var filteredDevices: [DeviceInfo] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let ordered = controller.devices.sorted { lhs, rhs in
            if lhs.paired != rhs.paired { return lhs.paired && !rhs.paired }
            if lhs.reachability != rhs.reachability { return lhs.reachability == .connected }
            return lhs.deviceName.localizedCaseInsensitiveCompare(rhs.deviceName) == .orderedAscending
        }
        guard !query.isEmpty else { return ordered }
        return ordered.filter { $0.deviceName.localizedCaseInsensitiveContains(query) }
    }

    var body: some View {
        KinGlassContainer(spacing: 12) {
            VStack(spacing: 12) {
                headerRow

                searchBar

                if showingConnectByIP {
                    connectByIPCard
                        .transition(.opacity.combined(with: .scale(scale: reduceMotion ? 1.0 : 0.96)))
                }

                if !controller.activePairings.isEmpty {
                    VStack(spacing: 8) {
                        ForEach(controller.activePairings, id: \.pairingId) { pairing in
                            pairingRow(pairing)
                        }
                    }
                }

                devicesList

                if let error = controller.lastError, !error.isEmpty {
                    Text(error)
                        .font(.caption)
                        .foregroundStyle(KinPalette.amber)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .lineLimit(2)
                }
            }
            .padding(14)
            .frame(width: 320)
        }
        .onAppear {
            if !controller.isRunning {
                controller.start()
            }
        }
    }

    private var headerRow: some View {
        HStack {
            Menu {
                Button("Connect by IP…") {
                    withAnimation(KinMotion.easeOut(0.18)) {
                        showingConnectByIP.toggle()
                    }
                }
                Button("Refresh Discovery") {
                    controller.refreshDiscovery()
                }
                Button("Open Kin Window") {
                    NSApp.activate(ignoringOtherApps: true)
                    onOpenMainWindow()
                }
                Button("Permissions…") {
                    NSApp.activate(ignoringOtherApps: true)
                    onOpenPermissions()
                }

                Divider()

                Button("Settings…") {
                    NSApp.activate(ignoringOtherApps: true)
                    openSettings()
                }
                Button("Quit Kin") {
                    controller.stop()
                    NSApp.terminate(nil)
                }

                Divider()

                Text("Kin v\(appVersionString())")
            } label: {
                Image(systemName: "gearshape")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .menuStyle(.borderlessButton)
            .menuIndicator(.hidden)
            .fixedSize()

            Spacer()

            Text("Kin")
                .font(.system(size: 14, weight: .bold))

            Spacer()

            HStack(spacing: 5) {
                let anyConnected = controller.devices.contains { $0.paired && $0.reachability == .connected }
                Circle()
                    .fill(anyConnected ? KinPalette.emerald : Color.secondary.opacity(0.45))
                    .frame(width: 8, height: 8)
            }
            .frame(width: 28, alignment: .trailing)
        }
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            Image("ms_search")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 15, height: 15)
                .foregroundStyle(.secondary)

            TextField("Find Devices", text: $searchText)
                .textFieldStyle(.plain)
                .font(.system(size: 13))
                .focused($searchFocused)

            if !searchText.isEmpty {
                Button {
                    searchText = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .kinGlassCapsule(interactive: false)
        .overlay {
            Capsule()
                .strokeBorder(
                    searchFocused ? KinPalette.cobalt.opacity(0.85) : Color.clear,
                    lineWidth: 1.5
                )
        }
    }

    private var connectByIPCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Connect by IP or Hostname")
                .font(.caption.bold())
                .foregroundStyle(.secondary)
            HStack(spacing: 8) {
                TextField("192.168.1.42", text: $addressInput)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit { submitAddress() }

                Button("Connect") {
                    submitAddress()
                }
                .buttonStyle(.borderedProminent)
                .tint(KinPalette.cobalt)
                .controlSize(.small)
                .disabled(
                    controller.isConnectingByAddress ||
                        addressInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                )
            }
        }
        .padding(10)
        .kinGlassSurface(cornerRadius: 14)
    }

    private func pairingRow(_ pairing: PairingInfo) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Pair with \(pairing.deviceName)")
                    .font(.subheadline.bold())
                Spacer()
                if let code = pairing.verificationKey {
                    Text(code)
                        .font(.caption.monospaced().bold())
                        .foregroundStyle(KinPalette.cyan)
                }
            }
            HStack(spacing: 8) {
                if pairing.direction == .incoming {
                    Button("Accept") {
                        controller.acceptPairing(pairingId: pairing.pairingId)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(KinPalette.cobalt)
                    .controlSize(.small)
                }
                Button(pairing.direction == .incoming ? "Decline" : "Cancel") {
                    controller.cancelPairing(pairingId: pairing.pairingId)
                }
                .controlSize(.small)
            }
        }
        .padding(10)
        .kinGlassSurface(cornerRadius: 14, tint: KinPalette.cobalt)
    }

    @ViewBuilder
    private var devicesList: some View {
        if filteredDevices.isEmpty {
            VStack(spacing: 8) {
                Image("ms_computer")
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 24, height: 24)
                    .foregroundStyle(.secondary)
                Text(searchText.isEmpty ? "Searching local Wi-Fi…" : "No matching devices")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Text("Open Kin on your Android phone on the same Wi-Fi.")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 18)
        } else {
            ScrollView {
                VStack(spacing: 4) {
                    ForEach(filteredDevices, id: \.deviceId) { device in
                        MenuBarDeviceRow(
                            device: device,
                            onSendFiles: { urls in
                                controller.sendFiles(deviceId: device.deviceId, urls: urls)
                            },
                            onPickFiles: {
                                openFilePicker(for: device.deviceId)
                            },
                            onPair: {
                                controller.startPairing(deviceId: device.deviceId)
                            },
                            onSendClipboard: {
                                if let text = NSPasteboard.general.string(forType: .string), !text.isEmpty {
                                    controller.sendClipboard(deviceId: device.deviceId, text: text)
                                }
                            }
                        )
                    }
                }
            }
            .frame(maxHeight: 260)
        }
    }

    private func submitAddress() {
        let trimmed = addressInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !controller.isConnectingByAddress else { return }
        controller.connectByAddress(trimmed)
        addressInput = ""
        withAnimation(KinMotion.easeOut(0.18)) {
            showingConnectByIP = false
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

    private func appVersionString() -> String {
        let short = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.1.0"
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
        return "\(short) (\(build))"
    }
}

private struct MenuBarDeviceRow: View {
    let device: DeviceInfo
    let onSendFiles: ([URL]) -> Void
    let onPickFiles: () -> Void
    let onPair: () -> Void
    let onSendClipboard: () -> Void

    @State private var isHovered = false
    @State private var isDropTargeted = false

    private var isReady: Bool {
        device.paired && device.reachability == .connected
    }

    var body: some View {
        Button {
            if isReady {
                onPickFiles()
            } else if !device.paired && device.reachability == .connected {
                onPair()
            }
        } label: {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(isReady ? AnyShapeStyle(KinPalette.avatarGradient) : AnyShapeStyle(Color.secondary.opacity(0.22)))
                        .frame(width: 38, height: 38)

                    if device.deviceType == .phone || device.deviceType == .tablet {
                        Image(systemName: device.reachability == .connected ? "iphone" : "iphone.slash")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(isReady ? .white : .secondary)
                    } else {
                        Image("ms_computer")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 18, height: 18)
                            .foregroundStyle(isReady ? .white : .secondary)
                    }
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(device.deviceName)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    HStack(spacing: 4) {
                        Text(subtitleText)
                        if let battery = device.battery {
                            Text("·")
                            Text("\(battery.charge)%")
                            if battery.isCharging {
                                Image(systemName: "bolt.fill")
                                    .font(.system(size: 9))
                                    .foregroundStyle(KinPalette.emerald)
                            }
                        }
                    }
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                }

                Spacer(minLength: 6)

                if isHovered && isReady {
                    Button {
                        onSendClipboard()
                    } label: {
                        Image("ms_file_copy")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 14, height: 14)
                            .foregroundStyle(.secondary)
                            .padding(6)
                    }
                    .buttonStyle(KinPressButtonStyle(cornerRadius: 8))
                    .help("Send Clipboard")
                } else {
                    Image(systemName: device.deviceType == .phone ? "iphone" : "laptopcomputer")
                        .font(.system(size: 13))
                        .foregroundStyle(.tertiary)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(KinPressButtonStyle(cornerRadius: 12))
        .overlay {
            if isDropTargeted {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(KinPalette.cobalt, lineWidth: 2)
            }
        }
        .onHover { hovering in
            withAnimation(KinMotion.easeOut(0.14)) {
                isHovered = hovering
            }
        }
        .onDrop(of: [.fileURL], isTargeted: $isDropTargeted) { providers in
            guard isReady else { return false }
            for provider in providers {
                _ = provider.loadObject(ofClass: URL.self) { url, _ in
                    guard let url else { return }
                    Task { @MainActor in
                        onSendFiles([url])
                    }
                }
            }
            return true
        }
    }

    private var subtitleText: String {
        switch (device.paired, device.reachability) {
        case (true, .connected): return "Click or drop files to send"
        case (true, .discovered), (true, .unavailable): return "Offline"
        case (false, .connected): return "Nearby · Click to pair"
        case (false, .discovered): return "Discovered"
        case (false, .unavailable): return "Unavailable"
        }
    }
}
