package com.androidmac.companion.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

object ClipboardAdapter {
    /**
     * Reads clipboard text only while the app has foreground focus (Android 10+ requirement).
     */
    fun readClipboardText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
    }

    fun writeClipboardText(context: Context, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("Companion Clipboard", text))
    }
}
