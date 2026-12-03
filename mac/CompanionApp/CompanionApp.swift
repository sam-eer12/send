import AppKit
import CompanionKit
import SwiftUI

@MainActor
private final class AppCoordinator: ObservableObject {
    let controller: EngineController
    let receivePopupController: ReceivePopupController
    @Published var showingPermissionsSheet: Bool = false

    init() {
        let engineController = EngineController()
        self.controller = engineController
        self.receivePopupController = ReceivePopupController(controller: engineController)
    }
}

@main
struct CompanionApp: App {
    @StateObject private var coordinator = AppCoordinator()
    @Environment(\.openWindow) private var openWindow

    var body: some Scene {
        MenuBarExtra {
            MenuBarPopoverView(
                controller: coordinator.controller,
                onOpenMainWindow: {
                    openWindow(id: "main")
                },
                onOpenPermissions: {
                    coordinator.showingPermissionsSheet = true
                    openWindow(id: "main")
                }
            )
        } label: {
            menuBarLabel
        }
        .menuBarExtraStyle(.window)

        Window("Kin", id: "main") {
            ContentView(
                controller: coordinator.controller,
                showingPermissionsSheet: $coordinator.showingPermissionsSheet
            )
            .frame(minWidth: 740, minHeight: 500)
            .onAppear {
                if !coordinator.controller.isRunning {
                    coordinator.controller.start()
                }
            }
        }
        .defaultSize(width: 860, height: 560)

        Settings {
            SettingsView(controller: coordinator.controller)
        }
    }

    @ViewBuilder
    private var menuBarLabel: some View {
        HStack(spacing: 4) {
            Image("KinMenuBarLogo")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 15, height: 15)

            if let device = coordinator.controller.primaryDevice,
               device.paired,
               device.reachability == .connected,
               let battery = device.battery {
                Text("\(battery.charge)%")
                    .font(.caption.monospacedDigit())
            }
        }
        .onAppear {
            if !coordinator.controller.isRunning {
                coordinator.controller.start()
            }
        }
    }
}
