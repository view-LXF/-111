package com.echoguard.app

import com.echoguard.app.core.domain.DialectReviewPolicy
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import org.junit.Assert.*
import org.junit.Test

class DialectReviewPolicyTest {
    private val target = WatchTask("a", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)

    @Test fun independentRecognitionOnlyRequestsReview() {
        val result = DialectReviewPolicy.choose("听不清", "请A38号顾客取餐", listOf(target), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, result.level)
        assertTrue(result.confidence < target.highConfidenceThreshold)
    }

    @Test fun refusesConflictsLongerNumbersAndCasualDestinations() {
        for (primary in listOf("请B38号", "请A380号", "请二十四号")) {
            assertNull(primary, DialectReviewPolicy.choose(primary, "请A38号取餐", listOf(target), 0))
        }
        for (text in listOf("请A380号顾客取餐", "请B38号顾客取餐", "请A30号顾客取餐", "请到38号窗口")) {
            assertNull(text, DialectReviewPolicy.choose("听不清", text, listOf(target), 0))
        }
    }

    @Test fun ambiguousInactiveAndExpiredTasksCannotTrigger() {
        val second = target.copy(id = "b", keyword = "B38")
        assertNull(DialectReviewPolicy.choose("听不清", "三十八号顾客", listOf(target, second), 0))
        assertNull(DialectReviewPolicy.choose("听不清", "请A38号", listOf(target.copy(isActive = false)), 0))
        assertNull(DialectReviewPolicy.choose("听不清", "请A38号", listOf(target.copy(expiresAtMs = 1)), 2))
    }

    @Test fun namesRequireCloseMatchAndStillNeedConfirmation() {
        val name = WatchTask("n", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        assertNull(DialectReviewPolicy.choose("听不清", "刚才见过他", listOf(name), 0))
        assertEquals(MatchLevel.FUZZY_SUSPECT,
            DialectReviewPolicy.choose("听不清", "请王建国到前台", listOf(name), 0)!!.level)
    }

    @Test fun aSecondExplicitTargetCanBeReviewedWithoutRepeatingTheFirst() {
        val other = WatchTask("b", "B24", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        val both = listOf(target, other)
        val result = DialectReviewPolicy.choose("请A38号取餐", "请A38号和B24号顾客取餐", both, 0, setOf(target.id))!!
        assertEquals(other.id, result.task.id)
        assertEquals(MatchLevel.FUZZY_SUSPECT, result.level)
        assertNull(DialectReviewPolicy.choose("请A38号取餐", "请A38号和B25号顾客取餐", both, 0, setOf(target.id)))
    }

    @Test fun excludingAnAlreadyNotifiedTaskCannotDisambiguateOneNumberOrName() {
        val sameDigits = target.copy(id = "b", keyword = "B38")
        assertNull(DialectReviewPolicy.choose("请A38号取餐", "三十八号顾客取餐", listOf(target, sameDigits), 0, setOf(target.id)))
        val name1 = WatchTask("one", "王见国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        val name2 = name1.copy(id = "two", keyword = "王建国")
        assertNull(DialectReviewPolicy.choose("请王见国", "请王建国到前台", listOf(name1, name2), 0, setOf(name1.id)))
    }

    @Test fun distinctTextTasksCanBothBeRecognizedInTheSameSentence() {
        val first = WatchTask("one", "广播全程播报", TaskCategory.CUSTOM, expiresAtMs = null)
        val second = WatchTask("two", "坐飞机的时候", TaskCategory.CUSTOM, expiresAtMs = null)
        val result = DialectReviewPolicy.choose("广播全程播报", "据说有网友坐飞机的时候，广播全程播报。",
            listOf(first, second), 0, setOf(first.id))!!
        assertEquals(second.id, result.task.id)
    }

    @Test fun dialectSandwichedHomophonesAndCasualGuardsWorkTogether() {
        val t208 = WatchTask("q208", "208", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        val review = DialectReviewPolicy.choose("听不清", "请二林八号顾客到前台拿餐", listOf(t208), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, review.level)
        assertNull(DialectReviewPolicy.choose("听不清", "请林先生到前台", listOf(t208), 0))
        val reviewDong = DialectReviewPolicy.choose("听不清", "请二洞八号患者取药", listOf(t208), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, reviewDong.level)
        assertNull(DialectReviewPolicy.choose("听不清", "穿过山洞右转拐弯", listOf(t208), 0))

        // v2.6.0 新增排号语境同音与双字母部分前缀守卫
        val b58 = WatchTask("b58", "B58", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.FUZZY_SUSPECT, DialectReviewPolicy.choose("听不清", "请比武十八号顾客到前台取餐", listOf(b58), 0)!!.level)
        val k83 = WatchTask("k83", "K83", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.FUZZY_SUSPECT, DialectReviewPolicy.choose("听不清", "请凯把十三号顾客到前台聚餐", listOf(k83), 0)!!.level)
        val a56 = WatchTask("a56", "A56", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.FUZZY_SUSPECT, DialectReviewPolicy.choose("听不清", "请爱务实十六号顾客到前采取餐", listOf(a56), 0)!!.level)
        val c312 = WatchTask("c312", "C312", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.FUZZY_SUSPECT, DialectReviewPolicy.choose("听不清", "请西三百亿十二号顾客到前台取餐", listOf(c312), 0)!!.level)
        val e47 = WatchTask("e47", "E47", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.FUZZY_SUSPECT, DialectReviewPolicy.choose("听不清", "请一四十七号顾客到前台聚餐", listOf(e47), 0)!!.level)
        val mu = WatchTask("mu", "MU5101", TaskCategory.STATION_GATE, expiresAtMs = null)
        val muReview = DialectReviewPolicy.choose("乘坐爱慕油五一零一次航班的旅客请登机", "乘坐爱优五幺零幺次航班的旅客请登机", listOf(mu), 0)!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, muReview.level)
        assertNull(DialectReviewPolicy.choose("听不清", "请把五个餐盘端走", listOf(WatchTask("q85", "85", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)), 0))
    }
}
