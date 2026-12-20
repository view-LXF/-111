package com.echoguard.app

import com.echoguard.app.core.domain.QueueClues
import org.junit.Assert.*
import org.junit.Test

class QueueCluesTest {
    @Test fun digitsAloneDoNotInheritAnyLetter() {
        for (text in listOf("请配三十八号顾客到前排取开", "请38号顾客", "请的三八号顾客")) {
            assertEquals(text, listOf("38"), QueueClues.extract(text))
        }
        assertEquals(listOf("B38"), QueueClues.extract("请比三十八号顾客到窗口"))
        assertEquals(listOf("A380"), QueueClues.extract("请A380号顾客取餐"))
        assertEquals(listOf("C09"), QueueClues.extract("请C09号顾客"))
    }

    @Test fun locationsUnrelatedNumbersAndLongIdentifiersAreNotShown() {
        for (text in listOf("请到A38号窗口领取", "请到B93号号窗口办理", "请到B93号", "今天38度",
            "手机号13812345678", "我有38元", "张三住在A38号楼", "B93号称后并去查呀", "A38B号顾客",
            "G9012次列车", "请38号柜台", "请到三号诊室", "请A38。零号顾客", "ABC98号顾客")) {
            assertEquals(text, emptyList<String>(), QueueClues.extract(text))
        }
    }

    @Test fun destinationsAreNotCallsEvenWithALetterOrAnAction() {
        for (text in listOf("请到A38号取餐窗口", "请到A38号取药窗口", "请到A38号取件柜", "请到爱三十八号取餐")) {
            assertEquals(text, emptyList<String>(), QueueClues.extract(text))
        }
        assertEquals(listOf("38"), QueueClues.extract("轮到38号顾客取餐"))
        assertEquals(listOf("A38"), QueueClues.extract("请A38号顾客到A38号取餐窗口"))
        assertEquals(listOf("B28"), QueueClues.extract("请B28号顾客到A38号办理"))
    }

    @Test fun aSecondShortCallPreventsFalseAgreementOnThePreviousCall() {
        val reading = QueueClues.read(ShortArray(8_000) { 120 }, 0L, {},
            { "请A38号顾客。请B38号" }, { "请A38号顾客" })
        assertEquals(listOf("A38", "B38"), reading.primary)
        assertNull(reading.shared)
        assertTrue(reading.hasUnresolved)
        assertEquals(listOf("A38", "B38"), QueueClues.extract("请A38号。请B38号顾客"))
        assertEquals(emptyList<String>(), QueueClues.extract("请A38号。窗口取餐"))
        assertEquals(emptyList<String>(), QueueClues.extract("请到。A38号"))
    }

    @Test fun aShortCallAfterACompletedRoleIsNotLostAtAComma() {
        for (mark in listOf("，", ",", "；", ";", "、", "：", ":")) {
            val reading = QueueClues.read(ShortArray(8_000) { 120 }, 0L, {},
                { "请A38号顾客" + mark + "请B38号" }, { "请A38号顾客" })
            assertEquals(listOf("A38", "B38"), reading.primary)
            assertNull(reading.shared)
            assertEquals(listOf("B38"), QueueClues.extract("请到A38号人工服务窗口" + mark + "请B38号"))
        }
        assertEquals(listOf("38"), QueueClues.extract("请38号，请到窗口"))
        assertTrue(QueueClues.extract("请A38号，窗口取餐").isEmpty())
    }

    @Test fun surfaceAtMostThreeDistinctNumbersAndKeepDisagreementVisible() {
        val clip = ShortArray(80_000) { 320 }
        val result = QueueClues.read(clip, 1200L, {}, { "请A38号顾客，A38号顾客，B38号取餐，C98号请来，D90号取件" },
            { "我叫王某，A380号请来" })
        assertEquals(listOf("A38", "B38", "C98"),result.primary)
        assertEquals(listOf("A380"),result.secondary)
        assertTrue(result.hint.contains("不同"))
        assertTrue(clip.all { it == 0.toShort() })
        assertFalse(result.toString().contains("王某"))
        assertEquals(5000L,result.windowMs)
        assertEquals(800L,result.remainingMs(15400L))
        assertEquals(0L,result.remainingMs(16200L))
    }

    @Test fun noSignalSkipsAllDecodersAndQuietWordsStillGetAChance() {
        fun forbidden(pcm: ShortArray): String = error("unexpected decode of " + pcm.size)
        val silent = QueueClues.read(ShortArray(16000), 0L, {}, ::forbidden, ::forbidden)
        assertEquals(QueueClues.Signal.ZERO, silent.signal)
        val quiet = QueueClues.read(ShortArray(20000) { 5 }, 0L, {}, { "请配三十八号顾客" }, null)
        assertEquals(QueueClues.Signal.LOW,quiet.signal)
        assertEquals(listOf("38"), quiet.primary)
        assertTrue(quiet.hint.contains("字母"))
        assertNull(quiet.secondary)
        assertEquals(QueueClues.Signal.PRESENT,QueueClues.signal(ShortArray(1600) { Short.MIN_VALUE }))
    }

    @Test fun onlySharedEvidenceIsVisibleWithoutOpeningDetails() {
        fun pair(a: String, b: String) = QueueClues.read(ShortArray(8_000) { 120 }, 0L, {}, { a }, { b })
        assertEquals("A38", pair("A38号顾客", "请爱三八号取餐").shared)
        for (other in listOf("B38号顾客", "三八号顾客")) {
            val value = pair("A38号顾客", other)
            assertEquals("38", value.shared)
            assertTrue(value.hasUnresolved)
            assertTrue(value.hint.contains("字母"))
        }
        for (other in listOf("A380号顾客", "A038号顾客", "请A38号顾客和B22号顾客", "")) {
            val value = pair("A38号顾客", other)
            assertNull(other, value.shared)
            assertTrue(value.hasUnresolved)
        }
        assertNull(QueueClues.sharedReading(listOf("B25"),null))
        assertEquals("025",QueueClues.sharedReading(listOf("B025"),listOf("025")))
    }

    @Test fun keepExtraHistoryOnlyAfterAQuietTailWithClearContrast() {
        fun recent(body: Int, tail: Int): ShortArray =
            ShortArray(7 * 16_000) { (if (it < 5 * 16_000) body else tail).toShort() }
        assertEquals(5 * 16_000, QueueClues.windowSamples(recent(1000, 1000)))
        assertEquals(5 * 16_000, QueueClues.windowSamples(recent(84, 80)))
        assertEquals(5 * 16_000, QueueClues.windowSamples(recent(2000, 300)))
        assertEquals(5 * 16_000, QueueClues.windowSamples(recent(0, 0)))
        assertEquals(7 * 16_000, QueueClues.windowSamples(recent(800, 20)))
        assertEquals(6003, QueueClues.windowSamples(ShortArray(6003)))
        val clip = recent(700, 700)
        val result = QueueClues.read(clip, 0, {}, { part -> assertEquals(80000, part.size); "请B38号取件" }, null)
        assertEquals(5000L, result.windowMs)
        assertTrue(clip.all { it == 0.toShort() })
    }

    @Test fun lateTapStillIncludesFourSecondsOfAnnouncement() {
        val ring = com.echoguard.app.core.audio.CircularAudioBuffer()
        val call = ShortArray(4 * 16_000) { 230 }
        ring.write(call)
        ring.write(ShortArray(3 * 16_000))
        val clip = ring.readLastMillis(QueueClues.WINDOW_MS)
        assertEquals(7 * 16_000, clip.size)
        assertEquals(7 * 16_000, QueueClues.windowSamples(clip))
        assertArrayEquals(call, clip.copyOfRange(0, call.size))
        ring.clear()
        assertTrue(ring.readLastMillis(QueueClues.WINDOW_MS).isEmpty())
    }

    @Test fun cancellationAndDecoderErrorsEraseTheCopiedWindow() {
        for (failure in listOf(false,true)) {
            val pcm = ShortArray(8_000) { 900 }
            var active = true
            assertThrows(IllegalStateException::class.java) {
                QueueClues.read(pcm, 0L, {check(active)}, {
                    active = false
                    if (failure) error("decoder")
                    "请A38号顾客"
                }, { fail("second decoder ran after stop"); "" })
            }
            assertTrue(pcm.all { it == 0.toShort() })
        }
    }
}
