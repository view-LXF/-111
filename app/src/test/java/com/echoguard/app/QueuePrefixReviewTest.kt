package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class QueuePrefixReviewTest {
    private fun ticket(code: String) = WatchTask(code, code, TaskCategory.QUEUE_NUMBER, 0L, null)
    private val b = ticket("B46")
    private val original = "请第四十六号顾客到前台"
    private val auxiliary = "请比四十六号顾客到前台"
    private val fixed = "请必四六号顾客到前台"

    @Test fun ordinalAloneIsNotALetter() {
        assertNull(QueuePrefixReview.parse(original)!!.code)
        val tasks = listOf(ticket("D46"))
        assertNull(QueuePrefixReview.choose(original, original, tasks, 0, { "请弟四六号顾客到前台" }, { original }))
        assertNull(QueuePrefixReview.choose(original, original, tasks, 0, { "请弟四六号顾客到前台" }, null))
    }

    @Test fun requireUnconstrainedAndBothConstrainedViews() {
        val result = QueuePrefixReview.choose(original, auxiliary, listOf(b), 0, { fixed }) { error("not needed") }!!
        assertSame(b, result.task)
        assertEquals(auxiliary, result.matchedSnippet)
        assertEquals(MatchLevel.FUZZY_SUSPECT, result.level)
        assertTrue(result.confidence <= .75f)
        assertNull(QueuePrefixReview.choose(original, auxiliary, listOf(b), 0, { if (it) "" else fixed }, null))
        assertNull(QueuePrefixReview.choose(original, "请四六号顾客取餐", listOf(b), 0, { fixed }, null))
    }

    @Test fun anotherSpokenNumberOrRoleBlocksTheFallback() {
        for (text in listOf("请A46号顾客取餐", "请第四十七号顾客取餐", "请B460号顾客取餐",
            "请到B46号窗口咨询","请46号顾客取餐")) {
            assertNull(text, QueuePrefixReview.choose(text, auxiliary, listOf(b), 0, { fixed }, null))
        }
        for (text in listOf("请B46号窗口咨询", "请B46号顾客到3号窗口", "噪音B46", "请B46号",
            "请[unk]四六号顾客取餐", "请B4号顾客取餐")) assertNull(text, QueuePrefixReview.parse(text))
    }

    @Test fun repeatedWordsAndSimilarTicketsDoNotInventEvidence() {
        val competing = ticket("H46")
        for (targets in listOf(listOf(b, competing), listOf(b, ticket("46")),
            listOf(b.copy(isActive = false)), listOf(b.copy(expiresAtMs = 0L)),
            listOf(b.copy(fuzzyAlertThreshold = .80f)), listOf(b.copy(category = TaskCategory.CUSTOM)))) {
            assertNull(QueuePrefixReview.choose(original, auxiliary, targets, 1, { fixed }, null))
        }
        assertSame(b, QueuePrefixReview.choose(original, auxiliary, listOf(b, competing.copy(isActive=false)), 0,
            { fixed }, null)!!.task)
    }

    @Test fun multisyllabicLetterUsesAnUnambiguousPronunciation() {
        val h = ticket("H46")
        val phrase = "请爱吃四十六号顾客取餐"
        assertEquals("H46", QueuePrefixReview.parse(phrase)?.code)
        assertNotNull(QueuePrefixReview.choose(phrase, phrase, listOf(h), 0, { "请艾取四六号顾客取餐" }, null))
        assertNull(QueuePrefixReview.choose(phrase, phrase, listOf(b), 0, { fixed }, null))
    }

    @Test fun callbacksAreSharedAndThePreviousPolicyIsReproducible() {
        var raw = 0
        var clean = 0
        var slow = 0
        val input = NoiseReviewPipeline.Inputs({ "" }, { emptyList() }, { emptyList() },
            { if (it) clean++ else raw++; fixed }, { slow++; auxiliary })
        val assisted = NoiseReviewPipeline.decide(original, listOf(b), 0, true, original, input, true)
        assertEquals("queue_prefix", assisted.path)
        assertEquals(1, raw)
        assertEquals(1, clean)
        assertEquals(1, slow)
        val before = NoiseReviewPipeline.decide(original, listOf(b), 0, true, original, input)
        assertNull(before.match)
        assertEquals(1, slow)
    }
}
