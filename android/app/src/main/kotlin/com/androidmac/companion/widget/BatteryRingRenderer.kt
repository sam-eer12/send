package com.androidmac.companion.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat

object BatteryRingRenderer {
    fun renderGaugeBitmap(
        context: Context,
        charge: Int?,
        isCharging: Boolean,
        isConnected: Boolean,
        @DrawableRes iconRes: Int,
        sizePx: Int = 162
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = sizePx * 0.085f
        val inset = stroke / 2f + 4f
        val oval = RectF(inset, inset, sizePx - inset, sizePx - inset)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = Color.argb(46, 255, 255, 255)
        }
        canvas.drawOval(oval, trackPaint)

        val ringColor = when {
            charge == null || !isConnected -> Color.argb(135, 154, 166, 193)
            isCharging -> Color.rgb(48, 209, 88)
            charge <= 20 -> Color.rgb(255, 159, 10)
            else -> Color.rgb(48, 209, 88)
        }

        if (charge != null && charge > 0) {
            val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                color = ringColor
            }
            val sweepAngle = (charge.coerceIn(0, 100) / 100f) * 360f
            canvas.drawArc(oval, -90f, sweepAngle, false, sweepPaint)
        }

        val icon = ContextCompat.getDrawable(context, iconRes)?.mutate()
        if (icon != null) {
            val iconTint = if (isConnected || charge != null) Color.WHITE else Color.argb(160, 200, 210, 230)
            icon.setTint(iconTint)
            val iconSize = (sizePx * 0.40f).toInt()
            val left = (sizePx - iconSize) / 2
            val top = (sizePx - iconSize) / 2
            icon.setBounds(left, top, left + iconSize, top + iconSize)
            icon.draw(canvas)
        }

        if (isCharging && isConnected) {
            val dotRadius = sizePx * 0.085f
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.rgb(48, 209, 88)
            }
            canvas.drawCircle(sizePx * 0.80f, sizePx * 0.20f, dotRadius, dotPaint)
        }

        return bitmap
    }
}
