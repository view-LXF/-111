package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class QueueDeliveryTest {
    private fun task(keyword: String) =
        WatchTask(keyword, keyword, TaskCategory.QUEUE_NUMBER, createdAtMs = 0, expiresAtMs = null)
    private fun decide(target: String, text: String) =
        QueueNumberMatcher.match(text, task(target))?.let(QueueDelivery::primary)
    private fun views(text: String) = QueueObservation(text, text, text, text, listOf(text), listOf(text), text, text)

    @Test fun placeAfterARepeatedMarkerIsStillAPlace() {
        for (text in listOf("请到L63号号窗口排队付款", "请到艾尔六三号号窗口排队付款。",
            "到L63号 号 柜台付款", "请到L63号好诊室办理", "L63号号号出口见")) {
            assertTrue(text, QueueDelivery.repeatedLocation(text, task("L63")))
            assertNull(text, decide("L63", text))
            assertEquals(text, QueueDecision.MISS, QueueComparison.decide(views(text), "L63", true).decision)
            assertNull(text, DialectReviewPolicy.choose("", text, listOf(task("L63")), 0, strictQueue = true))
        }
    }

    @Test fun customerAndDestinationRemainSeparateIncludingSameNumber() {
        val call = "请A38号顾客到L63号号窗口办理"
        assertFalse(QueueDelivery.repeatedLocation(call, task("A38")))
        assertEquals(MatchLevel.HIGH_CONFIDENCE, decide("A38", call)?.level)
        assertNull(decide("L63", call))
        val repeated = "请L63号顾客到L63号号窗口领取"
        assertEquals(MatchLevel.HIGH_CONFIDENCE, decide("L63", repeated)?.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, decide("L63", "请L63号号顾客取餐")?.level)
        assertFalse(QueueDelivery.repeatedLocation("请到12号号窗口", task("12").copy(category = TaskCategory.STATION_GATE)))
    }

    @Test fun homophonicDAndBareArrivalRequireReviewButExplicitCallsMayWake() {
        for ((target,text) in listOf("D76" to "请的七十六号请来领取餐品",
            "D542" to "的五四二好顾客请在前台林区", "A406" to "情爱四零六到前排那才")) {
            assertEquals(text, MatchLevel.FUZZY_SUSPECT, decide(target, text)?.level)
            val m = QueueNumberMatcher.match(text, task(target))!!
            val t = SpeechEventTracker(strictQueue = { true })
            t.offer(m,8000)
            assertTrue(t.pollInstantWake(8000).isEmpty())
            assertEquals(MatchLevel.FUZZY_SUSPECT,t.advance(8200,false,true).single().match.level)
            assertEquals("ambiguous",QueueComparison.decide(views(text), target, true).path)
        }
        assertEquals(MatchLevel.HIGH_CONFIDENCE,decide("D76", "请D76号顾客领取")?.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE,decide("A406", "请A406号到前台")?.level)
    }

    @Test fun anUnexplainedSuffixOrDestinationLeadCannotAuthorizeAnAutomaticCall() {
        for (text in listOf("挺比九三号称后并去查呀", "B93号咨询处", "请到B93号", "请去比九三号。",
            "比九三号洗脑洗餐具那看", "B93号有问题")) {
            val result = QueueComparison.decide(views(text), "B93", true)
            assertEquals(text, QueueDecision.REVIEW, result.decision)
            assertEquals(text, MatchLevel.FUZZY_SUSPECT, decide("B93", text)?.level)
        }
    }

    @Test fun strictCallEvidenceIsLocalToTheRightNumber() {
        val text = "B93号未知地点，A38号顾客请取餐"
        assertEquals(MatchLevel.FUZZY_SUSPECT, decide("B93", text)?.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, decide("A38", text)?.level)
        for (call in listOf("请B93号", "B93号。", "请B93号领取餐品", "B93号，顾客请取餐",
            "请比九三号号顾客到三号窗口", "请B93号到材料处", "B93号请到二号窗口")) {
            assertEquals(call, MatchLevel.HIGH_CONFIDENCE, decide("B93", call)?.level)
        }
    }

    @Test fun streamCanReconsiderUnknownTailWithoutAnEarlyWake() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        val task = task("B93")
        tracker.offer(QueueNumberMatcher.match("请B93号", task)!!, 16000)
        tracker.reconcilePrimaryText("请B93号咨询处", true)
        assertTrue(tracker.pollInstantWake(19000).isEmpty())
        assertEquals(MatchLevel.FUZZY_SUSPECT, tracker.advance(20000, false, true).single().match.level)
    }

    @Test fun aNewPlaceHypothesisWithdrawsPendingEvent() {
        val t = SpeechEventTracker(strictQueue = { true })
        t.offer(QueueNumberMatcher.match("请到L63号",task("L63"))!!,1500L)
        assertTrue(t.pollInstantWake(1500L).isEmpty())
        t.reconcilePrimaryText("请到L63号号窗口",true)
        assertTrue(t.advance(2000L,false,true).isEmpty())
    }

    @Test fun doNotNotifyAboutTentativeReviewBeforeRoleIsKnown() {
        val t = SpeechEventTracker(strictQueue = { true })
        val match = QueueNumberMatcher.match("请的七十六号顾客请取餐", task("D76"))!!
        t.offer(match.copy(matchedSnippet="请的七十六号"), 10_000)
        assertNotNull(t.peekPendingKeyword())
        assertTrue(t.advance(90_000, false).isEmpty())
        t.reconcilePrimaryText("请的七十六号号窗口", true)
        assertTrue(t.advance(96_000,false,true).isEmpty())
    }

    @Test fun aDifferentCompleteCallSkipsEveryExpensiveDecoder() {
        val tasks = listOf(task("A38"),task("D17"))
        fun forbidden(): Nothing = error("blocked call reached a decoder")
        val result = NoiseReviewPipeline.run("请B38号顾客取餐",ShortArray(16_000),tasks,0,
            { forbidden() },{ forbidden() },{ forbidden() },strictQueue = true,
            dialectText = "请A38号领取",retryDecoder = { forbidden() })
        assertNull(result.match)
        assertEquals("contradiction",result.path)
        assertFalse(QueueDelivery.skipNoise("请B38号顾客取餐",tasks+task("B38"),0,false))
        assertFalse(QueueDelivery.skipNoise("请B38号顾客取餐",tasks,0,true))
        assertFalse(QueueDelivery.skipNoise("请B38号顾客取餐",tasks+task("MU5101"),0,false))
        assertFalse(QueueDelivery.skipNoise("",tasks,0,false))
        assertFalse(QueueDelivery.skipNoise("请B38号和A38号顾客取餐",tasks,0,false))
        assertTrue(QueueDelivery.skipNoise("请B38号顾客取餐",tasks+task("B38").copy(isActive=false),0,false))
    }
}
