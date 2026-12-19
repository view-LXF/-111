package com.echoguard.app

import com.echoguard.app.ui.imageSampleSize
import com.echoguard.app.ui.theme.EchoFontStyle
import com.echoguard.app.ui.theme.EchoUiAppearance
import com.echoguard.app.ui.theme.EchoVisualStyle
import com.echoguard.app.ui.theme.EchoWallpaperPreset
import com.echoguard.app.ui.theme.EchoWpsPaletteHex
import com.echoguard.app.ui.theme.ElderDarkEchoPalette
import com.echoguard.app.ui.theme.ElderLightEchoPalette
import com.echoguard.app.ui.theme.MinimalDarkEchoPalette
import com.echoguard.app.ui.theme.MinimalLightEchoPalette
import com.echoguard.app.ui.theme.PinkDarkEchoPalette
import com.echoguard.app.ui.theme.PinkLightEchoPalette
import com.echoguard.app.ui.theme.PixelDarkEchoPalette
import com.echoguard.app.ui.theme.PixelLightEchoPalette
import com.echoguard.app.ui.theme.echoPaletteFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeStyleTest {

    @Test
    fun defaultsToMinimalBusinessLightOnFirstLaunch() {
        val defaultAppearance = EchoUiAppearance()
        assertEquals(EchoVisualStyle.MINIMAL, defaultAppearance.style)
        assertFalse(defaultAppearance.darkTheme)
        assertFalse(defaultAppearance.elderMode)
        assertEquals(EchoWallpaperPreset.NONE, defaultAppearance.wallpaperPreset)
        assertEquals(EchoFontStyle.SANS, defaultAppearance.fontStyle)
        assertEquals(EchoVisualStyle.MINIMAL, EchoVisualStyle.fromKey(null))
        assertEquals(EchoVisualStyle.MINIMAL, EchoVisualStyle.fromKey("invalid"))
    }

    @Test
    fun resolvesAllStylesAndElderOverridePalettes() {
        assertEquals(MinimalLightEchoPalette, echoPaletteFor(EchoVisualStyle.MINIMAL, darkTheme = false))
        assertEquals(MinimalDarkEchoPalette, echoPaletteFor(EchoVisualStyle.MINIMAL, darkTheme = true))
        assertEquals(PixelLightEchoPalette, echoPaletteFor(EchoVisualStyle.PIXEL, darkTheme = false))
        assertEquals(PixelDarkEchoPalette, echoPaletteFor(EchoVisualStyle.PIXEL, darkTheme = true))
        assertEquals(PinkLightEchoPalette, echoPaletteFor(EchoVisualStyle.PINK, darkTheme = false))
        assertEquals(PinkDarkEchoPalette, echoPaletteFor(EchoVisualStyle.PINK, darkTheme = true))
        assertEquals(ElderLightEchoPalette, echoPaletteFor(EchoVisualStyle.PIXEL, darkTheme = false, elderMode = true))
        assertEquals(ElderDarkEchoPalette, echoPaletteFor(EchoVisualStyle.PINK, darkTheme = true, elderMode = true))

        assertNotEquals(PinkLightEchoPalette.bgBase, PinkLightEchoPalette.bgBottom)
        assertEquals(40, EchoWpsPaletteHex.size)
        assertTrue(EchoFontStyle.fromKey("serif") == EchoFontStyle.SERIF)
        assertTrue(EchoWallpaperPreset.fromKey("sakura") == EchoWallpaperPreset.SAKURA)
    }

    @Test fun olderDevicesSubsampleBeforeLoadingLargeImages() {
        assertEquals(1, imageSampleSize(1024, 1440))
        assertEquals(2, imageSampleSize(2880, 1440))
        assertEquals(4, imageSampleSize(4096, 1440))
        assertEquals(4, imageSampleSize(8000, 2048))
    }
}
