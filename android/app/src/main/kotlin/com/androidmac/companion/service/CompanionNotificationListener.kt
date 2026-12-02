package com.androidmac.companion.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.androidmac.companion.CompanionApplication
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ActiveReplyHandle(
    val notificationKey: String,
    val replyId: String,
    val action: Notification.Action,
    val remoteInput: RemoteInput
)

class CompanionNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val repo = (application as? CompanionApplication)?.stateRepository ?: return
        val allowed = repo.state.value.allowedNotificationPackages
        if (allowed.isNotEmpty() && !allowed.contains(sbn.packageName)) {
            return
        }

        if (notification.visibility == Notification.VISIBILITY_SECRET) {
            return
        }

        val replyAction = notification.actions?.firstOrNull { action ->
            action.remoteInputs?.isNotEmpty() == true
        }
        val remoteInput = replyAction?.remoteInputs?.firstOrNull()
        if (replyAction != null && remoteInput != null) {
            val replyId = UUID.randomUUID().toString()
            replyHandles[replyId] = ActiveReplyHandle(
                notificationKey = sbn.key,
                replyId = replyId,
                action = replyAction,
                remoteInput = remoteInput
            )
            keyToReplyId[sbn.key] = replyId
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val replyId = keyToReplyId.remove(sbn.key)
        if (replyId != null) {
            replyHandles.remove(replyId)
        }
    }

    companion object {
        private val replyHandles = ConcurrentHashMap<String, ActiveReplyHandle>()
        private val keyToReplyId = ConcurrentHashMap<String, String>()

        fun invokeReply(context: android.content.Context, replyId: String, message: String): Boolean {
            val handle = replyHandles[replyId] ?: return false
            val intent = Intent()
            val results = Bundle().apply {
                putCharSequence(handle.remoteInput.resultKey, message)
            }
            RemoteInput.addResultsToIntent(arrayOf(handle.remoteInput), intent, results)
            return runCatching {
                handle.action.actionIntent.send(context, 0, intent)
                true
            }.getOrDefault(false)
        }

        fun clearAllHandles() {
            replyHandles.clear()
            keyToReplyId.clear()
        }
    }
}
