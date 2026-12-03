package com.androidmac.companion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.androidmac.companion.MainActivity
import com.androidmac.companion.R

class BatteryWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val component = ComponentName(context, BatteryWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            for (id in ids) {
                updateAppWidget(context, manager, id)
            }
        }

        private fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val snapshot = WidgetBatteryStore.load(context)
            val views = RemoteViews(context.packageName, R.layout.widget_battery)

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            val phoneBitmap = BatteryRingRenderer.renderGaugeBitmap(
                context = context,
                charge = snapshot.phoneCharge,
                isCharging = snapshot.phoneCharging,
                isConnected = true,
                iconRes = R.drawable.ic_phone_device
            )
            views.setImageViewBitmap(R.id.phone_ring_image, phoneBitmap)
            views.setTextViewText(
                R.id.phone_percent_text,
                snapshot.phoneCharge?.let { "$it%" } ?: "—"
            )
            views.setTextViewText(R.id.phone_name_text, snapshot.phoneName)

            val macBitmap = BatteryRingRenderer.renderGaugeBitmap(
                context = context,
                charge = snapshot.macCharge,
                isCharging = snapshot.macCharging,
                isConnected = snapshot.macConnected,
                iconRes = R.drawable.ic_ms_computer
            )
            views.setImageViewBitmap(R.id.mac_ring_image, macBitmap)
            views.setTextViewText(
                R.id.mac_percent_text,
                snapshot.macCharge?.let { "$it%" } ?: "—"
            )
            val macLabel = when {
                snapshot.macName == null -> "Pair Mac"
                !snapshot.macConnected && snapshot.macCharge != null -> "${snapshot.macName} · Offline"
                !snapshot.macConnected -> "${snapshot.macName} · Offline"
                else -> snapshot.macName
            }
            views.setTextViewText(R.id.mac_name_text, macLabel)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
