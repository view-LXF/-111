package com.echoguard.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.echoguard.app.ui.theme.*
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteContrastTest {
    private val palettes = listOf(
        MinimalLightEchoPalette, MinimalDarkEchoPalette, PixelLightEchoPalette, PixelDarkEchoPalette,
        PinkLightEchoPalette, PinkDarkEchoPalette, ElderLightEchoPalette, ElderDarkEchoPalette
    )

    private fun readable(foreground: Color, background: Color, label: String) {
        val a = foreground.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue("$label contrast=$ratio", ratio >= 4.5f)
    }

    @Test fun navigationAndPlaceholdersStayReadable() {
        palettes.forEachIndexed { i, c ->
            readable(c.textMuted, c.surfaceNav, "navigation $i")
            readable(c.textMuted, c.cardBg, "tasks $i")
            readable(c.textMuted, c.cardBgSoft, "timestamp $i")
            readable(c.consoleMuted, c.console, "listening mode $i")
        }
    }

    @Test fun monitorActionsHaveEnoughContrast() {
        palettes.forEachIndexed { i, c ->
            readable(c.onBrand, c.brand, "add $i")
            readable(c.onBrand, c.emerald, "start $i")
            readable(c.onBrand, c.rose, "stop $i")
        }
    }
}
