import AppKit
import Combine
import CompanionKit
import SwiftUI

@MainActor
final class ReceivePopupController: NSObject, ObservableObject, NSWindowDelegate {
    private weak var controller: EngineController?
    private var panel: NSPanel?
    private var cancellable: AnyCancellable?

    init(controller: EngineController) {
        self.controller = controller
        super.init()
        cancellable = controller.$activeReceivePopups
            .receive(on: DispatchQueue.main)
            .sink { [weak self] popups in
                self?.syncPanel(for: popups)
            }
    }

    private func syncPanel(for popups: [TransferInfo]) {
        guard let controller else { return }
        if popups.isEmpty {
            closePanel()
            return
        }

        if let panel {
            if !panel.isVisible {
                present(panel)
            }
            return
        }

        let newPanel = NSPanel(
            contentRect: NSRect(x: 0, y: 0, width: 320, height: 320),
            styleMask: [.nonactivatingPanel, .titled, .closable, .fullSizeContentView],
            backing: .buffered,
            defer: false
        )
        newPanel.level = .floating
        newPanel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        newPanel.isMovableByWindowBackground = true
        newPanel.titleVisibility = .hidden
        newPanel.titlebarAppearsTransparent = true
        newPanel.isOpaque = false
        newPanel.backgroundColor = .clear
        newPanel.hasShadow = true
        newPanel.standardWindowButton(.miniaturizeButton)?.isHidden = true
        newPanel.standardWindowButton(.zoomButton)?.isHidden = true
        newPanel.delegate = self

        let hosting = NSHostingView(
            rootView: ReceivePopupView(
                controller: controller,
                onDismissAll: { [weak self] in
                    self?.dismissAll()
                }
            )
        )
        hosting.translatesAutoresizingMaskIntoConstraints = false
        newPanel.contentView = hosting
        self.panel = newPanel
        position(newPanel)
        present(newPanel)
    }

    private func position(_ panel: NSPanel) {
        guard let screen = NSScreen.main ?? NSScreen.screens.first else {
            panel.center()
            return
        }
        let frame = screen.visibleFrame
        let x = frame.midX - panel.frame.width / 2
        let y = frame.midY - panel.frame.height / 2 + 40
        panel.setFrameOrigin(NSPoint(x: x, y: y))
    }

    private func present(_ panel: NSPanel) {
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            panel.alphaValue = 1
            panel.orderFrontRegardless()
            return
        }
        panel.alphaValue = 0
        panel.orderFrontRegardless()
        NSAnimationContext.runAnimationGroup { context in
            context.duration = 0.20
            context.timingFunction = CAMediaTimingFunction(controlPoints: 0.23, 1.0, 0.32, 1.0)
            panel.animator().alphaValue = 1
        }
    }

    private func closePanel() {
        guard let panel else { return }
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            panel.orderOut(nil)
            self.panel = nil
            return
        }
        NSAnimationContext.runAnimationGroup({ context in
            context.duration = 0.16
            context.timingFunction = CAMediaTimingFunction(controlPoints: 0.23, 1.0, 0.32, 1.0)
            panel.animator().alphaValue = 0
        }, completionHandler: { [weak self] in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.controller?.activeReceivePopups.isEmpty == true {
                    self.panel?.orderOut(nil)
                    self.panel = nil
                }
            }
        })
    }

    private func dismissAll() {
        guard let controller else { return }
        for item in controller.activeReceivePopups {
            controller.dismissReceivePopup(transferId: item.transferId)
        }
    }

    func windowWillClose(_ notification: Notification) {
        dismissAll()
        panel = nil
    }
}
