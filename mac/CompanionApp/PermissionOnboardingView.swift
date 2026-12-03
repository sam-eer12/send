import CompanionKit
import SwiftUI

struct PermissionOnboardingView: View {
    @ObservedObject var controller: EngineController
    let onFinish: () -> Void

    var body: some View {
        KinGlassContainer(spacing: 16) {
            VStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 14) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(KinPalette.avatarGradient)
                            .frame(width: 48, height: 48)
                        Image("KinMenuBarLogo")
                            .renderingMode(.template)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 26, height: 26)
                            .foregroundStyle(.white)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Welcome to Kin")
                            .font(.title2.bold())
                        Text("Check permissions so \(controller.localDeviceName) can discover your phone and save received files automatically.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }

                VStack(spacing: 10) {
                    PermissionStatusRow(
                        title: "Local Network",
                        subtitle: "Required to discover and connect to your Android phone over Wi-Fi.",
                        icon: "wifi",
                        status: controller.permissions.localNetworkStatus,
                        actionTitle: "Open Settings",
                        onAction: { controller.permissions.openLocalNetworkSettings() }
                    )

                    PermissionStatusRow(
                        title: "Notifications",
                        subtitle: "Used for mirrored phone notifications, call alerts, and transfer updates.",
                        icon: "bell.badge",
                        status: controller.permissions.notificationStatus,
                        actionTitle: controller.permissions.notificationStatus == .notDetermined ? "Allow" : "Open Settings",
                        onAction: {
                            if controller.permissions.notificationStatus == .notDetermined {
                                controller.permissions.requestNotifications()
                            } else {
                                controller.permissions.openNotificationSettings()
                            }
                        }
                    )

                    PermissionStatusRow(
                        title: "Downloads Folder",
                        subtitle: "Saving incoming files to \(controller.downloadDirectoryURL.lastPathComponent).",
                        icon: "folder",
                        status: controller.permissions.downloadFolderStatus,
                        actionTitle: "Open Settings",
                        onAction: { controller.permissions.openFilesAndFoldersSettings() }
                    )
                }

                HStack {
                    Button("Refresh") {
                        controller.permissions.refreshAll(downloadFolderPath: controller.downloadDirectoryPath)
                        controller.permissions.probeLocalNetwork()
                    }
                    .buttonStyle(KinPressButtonStyle(cornerRadius: 10))

                    Spacer()

                    Button("Continue") {
                        controller.preferences.hasCompletedOnboarding = true
                        onFinish()
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(KinPalette.cobalt)
                    .keyboardShortcut(.defaultAction)
                }
            }
            .padding(22)
            .frame(width: 480)
        }
        .onAppear {
            controller.permissions.refreshAll(downloadFolderPath: controller.downloadDirectoryPath)
            controller.permissions.probeLocalNetwork()
        }
    }
}

struct PermissionStatusRow: View {
    let title: String
    let subtitle: String
    let icon: String
    let status: PermissionStatus
    let actionTitle: String
    let onAction: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 18))
                .foregroundStyle(KinPalette.cobalt)
                .frame(width: 32, height: 32)
                .background(KinPalette.cobalt.opacity(0.16), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(title)
                        .font(.headline)
                    statusBadge
                }
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            Spacer()

            if status != .granted {
                Button(actionTitle, action: onAction)
                    .controlSize(.small)
            }
        }
        .padding(12)
        .kinGlassSurface(cornerRadius: 14)
    }

    @ViewBuilder
    private var statusBadge: some View {
        let (label, color): (String, Color) = switch status {
        case .granted: ("Granted", KinPalette.emerald)
        case .denied: ("Denied", KinPalette.rose)
        case .notDetermined: ("Not Set", KinPalette.amber)
        case .unknown: ("Checking", .secondary)
        }
        Text(label)
            .font(.caption2.bold())
            .foregroundStyle(color)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.16), in: Capsule())
    }
}
