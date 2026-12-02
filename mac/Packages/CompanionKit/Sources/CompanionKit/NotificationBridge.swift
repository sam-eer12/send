import Foundation
import UserNotifications
import os

public final class NotificationBridge: NSObject, UNUserNotificationCenterDelegate, @unchecked Sendable {
    private static let logger = Logger(subsystem: "com.androidmac.companion", category: "notifications")
    private static let replyCategoryIdentifier = "COMPANION_REPLY_CATEGORY"
    private static let replyActionIdentifier = "COMPANION_REPLY_ACTION"

    private let replyHandler: @Sendable (_ deviceId: String, _ notificationId: String, _ message: String) -> Void
    private let isBundledApp: Bool

    public init(
        replyHandler: @escaping @Sendable (_ deviceId: String, _ notificationId: String, _ message: String) -> Void
    ) {
        self.replyHandler = replyHandler
        self.isBundledApp = Bundle.main.bundleURL.pathExtension == "app" && Bundle.main.bundleIdentifier != nil
        super.init()

        if isBundledApp {
            let center = UNUserNotificationCenter.current()
            center.delegate = self
            registerCategories(center: center)
        }
    }

    public func requestAuthorizationIfNeeded() {
        guard isBundledApp else { return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { granted, error in
            if let error {
                Self.logger.error("Notification authorization error: \(error.localizedDescription, privacy: .public)")
            } else {
                Self.logger.info("Notification authorization granted=\(granted, privacy: .public)")
            }
        }
    }

    public func postMirroredNotification(
        id: String,
        deviceId: String,
        appName: String,
        title: String,
        body: String,
        repliable: Bool
    ) {
        guard isBundledApp else { return }

        let content = UNMutableNotificationContent()
        content.title = appName.isEmpty ? "Android Notification" : appName
        if !title.isEmpty {
            content.subtitle = title
        }
        content.body = body
        content.sound = .default
        content.userInfo = [
            "deviceId": deviceId,
            "notificationId": id
        ]
        if repliable {
            content.categoryIdentifier = Self.replyCategoryIdentifier
        }

        let request = UNNotificationRequest(
            identifier: "companion.notif.\(deviceId).\(id)",
            content: content,
            trigger: nil
        )
        UNUserNotificationCenter.current().add(request) { error in
            if let error {
                Self.logger.error("Failed to schedule mirrored notification: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    public func removeMirroredNotification(id: String, deviceId: String) {
        guard isBundledApp else { return }
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [
            "companion.notif.\(deviceId).\(id)"
        ])
    }

    public func postCallAlert(deviceId: String, title: String, subtitle: String?) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        if let subtitle, !subtitle.isEmpty {
            content.body = subtitle
        }
        content.sound = .default
        let identifier = "companion.call.\(deviceId).\(UUID().uuidString)"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { error in
            if let error {
                Self.logger.error("Failed to schedule call notification: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    public func postTransferCompleted(transferId: String, deviceName: String, playSound: Bool) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "File Received"
        content.body = "Saved a file from \(deviceName)."
        if playSound {
            content.sound = .default
        }
        let identifier = "companion.transfer.\(transferId)"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { error in
            if let error {
                Self.logger.error("Failed to schedule transfer notification: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    private func registerCategories(center: UNUserNotificationCenter) {
        let replyAction = UNTextInputNotificationAction(
            identifier: Self.replyActionIdentifier,
            title: "Reply",
            options: [],
            textInputButtonTitle: "Send",
            textInputPlaceholder: "Reply on phone..."
        )
        let category = UNNotificationCategory(
            identifier: Self.replyCategoryIdentifier,
            actions: [replyAction],
            intentIdentifiers: [],
            options: [.customDismissAction]
        )
        center.setNotificationCategories([category])
    }

    public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        guard response.actionIdentifier == Self.replyActionIdentifier,
              let textResponse = response as? UNTextInputNotificationResponse else {
            return
        }
        let userInfo = response.notification.request.content.userInfo
        guard let deviceId = userInfo["deviceId"] as? String,
              let notificationId = userInfo["notificationId"] as? String else {
            return
        }
        let replyText = textResponse.userText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !replyText.isEmpty else { return }
        replyHandler(deviceId, notificationId, replyText)
    }
}
