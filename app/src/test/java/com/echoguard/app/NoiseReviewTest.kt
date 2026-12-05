package com.echoguard.app

import com.echoguard.app.core.audio.NoiseReviewFilter
import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class NoiseReviewTest {
    private val target = WatchTask("a", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
    @Test fun aRecoveredIdentifierAlwaysRequiresHumanReview() {
        for (text in listOf("请爱三十八号取餐", "三十八号")) {
            val review = NoiseReviewPolicy.choose("声音不清楚", text, listOf(target))!!
            assertEquals(MatchLevel.FUZZY_SUSPECT, review.level)
            assertTrue(review.confidence < target.highConfidenceThreshold)
        }
    }
    @Test fun recoveryCannotOverrideAConflictingPrimaryIdentifier() {
        for (text in listOf("请A380号", "请B38号", "请A381号", "请二十四号"))
            assertNull(text, NoiseReviewPolicy.choose(text, "请A38号", listOf(target)))
        assertNull(NoiseReviewPolicy.choose("声音不清楚", "请A30号", listOf(target)))
    }
    @Test fun ambiguousTargetsAndInactiveTasksAreNotAssignedByRecovery() {
        val second = target.copy(id = "b", keyword = "B38")
        assertNull(NoiseReviewPolicy.choose("声音不清楚", "三十八号", listOf(target, second)))
        assertNull(NoiseReviewPolicy.choose("声音不清楚", "请A38号", listOf(target.copy(isActive = false))))
        assertNull(NoiseReviewPolicy.choose("声音不清楚", "请A38号", listOf(target.copy(expiresAtMs = 1)), 2))
    }
    @Test fun digitalSilenceAndShortInputRemainSafe() {
        assertArrayEquals(shortArrayOf(1, -1), NoiseReviewFilter.process(shortArrayOf(1, -1)))
        assertArrayEquals(ShortArray(16000), NoiseReviewFilter.process(ShortArray(16000)))
    }
    @Test fun stationaryNoiseReductionImprovesAKnownSyntheticSignal() {
        val random = Random(83)
        val clean = DoubleArray(32000) { i -> if (i in 6400 until 25600)
            6500 * sin(2 * PI * 1000 * i / 16000) * sin(PI * (i - 6400) / 19200) else 0.0 }
        val noisy = ShortArray(clean.size) { (clean[it] + random.nextInt(-2300, 2301)).roundToInt().toShort() }
        val filtered = NoiseReviewFilter.process(noisy)
        val before = clean.indices.sumOf { (noisy[it] - clean[it]).pow(2) }
        val after = clean.indices.sumOf { (filtered[it] - clean[it]).pow(2) }
        assertTrue("known synthetic noise should be reduced", 10 * log10(before / after) > 1.5)
        val padded = noisy + ShortArray(16000)
        val withSilence = NoiseReviewFilter.process(padded)
        val paddedError = clean.indices.sumOf { (withSilence[it] - clean[it]).pow(2) }
        assertTrue("digital padding must not erase the learned noise floor", 10 * log10(before / paddedError) > 1.5)
    }
    @Test fun consensusRequiresTwoCompleteClosedIdentifiersAndStaysManual() {
        val raw = listOf("请A380号取餐", "请A38号取餐")
        val filtered = listOf("请A30号取餐", "请A38号到前台")
        val review = NoiseReviewPolicy.chooseConsensus(raw, filtered, listOf(target), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, review.level)
        assertTrue(review.confidence < target.highConfidenceThreshold)
        for (text in listOf("请A380号取餐", "请B38号取餐", "请三十八号取餐", "A38", "温度A38度", "请到38号窗口")) {
            assertNull(text, NoiseReviewPolicy.chooseConsensus(raw, listOf(text), listOf(target), 0))
            assertNull(text, NoiseReviewPolicy.chooseConsensus(listOf(text), filtered, listOf(target), 0))
        }
    }
    @Test fun consensusRejectsInactiveExpiredAndMultipleTargets() {
        val text = listOf("请A38号取餐", "请B38号取餐")
        assertNull(NoiseReviewPolicy.chooseConsensus(text, text, listOf(target, target.copy(id = "b", keyword = "B38")), 0))
        assertFalse(NoiseReviewPolicy.hasConsensusCandidate(text, listOf(target.copy(isActive = false)), 0))
        assertNull(NoiseReviewPolicy.chooseConsensus(text, text, listOf(target.copy(expiresAtMs = 1)), 2))
    }
    @Test fun reviewPipelineSkipsAlternativesAfterOrdinaryRecoveryAndClearsScratch() {
        val raw = shortArrayOf(120, -240, 360)
        var scratch: ShortArray? = null
        val review = NoiseReviewPipeline.run("听不清", raw, listOf(target), 0,
            { scratch = it; "请A38号取餐" }, { error("unnecessary alternatives decode") })
        assertEquals("denoise", review.path)
        assertNotNull(review.match)
        assertTrue(scratch!!.all { it == 0.toShort() })
        assertEquals(120.toShort(), raw[0])
    }
    @Test fun reviewPipelineShortCircuitsAbsentRawCandidatesAndClearsFailures() {
        val raw = shortArrayOf(120, -240)
        var scratch: ShortArray? = null
        var calls = 0
        val review = NoiseReviewPipeline.run("听不清", raw, listOf(target), 0,
            { scratch = it; "听不清" }, { calls++; listOf("请A380号取餐") })
        assertNull(review.match)
        assertEquals(1, calls)
        assertTrue(scratch!!.all { it == 0.toShort() })
        var failed = false
        try {
            NoiseReviewPipeline.run("听不清", raw, listOf(target), 0,
                { scratch = it; error("decode failure") }, { emptyList() })
        } catch (_: IllegalStateException) { failed = true }
        assertTrue(failed)
        assertTrue(scratch!!.all { it == 0.toShort() })
        assertEquals(120.toShort(), raw[0])
    }
    @Test fun reviewPipelineRecoversConsensusWithoutTrustingPathLikelihood() {
        var calls = 0
        val review = NoiseReviewPipeline.run("请A380号取餐", shortArrayOf(120, -240), listOf(target), 0,
            { "听不清" }, { calls++; listOf("请A38号取餐") })
        assertEquals(2, calls)
        assertEquals("consensus", review.path)
        assertEquals(MatchLevel.FUZZY_SUSPECT, review.match!!.level)
        assertEquals(1, review.rawAlternatives.size)
        assertEquals(1, review.filteredAlternatives.size)
        assertNull(NoiseReviewPolicy.choose("请A380号取餐", "请A38号取餐", listOf(target), 0))
    }
    @Test fun destinationWindowAndCasualNumbersDoNotBlockRecovery() {
        for (primary in listOf("请到二号窗口取餐", "请到2号窗口取餐", "请到一楼前台", "请一位顾客一会儿到前台")) {
            val review = NoiseReviewPolicy.choose(primary, "请爱三十八号到二号窗口取餐", listOf(target))!!
            assertEquals(primary, MatchLevel.FUZZY_SUSPECT, review.level)
        }
        for (conflict in listOf("请B38号到二号窗口", "请二十四号到二号窗口")) {
            assertNull(conflict, NoiseReviewPolicy.choose(conflict, "请A38号到二号窗口", listOf(target)))
        }
        val main = QueueNumberMatcher.match("请三十八号到二号窗口", target)!!
        val biased = QueueNumberMatcher.match("请诶三十八号到二号窗口", target)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, SpeechMatchPolicy.choose(main, biased, "请三十八号到二号窗口")!!.level)
    }
}
