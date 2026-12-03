import AppKit
import CompanionKit
import SwiftUI
import UniformTypeIdentifiers

struct ReceivePopupView: View {
    @ObservedObject var controller: EngineController
    let onDismissAll: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var selectedIndex: Int = 0
    @State private var copiedTransferId: String?

    private var popups: [TransferInfo] {
        controller.activeReceivePopups
    }

    private var currentTransfer: TransferInfo? {
        guard !popups.isEmpty else { return nil }
        let safeIndex = min(max(selectedIndex, 0), popups.count - 1)
        return popups[safeIndex]
    }

    var body: some View {
        Group {
            if let transfer = currentTransfer {
                KinGlassContainer(spacing: 12) {
                    VStack(spacing: 14) {
                        if popups.count > 1 {
                            HStack {
                                Spacer()
                                HStack(spacing: 6) {
                                    Button {
                                        selectedIndex = max(0, selectedIndex - 1)
                                    } label: {
                                        Image(systemName: "chevron.left")
                                            .font(.caption.bold())
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(selectedIndex <= 0)

                                    Text("\(min(selectedIndex, popups.count - 1) + 1) of \(popups.count)")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)

                                    Button {
                                        selectedIndex = min(popups.count - 1, selectedIndex + 1)
                                    } label: {
                                        Image(systemName: "chevron.right")
                                            .font(.caption.bold())
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(selectedIndex >= popups.count - 1)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .kinGlassCapsule()
                            }
                        } else {
                            Spacer().frame(height: 8)
                        }

                        previewBadge(for: transfer)

                        VStack(spacing: 4) {
                            Text(transfer.fileName)
                                .font(.system(size: 13, weight: .semibold))
                                .lineLimit(2)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Color.white.opacity(0.08), in: Capsule())

                            Text(statusSubtitle(for: transfer))
                                .font(.system(size: 12))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }

                        footerActions(for: transfer)
                    }
                    .padding(18)
                    .frame(width: 310)
                    .kinGlassSurface(cornerRadius: 22)
                }
            }
        }
    }

    @ViewBuilder
    private func previewBadge(for transfer: TransferInfo) -> some View {
        let senderName = senderDisplayName(for: transfer)
        ZStack(alignment: .bottom) {
            ReceiveThumbnailView(
                fileName: transfer.fileName,
                savedPath: transfer.savedPath,
                isCompleted: transfer.status == .completed
            )
            .frame(width: 112, height: 112)
            .padding(.bottom, 12)

            if transfer.status == .completed {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 28))
                    .foregroundStyle(KinPalette.emerald, .white)
                    .shadow(color: .black.opacity(0.35), radius: 6, y: 2)
                    .transition(.scale(scale: reduceMotion ? 1.0 : 0.92).combined(with: .opacity))
                    .animation(reduceMotion ? KinMotion.easeOut(0.15) : KinMotion.spring, value: transfer.status)
            } else if transfer.status == .failed || transfer.status == .cancelled {
                Image(systemName: "xmark.circle.fill")
                    .font(.system(size: 26))
                    .foregroundStyle(KinPalette.rose, .white)
                    .shadow(color: .black.opacity(0.35), radius: 6, y: 2)
            } else {
                Text(senderName)
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 2)
                    .background(KinPalette.cobalt, in: Capsule())
                    .lineLimit(1)
            }
        }
    }

    @ViewBuilder
    private func footerActions(for transfer: TransferInfo) -> some View {
        switch transfer.status {
        case .queued, .connecting, .transferring:
            VStack(spacing: 8) {
                if transfer.totalBytes > 0 {
                    ProgressView(
                        value: Double(transfer.transferredBytes),
                        total: Double(transfer.totalBytes)
                    )
                    .tint(KinPalette.cobalt)
                } else {
                    ProgressView()
                        .controlSize(.small)
                }

                HStack {
                    Text(progressText(for: transfer))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button("Cancel") {
                        controller.cancelTransfer(transferId: transfer.transferId)
                    }
                    .controlSize(.small)
                }
            }

        case .completed:
            HStack(spacing: 10) {
                Button {
                    if controller.copyReceivedFile(transferId: transfer.transferId) {
                        withAnimation(KinMotion.easeOut(0.16)) {
                            copiedTransferId = transfer.transferId
                        }
                        Task {
                            try? await Task.sleep(nanoseconds: 1_400_000_000)
                            if copiedTransferId == transfer.transferId {
                                withAnimation(KinMotion.easeOut(0.16)) {
                                    copiedTransferId = nil
                                }
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 6) {
                        if copiedTransferId == transfer.transferId {
                            Image(systemName: "checkmark")
                                .font(.system(size: 12, weight: .semibold))
                            Text("Copied")
                        } else {
                            Image("ms_file_copy")
                                .renderingMode(.template)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 14, height: 14)
                            Text("Copy")
                        }
                    }
                    .font(.system(size: 13, weight: .medium))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                }
                .buttonStyle(KinPressButtonStyle(cornerRadius: 10))
                .kinGlassSurface(cornerRadius: 10, interactive: true)

                splitOpenButton(for: transfer)
            }

        case .failed, .cancelled:
            HStack {
                Spacer()
                Button("Dismiss") {
                    controller.dismissReceivePopup(transferId: transfer.transferId)
                    if popups.count <= 1 {
                        onDismissAll()
                    }
                }
                .buttonStyle(.borderedProminent)
                .tint(KinPalette.cobalt)
                .controlSize(.regular)
                Spacer()
            }
        }
    }

    private func splitOpenButton(for transfer: TransferInfo) -> some View {
        let apps = controller.availableAppsForReceivedFile(transferId: transfer.transferId)
        return HStack(spacing: 0) {
            Button {
                controller.openReceivedFile(transferId: transfer.transferId)
            } label: {
                HStack(spacing: 6) {
                    Image("ms_file_open")
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 14, height: 14)
                    Text("Open")
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(.white)
                .padding(.leading, 14)
                .padding(.trailing, 8)
                .padding(.vertical, 8)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Divider()
                .frame(height: 18)
                .overlay(Color.white.opacity(0.25))

            Menu {
                if !apps.isEmpty {
                    Text("Open with:")
                    ForEach(apps) { app in
                        Button {
                            controller.openReceivedFile(transferId: transfer.transferId, withApplication: app.url)
                        } label: {
                            Label {
                                Text(app.isDefault ? "\(app.name) (default)" : app.name)
                            } icon: {
                                Image(nsImage: resizedAppIcon(for: app.url))
                            }
                        }
                    }
                    Divider()
                }
                Button("Show in Finder") {
                    controller.revealReceivedFile(transferId: transfer.transferId)
                }
                Button("Other…") {
                    controller.chooseCustomAppAndOpenReceivedFile(transferId: transfer.transferId)
                }
                Divider()
                Button("Copy") {
                    controller.copyReceivedFile(transferId: transfer.transferId)
                }
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .contentShape(Rectangle())
            }
            .menuStyle(.borderlessButton)
            .menuIndicator(.hidden)
            .fixedSize()
        }
        .frame(maxWidth: .infinity)
        .background(KinPalette.cobalt, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func senderDisplayName(for transfer: TransferInfo) -> String {
        controller.devices.first(where: { $0.deviceId == transfer.deviceId })?.deviceName ?? "Android"
    }

    private func statusSubtitle(for transfer: TransferInfo) -> String {
        let sender = senderDisplayName(for: transfer)
        switch transfer.status {
        case .queued, .connecting:
            return "Connecting to \(sender)…"
        case .transferring:
            return "Receiving from \(sender)"
        case .completed:
            return "Received from \(sender)"
        case .failed:
            return transfer.errorCode ?? "Transfer failed"
        case .cancelled:
            return "Cancelled"
        }
    }

    private func progressText(for transfer: TransferInfo) -> String {
        let formatter = ByteCountFormatter()
        formatter.countStyle = .file
        let received = formatter.string(fromByteCount: Int64(transfer.transferredBytes))
        let total = formatter.string(fromByteCount: Int64(transfer.totalBytes))
        let pct = transfer.totalBytes > 0
            ? Int((Double(transfer.transferredBytes) / Double(transfer.totalBytes)) * 100)
            : 0
        return "\(pct)% · \(received) of \(total)"
    }

    private func resizedAppIcon(for appURL: URL) -> NSImage {
        let icon = NSWorkspace.shared.icon(forFile: appURL.path)
        icon.size = NSSize(width: 16, height: 16)
        return icon
    }
}

private struct ReceiveThumbnailView: View {
    let fileName: String
    let savedPath: String?
    let isCompleted: Bool

    var body: some View {
        Group {
            if isCompleted,
               let savedPath,
               let preview = loadPreviewImage(at: savedPath) {
                Image(nsImage: preview)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 106, height: 106)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.22), lineWidth: 1)
                    }
                    .shadow(color: .black.opacity(0.25), radius: 10, y: 4)
            } else {
                Image(nsImage: fileIcon())
                    .resizable()
                    .scaledToFit()
                    .frame(width: 88, height: 88)
            }
        }
    }

    private func loadPreviewImage(at path: String) -> NSImage? {
        let url = URL(fileURLWithPath: path)
        if let type = UTType(filenameExtension: url.pathExtension),
           type.conforms(to: .image),
           let image = NSImage(contentsOf: url) {
            return image
        }
        return nil
    }

    private func fileIcon() -> NSImage {
        if let savedPath, FileManager.default.fileExists(atPath: savedPath) {
            return NSWorkspace.shared.icon(forFile: savedPath)
        }
        let ext = (fileName as NSString).pathExtension
        let type = UTType(filenameExtension: ext) ?? .data
        return NSWorkspace.shared.icon(for: type)
    }
}
