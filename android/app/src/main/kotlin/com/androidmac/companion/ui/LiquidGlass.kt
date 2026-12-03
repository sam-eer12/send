package com.androidmac.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule

val LocalKinBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun KinLiquidScaffold(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = rememberLayerBackdrop()

    Box(modifier = modifier.fillMaxSize()) {
        // Sibling background layer sampled by Kyant0/AndroidLiquidGlass drawBackdrop modifiers.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(KinColors.Obsidian)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            KinColors.Cobalt.copy(alpha = 0.24f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.16f, size.height * 0.12f),
                        radius = size.maxDimension * 0.65f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            KinColors.Indigo.copy(alpha = 0.22f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.28f),
                        radius = size.maxDimension * 0.55f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            KinColors.Cyan.copy(alpha = 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.48f, size.height * 0.86f),
                        radius = size.maxDimension * 0.62f
                    )
                )
            }
        }

        CompositionLocalProvider(LocalKinBackdrop provides backdrop) {
            Box(
                modifier = Modifier.fillMaxSize(),
                content = content
            )
        }
    }
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    surfaceColor: Color = KinColors.GlassSurface.copy(alpha = 0.62f),
    blurRadius: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = LocalKinBackdrop.current
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    val glassModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(blurRadius.toPx())
                lens(10.dp.toPx(), 20.dp.toPx(), depthEffect = true)
            },
            highlight = { Highlight.Default.copy(alpha = 0.45f) },
            shadow = { Shadow(radius = 20.dp, color = Color.Black.copy(alpha = 0.30f)) },
            onDrawSurface = {
                drawRect(surfaceColor)
            }
        )
    } else {
        Modifier
            .clip(shape)
            .background(surfaceColor)
            .border(1.dp, KinColors.Hairline, shape)
    }

    val clickableModifier = if (onClick != null) {
        Modifier
            .kinPressScale(pressed, reducedMotion)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(clickableModifier)
            .then(glassModifier),
        content = content
    )
}

@Composable
fun LiquidGlassPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    surfaceColor: Color = KinColors.GlassSurfaceElevated.copy(alpha = 0.68f),
    content: @Composable RowScope.() -> Unit
) {
    val backdrop = LocalKinBackdrop.current
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape: Shape = Capsule()

    val glassModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(14.dp.toPx())
                lens(8.dp.toPx(), 16.dp.toPx())
            },
            highlight = { Highlight.Default.copy(alpha = 0.55f) },
            shadow = { Shadow(radius = 14.dp, color = Color.Black.copy(alpha = 0.25f)) },
            onDrawSurface = {
                if (tint != Color.Unspecified) {
                    drawRect(tint.copy(alpha = 0.42f))
                } else {
                    drawRect(surfaceColor)
                }
            }
        )
    } else {
        Modifier
            .clip(CircleShape)
            .background(if (tint != Color.Unspecified) tint else surfaceColor)
            .border(1.dp, KinColors.Hairline, CircleShape)
    }

    Row(
        modifier = modifier
            .kinPressScale(pressed && enabled, reducedMotion)
            .then(glassModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    surfaceColor: Color = KinColors.GlassSurfaceElevated.copy(alpha = 0.65f),
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = LocalKinBackdrop.current
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val glassModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { CircleShape },
            effects = {
                vibrancy()
                blur(14.dp.toPx())
                lens(8.dp.toPx(), 16.dp.toPx())
            },
            highlight = { Highlight.Default.copy(alpha = 0.50f) },
            shadow = { Shadow(radius = 12.dp, color = Color.Black.copy(alpha = 0.25f)) },
            onDrawSurface = {
                drawRect(surfaceColor)
            }
        )
    } else {
        Modifier
            .clip(CircleShape)
            .background(surfaceColor)
            .border(1.dp, KinColors.Hairline, CircleShape)
    }

    Box(
        modifier = modifier
            .size(size)
            .kinPressScale(pressed, reducedMotion)
            .then(glassModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}
