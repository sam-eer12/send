import AppKit
import CompanionKit
import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @ObservedObject var controller: EngineController
    @State private var replyDrafts: [String: String] = [:]
    @State private var isDropTargeted = false
    @State private var showingConnectByIP = false
    @State private var addressInput = ""

    var body: some View {
        NavigationSplitView {
            List(selection: $controller.selectedDeviceId) {
                if !controller.activePairings.isEmpty {
                    Section("Pairing Requests") {
                        ForEach(controller.activePairings, id: \.pairingId) { pairing in
                            PairingBannerRow(pairing: pairing, controller: controller)
                        }
                    }
                }

                Section("Devices") {
                    if controller.devices.isEmpty {
                        Text("Searching local Wi-Fi for Android devices…")
                            .foregroundStyle(.secondary)
                            .font(.callout)
                    } else {
                        ForEach(controller.devices, id: \.deviceId) { device in
                            DeviceSidebarRow(device: device)
                                .tag(device.deviceId)
                        }
                    }
                }
            }
            .listStyle(.sidebar)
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
                                .onSubmit {
                                    submitAddress()
                                }
                            HStack {
                                Spacer()
                                Button("Cancel") {
                                    showingConnectByIP = false
                                }
                                Button("Connect") {
                                    submitAddress()
                                }
                                .buttonStyle(.borderedProminent)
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
                    description: Text("Ensure your Android phone and Mac are on the same Wi-Fi network.")
                )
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
            VStack(alignment: .leading, spacing: 18) {
                if let error = controller.lastError {
                    Label(error, systemImage: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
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
                RoundedRectangle(cornerRadius: 12)
                    .strokeBorder(Color.accentColor, style: StrokeStyle(lineWidth: 3, dash: [8]))
                    .padding(8)
            }
        }
    }

    @ViewBuilder
    private func headerCard(for device: DeviceInfo) -> some View {
        GroupBox {
            HStack(spacing: 16) {
                Image(systemName: device.reachability == .connected ? "iphone" : "iphone.slash")
                    .font(.system(size: 30))
                    .foregroundStyle(device.reachability == .connected ? .primary : .secondary)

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
                    .disabled(device.reachability != .connected)
                } else if device.paired {
                    Button("Unpair", role: .destructive) {
                        controller.forgetDevice(deviceId: device.deviceId)
                    }
                }
            }
            .padding(6)
        }
    }

    @ViewBuilder
    private func callAlertCard(device: DeviceInfo, call: CallAlert) -> some View {
        GroupBox {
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
            .padding(6)
        }
    }

    @ViewBuilder
    private func actionsCard(for device: DeviceInfo) -> some View {
        GroupBox("Quick Actions") {
            HStack(spacing: 12) {
                Button {
                    let panel = NSOpenPanel()
                    panel.allowsMultipleSelection = true
                    panel.canChooseDirectories = false
                    if panel.runModal() == .OK {
                        controller.sendFiles(deviceId: device.deviceId, urls: panel.urls)
                    }
                } label: {
                    Label("Send Files…", systemImage: "doc.badge.plus")
                }

                Button {
                    if let text = NSPasteboard.general.string(forType: .string), !text.isEmpty {
                        controller.sendClipboard(deviceId: device.deviceId, text: text)
                    }
                } label: {
                    Label("Send Clipboard", systemImage: "doc.on.clipboard")
                }

                Spacer()

                Text("Drop files anywhere here to send")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(6)
        }
    }

    @ViewBuilder
    private func transfersCard(for device: DeviceInfo) -> some View {
        let deviceTransfers = controller.transfers.filter { $0.deviceId == device.deviceId }
        if !deviceTransfers.isEmpty {
            GroupBox("Transfers") {
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(deviceTransfers, id: \.transferId) { transfer in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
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
                                }
                            }
                            if transfer.totalBytes > 0 && transfer.status == .transferring {
                                ProgressView(
                                    value: Double(transfer.transferredBytes),
                                    total: Double(transfer.totalBytes)
                                )
                            }
                        }
                    }
                }
                .padding(6)
            }
        }
    }

    @ViewBuilder
    private func notificationsCard(for device: DeviceInfo) -> some View {
        let deviceNotifications = controller.notifications.filter { $0.deviceId == device.deviceId }
        GroupBox("Phone Notifications") {
            if controller.submittedReplyDeviceId == device.deviceId {
                Text("Reply submitted").font(.caption).foregroundStyle(.secondary)
            }
            if deviceNotifications.isEmpty {
                Text("No active notifications from this phone.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(6)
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
                .padding(6)
            }
        }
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
                .foregroundStyle(device.reachability == .connected ? Color.accentColor : Color.secondary)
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
