package com.androidmac.companion.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.androidmac.companion.CompanionApplication
import com.androidmac.companion.protocol.NotificationBody
import java.util.UUID

internal data class MirrorNotification(
    val packageName: String,
    val body: NotificationBody,
    val action: Notification.Action?,
    val remoteInput: RemoteInput?
)

class CompanionNotificationListener : NotificationListenerService() {
    private val app: CompanionApplication get() = application as CompanionApplication
    private val missedCalls = mutableSetOf<String>()

    override fun onListenerConnected() {
        listener = this
        rebuild()
    }

    override fun onListenerDisconnected() {
        if (listener === this) {
            listener = null
            synchronized(items) { items.clear() }
            missedCalls.clear()
            app.backend?.refreshNotifications()
        }
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val item = toMirror(sbn)
        val evicted = synchronized(items) {
            if (item == null) items.remove(sbn.key) else items[sbn.key] = item
            items.keys.firstOrNull()?.takeIf { items.size > 128 }?.also { items.remove(it) }
        }
        evicted?.let { app.backend?.notificationChanged(it) }
        app.backend?.notificationChanged(sbn.key)
        if (item != null && sbn.notification.category == Notification.CATEGORY_MISSED_CALL && missedCalls.add(sbn.key)) {
            app.backend?.missedCall()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val id = sbn?.key ?: return
        missedCalls.remove(id)
        synchronized(items) { items.remove(id) }
        app.backend?.notificationChanged(id)
    }

    private fun rebuild() {
        val systemNotifications = runCatching { activeNotifications }.getOrNull().orEmpty()
        val previous = snapshot()
        val filtered = systemNotifications.take(256).mapNotNull { sbn ->
            val item = toMirror(sbn) ?: return@mapNotNull null
            val existing = previous[sbn.key]
            sbn.key to (existing ?: item)
        }.take(128)
        synchronized(items) {
            items.clear()
            items.putAll(filtered)
        }
        app.backend?.refreshNotifications()
    }

    private fun toMirror(sbn: StatusBarNotification): MirrorNotification? {
        val allowed = app.stateRepository.state.value.allowedNotificationPackages
        if (sbn.packageName == packageName || sbn.packageName !in allowed) return null
        val notification = sbn.notification
        if (notification.visibility == Notification.VISIBILITY_SECRET ||
            (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(256)
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.take(2048)
        if (title.isNullOrBlank() && text.isNullOrBlank()) return null
        val appName = runCatching {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(sbn.packageName).take(128)
        val action = notification.actions?.firstOrNull {
            it.actionIntent != null && it.remoteInputs?.any(RemoteInput::getAllowFreeFormInput) == true
        }
        val input = action?.remoteInputs?.firstOrNull(RemoteInput::getAllowFreeFormInput)
        return MirrorNotification(
            sbn.packageName,
            NotificationBody(
                id = sbn.key,
                appName = appName,
                title = title,
                text = text,
                time = sbn.postTime.toString(),
                isClearable = sbn.isClearable,
                requestReplyId = input?.let { UUID.randomUUID().toString() }
            ),
            action,
            input
        )
    }

    companion object {
        private val items = linkedMapOf<String, MirrorNotification>()
        @Volatile private var listener: CompanionNotificationListener? = null
        private val mainThread = android.os.Handler(android.os.Looper.getMainLooper())

        internal fun notification(id: String): MirrorNotification? = synchronized(items) { items[id] }

        internal fun snapshot(): Map<String, MirrorNotification> = synchronized(items) { items.toMap() }

        internal fun filtersChanged() {
            mainThread.post { listener?.rebuild() }
        }

        internal fun dismiss(id: String) {
            mainThread.post {
                val active = listener ?: return@post
                if (notification(id)?.body?.isClearable == true) active.cancelNotification(id)
            }
        }

        internal fun reply(context: Context, item: MirrorNotification, message: String) {
            val action = item.action ?: return
            val input = item.remoteInput ?: return
            synchronized(items) {
                if (items[item.body.id] !== item) return
                items[item.body.id] = item.copy(
                    body = item.body.copy(requestReplyId = null),
                    action = null,
                    remoteInput = null
                )
                val intent = Intent()
                val results = Bundle().apply { putCharSequence(input.resultKey, message) }
                RemoteInput.addResultsToIntent(arrayOf(input), intent, results)
                runCatching { action.actionIntent.send(context, 0, intent) }
            }
            (context.applicationContext as CompanionApplication).backend?.notificationChanged(item.body.id)
        }
    }
}
