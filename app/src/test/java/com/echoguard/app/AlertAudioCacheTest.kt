package com.echoguard.app

import com.echoguard.app.core.audio.AlertAudioCache
import org.junit.Assert.*
import org.junit.Test

class AlertAudioCacheTest {
    private var now = 5L
    private val cache = AlertAudioCache { now }

    @Test fun readsExpireExactlyAtDeadlineEvenWithoutMaintenanceTick() {
        val raw = shortArrayOf(7, 2)
        val enhanced = shortArrayOf(9, 4)
        cache.put("alert", raw, enhanced)
        now += 14_999
        val played = cache.copy("alert", true)!!
        assertArrayEquals(enhanced, played)
        played.fill(0)
        assertArrayEquals(shortArrayOf(9, 4), cache.copy("alert", true))
        now++
        assertNull(cache.copy("alert", false))
        assertArrayEquals(ShortArray(2), raw)
        assertArrayEquals(ShortArray(2), enhanced)
        assertTrue(cache.available().isEmpty())
    }

    @Test fun replacementEvictionAndClearOverwriteBothViews() {
        val old = shortArrayOf(8)
        val oldEnhanced = shortArrayOf(6)
        cache.put("a", old, oldEnhanced)
        val replacement = shortArrayOf(9)
        cache.put("a", replacement, shortArrayOf(10))
        assertArrayEquals(ShortArray(1), old)
        assertArrayEquals(ShortArray(1), oldEnhanced)
        val rest = List(5) { shortArrayOf(2) to shortArrayOf(3) }
        rest.forEachIndexed { index, pair -> cache.put(index.toString(), pair.first, pair.second) }
        assertArrayEquals(ShortArray(1), replacement)
        assertNull(cache.copy("a", true))
        assertEquals(5, cache.available().size)
        cache.clear()
        assertTrue(rest.all { it.first[0].toInt() == 0 && it.second[0].toInt() == 0 })
        assertTrue(cache.available().isEmpty())
    }

    @Test fun independentLifetimesAndMissingEnhancedAudio() {
        cache.put("a", shortArrayOf(1), shortArrayOf(2))
        now += 1000
        cache.put("b", shortArrayOf(3), ShortArray(0))
        now += 14_000
        assertEquals(setOf("b"), cache.available())
        assertArrayEquals(shortArrayOf(3), cache.copy("b", true))
        now = 0
        assertNull(cache.copy("b", false))
    }
}
