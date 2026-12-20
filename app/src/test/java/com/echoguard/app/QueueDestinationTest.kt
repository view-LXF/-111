package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class QueueDestinationTest {
    private val task = WatchTask("ticket", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
    private val call = "请A38号顾客取餐"

    private fun decide(primary: String, secondary: String = primary, target: String = task.keyword) =
        QueueComparison.decide(QueueObservation(primary, secondary, secondary, secondary,
            listOf(secondary), listOf(secondary), secondary, secondary), target, strict = true).decision

    @Test fun aBiasedTranscriptCannotSupplyThePrefixMissingFromThePrimary() {
        val primary = "请三十八号顾客取餐"
        val raw = QueueNumberMatcher.match(primary, task)!!
        val biased = QueueNumberMatcher.match("请爱三十八号顾客取餐", task)!!
        val selected = SpeechMatchPolicy.choose(raw, biased, primary)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, selected.level)
        assertEquals(primary, selected.matchedSnippet)
        assertNull(QueueDelivery.primary(selected))
        val tracker = SpeechEventTracker(strictQueue = { true })
        tracker.offer(selected, 16000)
        assertTrue(tracker.advance(17000, false, true).isEmpty())
    }

    @Test fun aWindowNameMustNotSupplyAnInferredLetterOrEarlyWake() {
        val primary = "请爱辅三十八号取餐服务窗口"
        val dialect = "请艾付三十八号取餐服务窗口"
        assertFalse(QueueGuard.corroboratesPrefix(primary, dialect, task.copy(keyword = "F38")))
        assertEquals(QueueDecision.MISS, decide(primary, dialect, target = "F38"))
        for (part in listOf("取餐", "取餐服", "取餐服务", "取餐服务窗")) {
            val match = QueueNumberMatcher.match("请A38号$part", task)!!
            assertFalse(part, QueueGuard.canWakeEarly(match))
        }
        assertTrue(QueueGuard.canWakeEarly(QueueNumberMatcher.match(call, task)!!))
    }

    @Test fun directedServiceNamesCanContainVerbsAndRepeatedMarkers() {
        for (text in listOf("请到A38号人工挂号窗口", "请到A38号自助取号窗口",
                "请到A38号报到窗口", "请到A38号号取餐", "请到 A38 号 去餐 窗口")) {
            assertEquals(text, QueueDecision.MISS, decide(text))
            assertTrue(text, QueueClues.extract(text).isEmpty())
        }
        for (text in listOf("请A38号去窗口取餐", "请A38号顾客去餐厅窗口", "请A38号到窗口")) {
            assertEquals(text, QueueDecision.AUTO, decide(text))
        }
        assertEquals(QueueDecision.REVIEW, decide("请A38号去看窗口"))
        assertEquals(QueueDecision.MISS, decide("请到A38号去看窗口"))
        assertFalse(QueueGuard.canWakeEarly(QueueNumberMatcher.match("请A38号去窗口", task)!!))
        assertEquals(QueueDecision.AUTO, decide("请38号去窗口取餐", target = "38"))
        assertEquals(QueueDecision.AUTO, decide("请38号前往柜台", target = "38"))
        assertFalse(QueueNumberMatcher.hasPlaceSuffix("好啊窗口"))
        assertTrue(QueueNumberMatcher.hasPlaceSuffix("好聚餐窗口"))
        assertTrue(QueueNumberMatcher.hasPlaceSuffix("号东窗口"))
    }

    @Test fun serviceCountersArePlacesEvenWhenTheirNamesBeginWithAnAction() {
        for (text in listOf("请到A38号取餐窗口", "前往艾三十八号取药窗口", "A38号取件柜",
            "请去A38号办理窗口", "请至A38号取餐口", "请到A38号 缴费 柜台",
            "请到 A38 号，办理窗口", "请到 A38 号，窗口办理", "请到 A38 号办理",
            "请到A38号领取餐品", "请到A38号抽血窗口", "请A38号取餐窗")) {
            assertEquals(text, QueueDecision.MISS, decide(text))
            assertEquals(text, QueueDecision.MISS, decide(text, call))
            assertEquals(text, QueueDecision.MISS, decide("没听清号顾客", text))
        }
        for (text in listOf("请A38号取餐", "轮到A38号取药", "请A38号顾客到A38号取餐窗口")) {
            assertEquals(text, QueueDecision.AUTO, decide(text))
        }
    }

    @Test fun aCorrectedPartialDoesNotRepeatTheCueOrLoseTheFinalAlert() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        val first = QueueNumberMatcher.match(call, task)!!
        tracker.offer(first, 16000)
        assertEquals(1, tracker.pollInstantWake(16000).size)
        tracker.reconcilePrimaryText("请A380号顾客")
        tracker.offer(first, 22400)
        assertTrue(tracker.pollInstantWake(22400).isEmpty())
        assertEquals(1, tracker.advance(23000, false, true).size)
    }

    @Test fun onlyTheCustomerIsCalledWhenBothTicketsAppear() {
        val text = "请 B28 号顾客到 A38 号办理"
        assertEquals(QueueDecision.MISS, decide(text))
        assertEquals(QueueDecision.AUTO, decide(text, target = "B28"))
        assertEquals(QueueDecision.REVIEW, decide("请到 A38 号"))
    }

    @Test fun aShortBusinessNameCanQualifyAWindowButNotOverrideACustomerRole() {
        for (text in listOf("请到A38号人工服务窗口", "A38号咨询柜台", "请爱三十八号聚餐窗口",
            "请到 A38 号，自助办理窗口")) {
            assertEquals(text, QueueDecision.MISS, decide(text))
            assertEquals(text, QueueDecision.MISS, decide(text, call))
            assertTrue(text, QueueClues.extract(text).isEmpty())
        }
        for (text in listOf("请A38号顾客到窗口取餐", "请A38号请到窗口取餐", "请A38号顾客到人工服务窗口",
            "请A38号顾客去窗口办理", "请A38号到柜台办理")) {
            assertEquals(text, QueueDecision.AUTO, decide(text))
        }
    }

    @Test fun anOrdinalBrokenByAnUnknownSyllableCannotSupplyAnAlphabeticPrefix() {
        val fixed = "请弟三七八号顾客取餐"
        val partial = "请第三期八号顾客取餐"
        val inputs = QueueObservation(partial, partial, "", "", emptyList(), emptyList(), fixed, fixed)
        assertEquals(QueueDecision.MISS, QueueComparison.decide(inputs, "D378", strict = true).decision)
        assertNull(QueueCallReview.choose(partial, fixed, fixed, listOf(task.copy(keyword = "D378")), 0))
        assertEquals(QueueDecision.AUTO, decide("请第三期八号顾客，另请A38号顾客取餐"))
    }

    @Test fun aPartialDestinationCannotWakeBeforeWindowIsDecoded() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        for (text in listOf("请到A38号", "请到A38号取餐", "请到A38号取餐窗", "请到A38号取餐窗口")) {
            tracker.reconcilePrimaryText(text)
            QueueNumberMatcher.match(text, task)?.let { tracker.offer(it, 16_000) }
            assertTrue(text, tracker.pollInstantWake(16_000).isEmpty())
        }
        assertTrue(tracker.advance(20_000, false, true).isEmpty())
    }

    @Test fun aServiceActionCanStillBeACounterUntilTheUtteranceEnds() {
        val tracker = SpeechEventTracker(strictQueue = { true })
        for (text in listOf("请A38号取餐", "请A38号取餐窗")) {
            tracker.offer(QueueNumberMatcher.match(text, task)!!, 16_000)
            assertTrue(text, tracker.pollInstantWake(16_000).isEmpty())
            assertTrue(text, tracker.advance(80_000, false).isEmpty())
        }
        tracker.reconcilePrimaryText("请A38号取餐窗口", true)
        assertTrue(tracker.advance(82_000, false, true).isEmpty())
        tracker.offer(QueueNumberMatcher.match("请A38号取餐", task)!!, 90_000)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, tracker.advance(94_000, false, true).single().match.level)
    }

    @Test fun constrainedDecodersCannotTurnACounterIntoACustomer() {
        val place = "请爱三十八号取餐窗口"
        assertNull(QueueCallReview.identifier(place))
        assertNull(QueueCallReview.choose("没听清号顾客", place, place, listOf(task), 0))
        assertEquals("A38", QueueCallReview.identifier("请爱三十八号取餐"))
    }

    @Test fun letterRecoveryDoesNotUseAPlaceAsCorroboratingEvidence() {
        val place = "请A38号取餐窗口"
        assertNull(QueuePrefixReview.parse(place))
        assertNull(QueuePrefixReview.choose("没听清号顾客", place, listOf(task), 0, { place }, null))
        val h = task.copy(keyword = "H71")
        assertFalse(QueueGuard.corroboratesPrefix("请爱去七十一号取餐窗口", "请艾吃七十一号顾客", h))
    }

    @Test fun turnTakingIsNotADirectionToAWindow() {
        for (text in listOf("轮到38号顾客取餐", "现在轮到三十八号顾客",
            "轮到 38 号 顾客取餐", "轮到 38 号，顾客取餐")) {
            assertEquals(text, QueueDecision.AUTO, decide(text, target = "38"))
        }
        for (text in listOf("请到38号窗口", "轮到38号窗口", "请到38号餐台")) {
            assertEquals(text, QueueDecision.MISS, decide(text, target = "38"))
        }
    }

    @Test fun anExplicitNextCustomerCannotBeReplacedByASecondaryReading() {
        for (text in listOf("下一位，B38号顾客取餐", "下一位，38号顾客取餐", "下一个比三十八号顾客",
            "现在A380号顾客取餐", "下一位：A37号取药")) {
            assertTrue(text, QueueGuard.conflict(text, task))
            assertEquals(text, QueueDecision.MISS, decide(text, call))
        }
        assertFalse(QueueGuard.conflict("下一位，没听清三十八号顾客", task))
        assertFalse(QueueGuard.conflict("现在去二号窗口", task))
        assertEquals(QueueDecision.AUTO, decide("下一位，B38号顾客和A38号顾客取餐"))
    }
}
