package com.echoguard.app

import com.echoguard.app.core.audio.QueueRetryAudio
import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class QueueGuardTest {
    private val a = WatchTask("A", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)

    private fun guarded(text: String, task: WatchTask = a) =
        QueueNumberMatcher.match(text, task)?.let(QueueGuard::primary)

    @Test fun exactIdentityAndCallContextAreDifferentRequirements() {
        for (text in listOf("请爱三十七号顾客", "请三十八号顾客", "请B38号到柜台", "请A380号到服务台",
            "请到A38号窗口", "请A38好柜台", "温度为38", "请A38号诊室")) {
            assertNull(text, guarded(text))
        }
        assertEquals(MatchLevel.FUZZY_SUSPECT, guarded("A38")?.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, guarded("请爱三十八号顾客到二号窗口")?.level)
        assertEquals(MatchLevel.FUZZY_SUSPECT, guarded("请A38号到前台", a.copy(manualReviewOnly = true))?.level)
        assertNull(guarded("请A38号到柜台", a.copy(keyword = "A038")))
        assertEquals(MatchLevel.HIGH_CONFIDENCE, guarded("请A038号到柜台", a.copy(keyword = "A038"))?.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, guarded("请去A38号窗口", a.copy(category = TaskCategory.STATION_GATE))?.level)
    }

    @Test fun explicitCompetitorsVetoEveryAdditionalRoute() {
        val target = "请爱三十八号顾客到前台"
        for (main in listOf("请到A38号窗口", "请爱三十七号到柜台", "请三十八号顾客", "请B38号顾客", "请A380号到", "请第三十八号取餐")) {
            val observation = QueueObservation(main, target, target, target, listOf(target), listOf(target), target, target)
            assertTrue(main, QueueGuard.conflict(main, a))
            assertEquals(main, QueueDecision.MISS, QueueComparison.decide(observation, a.keyword, true).decision)
        }
        assertFalse(QueueGuard.conflict("请A38号顾客和B38号顾客到前台", a))
        assertFalse(QueueGuard.conflict("请到二号窗口", a))
    }

    @Test fun twoModelsMustAgreeOnDigitsAndConstrainTheLetter() {
        val h = a.copy(keyword = "H71")
        val main = "请爱去七十一号顾客"
        val alt = "请艾吃七十一号顾客"
        assertTrue(QueueGuard.corroboratesPrefix(main, alt, h))
        val match = DialectReviewPolicy.choose(main, alt, listOf(h), 0, strictQueue = true)
        assertEquals(MatchLevel.FUZZY_SUSPECT, match?.level)
        assertNull(DialectReviewPolicy.choose(main, alt, listOf(h.copy(fuzzyAlertThreshold = .85f)), 0, strictQueue = true))
        for (s in listOf("请爱去七十二号顾客", "请七十一号顾客", "请爱尔七十一号顾客", "请爱去七十一号窗口",
            "请爱去七十一号顾客请爱去七十一号到前台", "请比七十一号顾客")) {
            assertFalse(s, QueueGuard.corroboratesPrefix(main, s, h))
        }
        assertFalse(QueueGuard.corroboratesPrefix(main, alt, a))
    }

    @Test fun retryIsBoundedAndNeverAutomaticallyPlays() {
        val slow = "请爱三十八号顾客"
        var scratch: ShortArray? = null
        var count = 0
        fun run(first: String, strict: Boolean = true, ordinary: String = "") =
            NoiseReviewPipeline.run("听不清", shortArrayOf(100, 500, -400), listOf(a), 0L,
                { ordinary }, { emptyList() }, strictQueue = strict, dialectText = first,
                retryDecoder = { count++; scratch = it; slow })
        assertNull(run("今天天气晴朗").match)
        assertNull(run("请爱三十七号到柜台").match)
        assertNull(run("顾客", false).match)
        assertEquals("denoise", run("顾客", ordinary = slow).path)
        assertEquals(0, count)
        val review = run("请听不清号顾客")
        assertEquals(1, count)
        assertTrue(scratch!!.all { it == 0.toShort() })
        assertEquals("queue_retry", review.path)
        assertEquals(MatchLevel.FUZZY_SUSPECT, review.match?.level)
        assertNull(QueueGuard.chooseRetry("", "请顾客", slow, listOf(a.copy(isActive = false)), 1))
        assertNull(QueueGuard.chooseRetry("", "请顾客", slow, listOf(a.copy(expiresAtMs = 1)), 1))
        assertNull(QueueGuard.chooseRetry("", "请顾客", slow, listOf(a.copy(fuzzyAlertThreshold = .8f)), 1))
        assertNull(QueueGuard.chooseRetry("", "请顾客", slow, listOf(a, a.copy(id = "other")), 1))
    }

    @Test fun failureClearsAllRetryAudio() {
        var clean: ShortArray? = null
        var slow: ShortArray? = null
        val audio = shortArrayOf(400, 1234, 777)
        val outcome = runCatching {
            NoiseReviewPipeline.run("听不清", audio, listOf(a), 0, { clean = it; "" }, { emptyList() },
                strictQueue = true, dialectText = "顾客", retryDecoder = { slow = it; error("bad") })
        }
        assertTrue(outcome.isFailure)
        assertTrue(clean!!.all { it == 0.toShort() } && slow!!.all { it == 0.toShort() })
        assertArrayEquals(shortArrayOf(400, 1234, 777), audio)
    }

    @Test fun interpolationCapsTheInputAndPreservesLimits() {
        assertEquals(0, QueueRetryAudio.slower(shortArrayOf()).size)
        assertArrayEquals(shortArrayOf(42), QueueRetryAudio.slower(shortArrayOf(42)))
        val extreme = ShortArray(150_000) { if (it < 30_000) Short.MAX_VALUE else Short.MIN_VALUE }
        val slow = QueueRetryAudio.slower(extreme)
        assertEquals(119_999 * 100 / 94 + 1, slow.size)
        assertTrue(slow.all { it == Short.MIN_VALUE })
        assertEquals(940, QueueRetryAudio.slower(shortArrayOf(0, 1000))[1].toInt())
    }

    @Test fun strictStreamingWithdrawsAnEarlierCodeWhenItIsCorrected() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        val wrong = QueueNumberMatcher.match("请A37号到", a)!!
        val exact = QueueNumberMatcher.match("请A38号到", a)!!
        tracker.offer(wrong, 1000)
        assertNull(tracker.peekPendingKeyword())
        tracker.offer(exact, 2000)
        tracker.reconcilePrimaryText("请A37号到", true)
        assertTrue(tracker.advance(3000, false, true).isEmpty())
        tracker.offer(exact, 4000)
        assertEquals(1, tracker.pollInstantWake(4000).size)
        assertEquals(1, tracker.advance(4100, false, true).size)
    }

    @Test fun aLocationSuffixCanWithdrawTheUnfinishedCallBeforeAnySound() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        val partial = QueueNumberMatcher.match("请A38号", a)!!
        tracker.offer(partial, 8000)
        assertTrue(tracker.pollInstantWake(8000).isEmpty())
        assertTrue(tracker.advance(64000, false).isEmpty())
        tracker.reconcilePrimaryText("请A38号窗口办理", true)
        assertTrue(tracker.advance(66000, false, true).isEmpty())
        tracker.offer(partial, 67000)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, tracker.advance(70000, false, true).single().match.level)
    }

    @Test fun pairedComparisonHasNoCrossTaskLeakage() {
        val text = "请比四十二号到服务台"
        val observation = QueueObservation(text, text, text, text, listOf(text), listOf(text), text, text)
        for (keyword in listOf("B43", "B40", "B4", "B420", "A42", "42")) {
            assertEquals(keyword, QueueDecision.MISS, QueueComparison.decide(observation, keyword, true).decision)
        }
        assertEquals(QueueDecision.AUTO, QueueComparison.decide(observation, "B42", true).decision)
        assertEquals(QueueDecision.REVIEW, QueueComparison.decide(observation, "B43", false).decision)
    }
}
