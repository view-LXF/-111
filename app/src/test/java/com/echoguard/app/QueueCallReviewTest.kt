package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class QueueCallReviewTest {
    private val task = WatchTask("a", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
    private val speech = "请爱三十八号顾客到前台取餐"
    private val unclear = "请听不清号顾客到前台"

    @Test fun excludesMisheardDestinationsAndMeasurementsWithoutHidingOtherCalls() {
        val ticket = task.copy(keyword = "43")
        val other = task.copy(keyword = "81")
        for (text in listOf("请到四十三好窗口领取物品", "请前往43好 柜台", "气温为四十三种", "湿度约 43")) {
            assertNull(text, QueueNumberMatcher.match(text, ticket))
        }
        assertNull(QueueNumberMatcher.match("车厢温度为八十一种", other))
        val mixed = "车厢温度为四十三种，请八十一号顾客到四十三好窗口"
        assertNull(QueueNumberMatcher.match(mixed, ticket))
        assertEquals(MatchLevel.HIGH_CONFIDENCE, QueueNumberMatcher.match(mixed, other)?.level)
        assertNotNull(QueueNumberMatcher.match("请四十三号顾客到窗口", ticket))
        assertNotNull(QueueNumberMatcher.match("请到四十三好窗口", ticket.copy(category = TaskCategory.STATION_GATE)))
    }

    @Test fun agreesAcrossReadingsButNeverPromotesToAutomatic() {
        val match = QueueCallReview.choose(unclear, speech, "请艾三八号到前台", listOf(task), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, match.level)
        assertEquals(unclear, match.matchedSnippet)
        assertTrue(match.confidence < task.highConfidenceThreshold)
        assertFalse(MonitoringMode.FIRST_HIT.stopsAfter(
            AlertEvent("r", "核对", task.id, task.keyword, unclear, match.confidence, match.level)))
    }

    @Test fun respectsExactBoundariesAndRequiresBothViews() {
        for (other in listOf("", "请爱三百八十号顾客", "请比三十八号顾客", "请爱三七号顾客",
            "请三十八号顾客", "请爱零三八号顾客", "请爱三十八号窗口", "请爱三十八号顾客到十号窗口")) {
            assertNull(other, QueueCallReview.choose(unclear, speech, other, listOf(task), 0))
            assertNull(other, QueueCallReview.choose(unclear, other, speech, listOf(task), 0))
        }
    }

    @Test fun rejectsAmbiguousOrMalformedSlots() {
        for (bad in listOf("请到三十八号顾客", "请爱[unk]三八号顾客", "请前台爱三八号到",
            "请三八号", "三八号顾客", "请三八号窗口", "请三八号顾客到二号窗口", "请三八个号到")) {
            assertNull(bad, QueueCallReview.identifier(bad))
        }
    }

    @Test fun restrictsHomophonesToSlotAndPreservesLeadingZeros() {
        assertEquals("F36", QueueCallReview.identifier("请艾弗三十溜号顾客"))
        assertEquals("3716", QueueCallReview.identifier("请三七伊溜号顾客"))
        assertEquals("L04", QueueCallReview.identifier("请艾尔零四号到"))
        assertEquals("E47", QueueCallReview.identifier("请一四十七号顾客"))
    }

    @Test fun primaryConflictAndUnrelatedNumbersVetoBothVotes() {
        for (primary in listOf("请爱三百八十号顾客", "请B38号", "请爱三十七号到前台", "请二十四号顾客",
            "今天吃午饭", "请到三十八号窗口", "请三十八号顾客", "温度三十八度，号码不清楚")) {
            assertNull(primary, QueueCallReview.choose(primary, speech, speech, listOf(task), 0))
        }
    }

    @Test fun checksUserPreferencesAndActiveTasks() {
        for (other in listOf(task.copy(isActive = false), task.copy(expiresAtMs = 1),
            task.copy(fuzzyAlertThreshold = .8f), task.copy(category = TaskCategory.STATION_GATE))) {
            assertNull(QueueCallReview.choose(unclear, speech, speech, listOf(other), 1))
        }
        assertNull(QueueCallReview.choose(unclear, speech, speech, listOf(task, task.copy(id = "duplicate")), 0))
        val neighbor = task.copy(id = "other", keyword = "B38")
        assertEquals(task.id, QueueCallReview.choose(unclear, speech, speech, listOf(neighbor, task), 0)?.task?.id)
    }

    @Test fun extraPassRunsOnlyWhenNeededAndClearsScratch() {
        val raw = shortArrayOf(23, 56)
        var filtered: ShortArray? = null
        var calls = 0
        fun run(primary: String, output: String, ordinary: String = ""): NoiseReviewResult =
            NoiseReviewPipeline.run(primary, raw, listOf(task), 0, { filtered = it; ordinary },
                { emptyList() }, { calls++; output })
        assertNull(run("没有广播线索", speech).match)
        assertEquals("denoise", run(unclear, speech, speech).path)
        assertEquals(0, calls)
        assertNull(run(unclear, "请爱三百八十号顾客").match)
        assertEquals(1, calls)
        val recovered = run(unclear, speech)
        assertEquals(3, calls)
        assertEquals("queue_pair", recovered.path)
        assertEquals(unclear, recovered.reviewedText)
        assertArrayEquals(shortArrayOf(0, 0), filtered)
        assertArrayEquals(shortArrayOf(23, 56), raw)
    }
}
