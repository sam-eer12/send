package com.androidmac.companion.ui

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

object KinMotion {
    // Exact /animate tokens
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)
    val EaseDrawer = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    const val PRESS_MS = 140
    const val POPOVER_MS = 180
    const val MODAL_MS = 240
    const val SHEET_MS = 320
    const val STAGGER_STEP_MS = 45

    fun <T> easeOutSpec(durationMs: Int = POPOVER_MS, delayMs: Int = 0) =
        tween<T>(durationMillis = durationMs, delayMillis = delayMs, easing = EaseOut)

    fun <T> easeInOutSpec(durationMs: Int = MODAL_MS, delayMs: Int = 0) =
        tween<T>(durationMillis = durationMs, delayMillis = delayMs, easing = EaseInOut)

    fun <T> drawerSpec(durationMs: Int = SHEET_MS) =
        tween<T>(durationMillis = durationMs, easing = EaseDrawer)

    fun <T> gentleSpring() =
        spring<T>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun Modifier.kinPressScale(pressed: Boolean, reducedMotion: Boolean): Modifier {
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.97f else 1f,
        animationSpec = KinMotion.easeOutSpec(KinMotion.PRESS_MS),
        label = "kinPressScale"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
