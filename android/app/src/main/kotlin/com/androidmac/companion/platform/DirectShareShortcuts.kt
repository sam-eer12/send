package com.androidmac.companion.platform

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.androidmac.companion.MainActivity
import com.androidmac.companion.PeerMacDevice
import com.androidmac.companion.R

object DirectShareShortcuts {
    const val SHARE_TARGET_CATEGORY = "com.androidmac.companion.category.SHARE_TARGET"
    const val EXTRA_TARGET_PEER_ID = "com.androidmac.companion.EXTRA_TARGET_PEER_ID"
    private const val SHORTCUT_PREFIX = "peer_"

    fun peerIdFromShortcutId(shortcutId: String?): String? {
        if (shortcutId == null || !shortcutId.startsWith(SHORTCUT_PREFIX)) return null
        return shortcutId.removePrefix(SHORTCUT_PREFIX).takeIf { it.isNotEmpty() }
    }

    fun sync(context: Context, peers: List<PeerMacDevice>) {
        val pairedPeers = peers
            .filter { it.paired }
            .sortedWith(compareByDescending<PeerMacDevice> { it.connected }.thenBy { it.deviceName.lowercase() })
            .take(4)

        val desiredIds = pairedPeers.map { "$SHORTCUT_PREFIX${it.deviceId}" }.toSet()
        val existingIds = runCatching {
            ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
        }.getOrDefault(emptyList())

        val staleIds = existingIds.filter { it.startsWith(SHORTCUT_PREFIX) && it !in desiredIds }
        if (staleIds.isNotEmpty()) {
            ShortcutManagerCompat.removeDynamicShortcuts(context, staleIds)
        }

        if (pairedPeers.isEmpty()) return

        val badgeIcon = IconCompat.createWithAdaptiveBitmap(renderDeviceBadgeBitmap(context))
        for ((index, peer) in pairedPeers.withIndex()) {
            val shortcut = ShortcutInfoCompat.Builder(context, "$SHORTCUT_PREFIX${peer.deviceId}")
                .setShortLabel(peer.deviceName)
                .setLongLabel(peer.deviceName)
                .setRank(index)
                .setLongLived(true)
                .setCategories(setOf(SHARE_TARGET_CATEGORY))
                .setPerson(
                    Person.Builder()
                        .setName(peer.deviceName)
                        .setKey(peer.deviceId)
                        .build()
                )
                .setIcon(badgeIcon)
                .setIntent(
                    Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_SEND
                        putExtra(EXTRA_TARGET_PEER_ID, peer.deviceId)
                    }
                )
                .build()
            runCatching {
                ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
            }
        }
    }

    private fun renderDeviceBadgeBitmap(context: Context): Bitmap {
        val size = 216
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size / 2f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center * 0.72f,
                center * 0.65f,
                size * 0.75f,
                intArrayOf(
                    Color.rgb(92, 118, 255),
                    Color.rgb(53, 84, 232),
                    Color.rgb(25, 42, 130)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        val drawable = ContextCompat.getDrawable(context, R.drawable.ic_ms_computer)?.mutate()
        if (drawable != null) {
            drawable.setTint(Color.WHITE)
            val iconSize = (size * 0.42f).toInt()
            val left = (size - iconSize) / 2
            val top = (size - iconSize) / 2
            drawable.setBounds(left, top, left + iconSize, top + iconSize)
            drawable.draw(canvas)
        }
        return bitmap
    }
}
