package com.echoguard.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.ui.theme.EchoTheme
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun RiverOpening(onFinish: () -> Unit) {
    val clock = remember { Animatable(0f) }
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(Unit) {
        clock.animateTo(1f, tween(800, easing = LinearEasing))
        finish()
    }
    OpeningFrame(clock.value, onFinish)
}

private fun Float.phase(start: Float, end: Float): Float {
    val v = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return v * v * (3f - 2f * v)
}

@Composable
internal fun OpeningFrame(t: Float, skip: () -> Unit) {
    val c = EchoTheme.colors
    val scene = remember(c.isDark) { RiverPainting(c.isDark).openingLayers() }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = 1f - t.phase(.84f, 1f) }
            .background(c.bgBase)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClickLabel = "跳过启动动画", onClick = skip
            ).safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.graphicsLayer {
                translationY = 12.dp.toPx() * (1 - t.phase(0f, .36f))
            }, verticalAlignment = Alignment.CenterVertically) {
                PixelIcon(Motif.Lantern, modifier = Modifier.size(44.dp, 54.dp))
                Spacer(Modifier.width(8.dp))
                PixelIcon(Motif.Seal, Modifier.size(102.dp, 48.dp), c.textPrimary, description = "听界")
            }
            Spacer(Modifier.height(30.dp))
            Canvas(Modifier.widthIn(max = 490.dp).fillMaxWidth(.94f).aspectRatio(2.25f)) {
                // Use the same 200 × 76 grid as the home painting. Snap sprites to whole pixels.
                val unit = size.width / 218f
                val top = center.y - 38 * unit
                val left = center.x - 100 * unit
                val span = (5 + 95 * t.phase(0f, .59f)).roundToInt()
                val wood = if (c.isDark) Color(0xFFBD764B) else Color(0xFF7C412D)
                val gold = Color(0xFFEBAD54)
                fun tile(x: Int, y: Int, w: Int, h: Int, ink: Color) {
                    drawRect(ink, Offset(left + x * unit, top + y * unit), Size(w * unit, h * unit))
                }
                fun sprite(bitmap: ImageBitmap, x: Float = 0f, y: Float = 0f) {
                    drawImage(bitmap,
                        dstOffset = IntOffset((left + x * unit).roundToInt(), (top + y * unit).roundToInt()),
                        dstSize = IntSize((200 * unit).roundToInt(), (76 * unit).roundToInt()),
                        filterQuality = FilterQuality.None)
                }
                tile(100 - span, -2, 2 * span, 80, wood)
                tile(100 - span, -1, 2 * span, 78, gold)
                clipRect(left + (100 - span) * unit, top, left + (100 + span) * unit, top + 76 * unit) {
                    sprite(scene.sky)
                    sprite(scene.sun, y = 29 * (1 - t.phase(.09f, .69f)))
                    sprite(scene.clouds, x = 16 * (t - 1f))
                    sprite(scene.peaks, y = 8 * (1 - t.phase(.08f, .51f)))
                    sprite(scene.river)
                    sprite(scene.banks)
                    sprite(scene.boat, x = 26 * (1 - t), y = sin(t * 12f) * .65f)
                    val ink = if (c.isDark) Color(0xFFFFE6AB) else Color(0xFF254548)
                    for (i in 0..2) {
                        val x = 48 + (45 * t).roundToInt() - i * 10
                        val y = 25 - (8 * t).roundToInt() + (if (i == 1) -3 else i)
                        val wing = ((t * 10).toInt() + i) % 2
                        tile(x, y, 2, 1, ink)
                        tile(x - 2, y - wing, 2, 1, ink)
                        tile(x + 2, y - wing, 2, 1, ink)
                    }
                }
                for (x in intArrayOf(95 - span, 100 + span)) {
                    tile(x + 1, -8, 3, 92, wood)
                    tile(x, -5, 5, 86, wood)
                    tile(x + 1, -4, 1, 84, gold)
                    tile(x, -4, 5, 2, gold)
                    tile(x, 78, 5, 2, gold)
                }
            }
            Spacer(Modifier.height(24.dp))
            Canvas(Modifier.size(120.dp, 28.dp)) {
                for (i in -8..8) {
                    val pulse = sin(t * 17f - i * .84f)
                    val h = (2 + 23 * pulse * pulse * (1 - kotlin.math.abs(i) / 8f)).roundToInt().dp.toPx()
                    drawRect(c.accent, Offset(center.x + (i * 7 - 2).dp.toPx(), center.y - h / 2),
                        Size(4.dp.toPx(), h))
                }
            }
        }
        Text("轻触跳过", Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp),
            color = c.textSecondary, fontSize = 14.sp)
    }
}
