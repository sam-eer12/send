import AppKit
import CompanionKit
import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @ObservedObject var controller: EngineController
    @Binding var showingPermissionsSheet: Bool

    @State private var replyDrafts: [String: String] = [:]
    @State private var isDropTargeted = false
    @State private var showingConnectByIP = false
    @State private var addressInput = ""
    @State private var searchText = ""

    private var filteredDevices: [DeviceInfo] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return controller.devices }
        return controller.devices.filter { $0.deviceName.localizedCaseInsensitiveContains(q) }
    }

    var body: some View {
        NavigationSplitView {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    Image("ms_search")
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 14, height: 14)
                        .foregroundStyle(.secondary)
                    TextField("Search Devices", text: $searchText)
                        .textFieldStyle(.plain)
                        .font(.callout)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .kinGlassCapsule()
                .padding(.horizontal, 10)
                .padding(.top, 8)
                .padding(.bottom, 6)

                List(selection: $controller.selectedDeviceId) {
                    if !controller.activePairings.isEmpty {
                        Section("Pairing Requests") {
                            ForEach(controller.activePairings, id: \.pairingId) { pairing in
                                PairingBannerRow(pairing: pairing, controller: controller)
                            }
                        }
                    }

                    Section("Devices") {
                        if filteredDevices.isEmpty {
                            Text(searchText.isEmpty ? "Searching local Wi-Fi for Android devices…" : "No matching devices")
                                .foregroundStyle(.secondary)
                                .font(.callout)
                        } else {
                            ForEach(filteredDevices, id: \.deviceId) { device in
                                DeviceSidebarRow(device: device)
                                    .tag(device.deviceId)
                            }
                        }
                    }
                }
                .listStyle(.sidebar)
            }
            .toolbar {
                ToolbarItem {
                    Button {
                        showingConnectByIP = true
                    } label: {
                        Label("Connect by IP…", systemImage: "network")
                    }
                    .popover(isPresented: $showingConnectByIP) {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Connect by IP or Hostname")
                                .font(.headline)
                            TextField("192.168.1.42 or phone.local", text: $addressInput)
                                .textFieldStyle(.roundedBorder)
                                .frame(width: 240)
                                .onSubmit { submitAddress() }
                            HStack {
                                Spacer()
                                Button("Cancel") { showingConnectByIP = false }
                                Button("Connect") { submitAddress() }
                                    .buttonStyle(.borderedProminent)
                                    .tint(KinPalette.cobalt)
                                    .disabled(
                                        controller.isConnectingByAddress ||
                                            addressInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                    )
                            }
                        }
                        .padding(14)
                    }
                }
                ToolbarItem {
                    Button {
                        controller.refreshDiscovery()
                    } label: {
                        Label("Refresh", systemImage: "arrow.clockwise")
                    }
                }
            }
        } detail: {
            if let device = selectedDevice {
                deviceDetail(device)
            } else {
                ContentUnavailableView(
                    "No Device Selected",
                    systemImage: "iphone.and.arrow.forward",
                    description: Text("Ensure your Android phone and \(controller.localDeviceName) are on the same Wi-Fi network.")
                )
            }
        }
        .sheet(isPresented: $showingPermissionsSheet) {
            PermissionOnboardingView(controller: controller) {
                showingPermissionsSheet = false
            }
        }
        .onAppear {
            if !controller.preferences.hasCompletedOnboarding {
                showingPermissionsSheet = true
            }
        }
    }

    private func submitAddress() {
        let trimmed = addressInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !controller.isConnectingByAddress else { return }
        controller.connectByAddress(trimmed)
        showingConnectByIP = false
        addressInput = ""
    }

    private var selectedDevice: DeviceInfo? {
        if let id = controller.selectedDeviceId {
            return controller.devices.first(where: { $0.deviceId == id })
        }
        return controller.primaryDevice
    }

    @ViewBuilder
    private func deviceDetail(_ device: DeviceInfo) -> some View {
        ScrollView {
            KinGlassContainer(spacing: 16) {
                VStack(alignment: .leading, spacing: 18) {
                    if let error = controller.lastError {
                        Label(error, systemImage: "exclamationmark.triangle.fill")
                            .foregroundStyle(KinPalette.amber)
                            .font(.callout)
                    }

                    headerCard(for: device)

                    if let call = device.currentCall {
                        callAlertCard(device: device, call: call)
                    }

                    if device.paired && device.reachability == .connected {
                        actionsCard(for: device)
                        transfersCard(for: device)
                        notificationsCard(for: device)
                    }
                }
                .padding(20)
            }
        }
        .onDrop(of: [.fileURL], isTargeted: $isDropTargeted) { providers in
            guard device.paired && device.reachability == .connected else { return false }
            for provider in providers {
                _ = provider.loadObject(ofClass: URL.self) { url, _ in
                    guard let url else { return }
                    Task { @MainActor in
                        controller.sendFiles(deviceId: device.deviceId, urls: [url])
                    }
                }
            }
            return true
        }
        .overlay {
            if isDropTargeted {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(KinPalette.cobalt, style: StrokeStyle(lineWidth: 3, dash: [8]))
                    .padding(10)
            }
        }
    }

    @ViewBuilder
    private func headerCard(for device: DeviceInfo) -> some View {
        HStack(spacing: 16) {
            ZStack {
                Circle()
                    .fill(device.reachability == .connected ? AnyShapeStyle(KinPalette.avatarGradient) : AnyShapeStyle(Color.secondary.opacity(0.22)))
                    .frame(width: 52, height: 52)
                Image(systemName: device.reachability == .connected ? "iphone" : "iphone.slash")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(device.reachability == .connected ? .white : .secondary)
            }

            VStack(alignment: .leading, spacing: 4) {
                Text(device.deviceName)
                    .font(.title2.bold())
                HStack(spacing: 8) {
                    Text(device.paired ? "Paired" : "Not paired")
                    Text("·")
                    Text(reachabilityLabel(device.reachability))
                    if let battery = device.battery {
                        Text("·")
                        Label("\(battery.charge)%", systemImage: battery.isCharging ? "bolt.fill" : "battery.75")
                            .foregroundStyle(battery.isCharging ? KinPalette.emerald : .secondary)
                    }
                }
                .font(.subheadline)
                .foregroundStyle(.secondary)
            }

            Spacer()

            if !device.paired && !device.pairing {
                Button("Pair") {
                    controller.startPairing(deviceId: device.deviceId)
                }
                .buttonStyle(.borderedProminent)
                .tint(KinPalette.cobalt)
                .disabled(device.reachability != .connected)
            } else if device.paired {
                Button("Unpair", role: .destructive) {
                    controller.forgetDevice(deviceId: device.deviceId)
                }
            }
        }
        .padding(16)
        .kinGlassSurface(cornerRadius: 18)
    }

    @ViewBuilder
    private func callAlertCard(device: DeviceInfo, call: CallAlert) -> some View {
        HStack {
            Label(
                call.state == .ringing
                    ? "Incoming call: \(call.caller ?? "Unknown caller")"
                    : "On call: \(call.caller ?? "Active call")",
                systemImage: "phone.fill"
            )
            .font(.headline)

            Spacer()

            if call.state == .ringing,
               device.incomingCapabilities.contains("kdeconnect.telephony.request_mute") {
                Button("Mute Ringer") {
                    controller.muteRinger(deviceId: device.deviceId)
                }
            }
        }
        .padding(16)
        .kinGlassSurface(cornerRadius: 18, tint: KinPalette.amber)
    }

    @ViewBuilder
    private func actionsCard(for device: DeviceInfo) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Quick Actions")
                .font(.headline)

            HStack(spacing: 12) {
                Button {
                    let panel = NSOpenPanel()
                    panel.allowsMultipleSelection = true
                    panel.canChooseDirectories = false
                    if panel.runModal() == .OK {
                        controller.sendFiles(deviceId: device.deviceId, urls: panel.urls)
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image("ms_computer_arrow_up")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 15, height: 15)
                        Text("Send Files…")
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                }
                .buttonStyle(KinPressButtonStyle(cornerRadius: 10))
                .kinGlassCapsule(interactive: true, tint: KinPalette.cobalt)

                Button {
                    if let text = NSPasteboard.general.string(forType: .string), !text.isEmpty {
                        controller.sendClipboard(deviceId: device.deviceId, text: text)
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image("ms_file_copy")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 15, height: 15)
                        Text("Send Clipboard")
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                }
                .buttonStyle(KinPressButtonStyle(cornerRadius: 10))
                .kinGlassCapsule(interactive: true)

                Spacer()

                Text("Drop files anywhere here to send")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(16)
        .kinGlassSurface(cornerRadius: 18)
    }

    @ViewBuilder
    private func transfersCard(for device: DeviceInfo) -> some View {
        let deviceTransfers = controller.transfers.filter { $0.deviceId == device.deviceId }
        if !deviceTransfers.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text("Transfers")
                    .font(.headline)

                VStack(alignment: .leading, spacing: 10) {
                    ForEach(deviceTransfers, id: \.transferId) { transfer in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack(spacing: 8) {
                                Text(transfer.fileName)
                                    .font(.subheadline.bold())
                                    .lineLimit(1)
                                Spacer()
                                Text(transferStatusLabel(transfer))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)

                                if transfer.status == .queued || transfer.status == .connecting || transfer.status == .transferring {
                                    Button("Cancel") {
                                        controller.cancelTransfer(transferId: transfer.transferId)
                                    }
                                    .controlSize(.small)
                                } else if transfer.direction == .incoming && transfer.status == .completed {
                                    Button("Copy") {
                                        controller.copyReceivedFile(transferId: transfer.transferId)
                                    }
                                    .controlSize(.small)
                                    Button("Open") {
                                        controller.openReceivedFile(transferId: transfer.transferId)
                                    }
                                    .controlSize(.small)
                                    Button("Finder") {
                                        controller.revealReceivedFile(transferId: transfer.transferId)
                                    }
                                    .controlSize(.small)
                                }
                            }
                            if transfer.totalBytes > 0 && transfer.status == .transferring {
                                ProgressView(
                                    value: Double(transfer.transferredBytes),
                                    total: Double(transfer.totalBytes)
                                )
                                .tint(KinPalette.cobalt)
                            }
                        }
                    }
                }
            }
            .padding(16)
            .kinGlassSurface(cornerRadius: 18)
        }
    }

    @ViewBuilder
    private func notificationsCard(for device: DeviceInfo) -> some View {
        let deviceNotifications = controller.notifications.filter { $0.deviceId == device.deviceId }
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Phone Notifications")
                    .font(.headline)
                Spacer()
                if controller.submittedReplyDeviceId == device.deviceId {
                    Text("Reply submitted")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            if deviceNotifications.isEmpty {
                Text("No active notifications from this phone.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(deviceNotifications, id: \.id) { item in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(item.appName)
                                    .font(.caption.bold())
                                    .foregroundStyle(.secondary)
                                Spacer()
                                if item.isClearable {
                                    Button("Dismiss") {
                                        controller.dismissNotification(deviceId: device.deviceId, notificationId: item.id)
                                    }
                                    .controlSize(.small)
                                }
                            }
                            if !item.title.isEmpty {
                                Text(item.title).font(.headline)
                            }
                            if !item.text.isEmpty {
                                Text(item.text).font(.body)
                            }
                            if item.repliable {
                                HStack {
                                    TextField("Reply…", text: Binding(
                                        get: { replyDrafts[item.id] ?? "" },
                                        set: { replyDrafts[item.id] = $0 }
                                    ))
                                    .textFieldStyle(.roundedBorder)
                                    Button("Send") {
                                        let draft = replyDrafts[item.id] ?? ""
                                        controller.replyNotification(
                                            deviceId: device.deviceId,
                                            notificationId: item.id,
                                            message: draft
                                        )
                                        replyDrafts[item.id] = ""
                                    }
                                    .disabled((replyDrafts[item.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                }
                            }
                        }
                        Divider()
                    }
                }
            }
        }
        .padding(16)
        .kinGlassSurface(cornerRadius: 18)
    }

    private func reachabilityLabel(_ reachability: Reachability) -> String {
        switch reachability {
        case .connected: return "Connected"
        case .discovered: return "Discovered"
        case .unavailable: return "Offline"
        }
    }

    private func transferStatusLabel(_ transfer: TransferInfo) -> String {
        switch transfer.status {
        case .queued: return "Queued"
        case .connecting: return "Connecting"
        case .transferring:
            let pct = transfer.totalBytes > 0 ? Int((Double(transfer.transferredBytes) / Double(transfer.totalBytes)) * 100) : 0
            return "\(pct)%"
        case .completed: return "Completed"
        case .cancelled: return "Cancelled"
        case .failed: return transfer.errorCode ?? "Failed"
        }
    }
}

private struct DeviceSidebarRow: View {
    let device: DeviceInfo

    var body: some View {
        HStack {
            Image(systemName: device.reachability == .connected ? "iphone" : "iphone.slash")
                .foregroundStyle(device.reachability == .connected ? KinPalette.cobalt : Color.secondary)
            VStack(alignment: .leading, spacing: 2) {
                Text(device.deviceName)
                    .font(.body)
                Text(device.paired ? "Paired" : "Nearby")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer()
            if let battery = device.battery {
                Text("\(battery.charge)%")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
    }
}

private struct PairingBannerRow: View {
    let pairing: PairingInfo
    @ObservedObject var controller: EngineController

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(pairing.deviceName)
                .font(.headline)
            if let code = pairing.verificationKey {
                Text("Code: \(code)")
                    .font(.caption.monospaced())
            }
            HStack {
                if pairing.direction == .incoming {
                    Button("Accept") {
                        controller.acceptPairing(pairingId: pairing.pairingId)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(KinPalette.cobalt)
                    .controlSize(.small)
                }
                Button("Decline") {
                    controller.cancelPairing(pairingId: pairing.pairingId)
                }
                .controlSize(.small)
            }
        }
        .padding(.vertical, 4)
    }
}
