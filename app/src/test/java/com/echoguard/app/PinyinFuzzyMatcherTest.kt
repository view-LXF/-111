package com.echoguard.app

import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.PinyinFuzzyMatcher
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 口语谐音归一化与拼音编辑距离双层匹配器单元测试。
 */
class PinyinFuzzyMatcherTest {
    @Test fun shortNamesKeepTheirSurnameAndAllSyllables() {
        val name = WatchTask("name", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        for (speech in listOf("刚才见过他", "才见过", "我们去吃饭", "见过", "黄建国到前台"))
            assertNull(speech, PinyinFuzzyMatcher.matchBest(speech, listOf(name)))
        for (speech in listOf("请王见国到前台", "请王健果到前台", "王建国"))
            assertNotNull(speech, PinyinFuzzyMatcher.matchBest(speech, listOf(name)))
        val short = name.copy(keyword = "张三")
        assertNull(PinyinFuzzyMatcher.matchBest("今天上山", listOf(short)))
        assertNotNull(PinyinFuzzyMatcher.matchBest("请张山到前台", listOf(short)))
    }

    private val tasks = listOf(
        WatchTask(
            id = "t1",
            keyword = "A38",
            category = TaskCategory.QUEUE_NUMBER
        ),
        WatchTask(
            id = "t2",
            keyword = "南京南站",
            category = TaskCategory.STATION_GATE
        ),
        WatchTask(
            id = "t3",
            keyword = "F12",
            category = TaskCategory.QUEUE_NUMBER
        )
    )

    @Test
    fun `oral homophone for A38 triggers high confidence match`() {
        val eval = PinyinFuzzyMatcher.matchBest("请诶三十八号顾客到前台取餐", tasks)
        assertNotNull(eval)
        assertEquals("A38", eval!!.task.keyword)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, eval.level)
        assertTrue("期望高把握相似度 >= 0.90，实际=${eval.confidence}", eval.confidence >= 0.90f)
    }

    @Test
    fun `near homophone A30 triggers fuzzy suspect without interrupting music`() {
        val eval = PinyinFuzzyMatcher.matchBest("请诶三十号顾客取餐", tasks)
        assertNotNull(eval)
        assertEquals("A38", eval!!.task.keyword)
        assertEquals(MatchLevel.FUZZY_SUSPECT, eval.level)
        assertTrue("疑似近音相似度应落在 [0.65, 0.90)，实际=${eval.confidence}", eval.confidence in 0.65f..0.899f)
    }

    @Test
    fun `dialect accent on station name still matches reliably`() {
        // “南金南战”模拟平翘舌及前后鼻音口音误差
        val eval = PinyinFuzzyMatcher.matchBest("前方即将到达南金南战请准备下车", tasks)
        assertNotNull(eval)
        assertEquals("南京南站", eval!!.task.keyword)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, eval.level)
    }

    @Test
    fun `unrelated ambient speech does not false trigger`() {
        val eval = PinyinFuzzyMatcher.matchBest("今天中午食堂红烧肉味道还不错", tasks)
        assertNull("无关闲聊不应误触发任何监听词", eval)
    }

    @Test
    fun `vosk Chinese homophone ai for letter A still hits high confidence`() {
        // 中文离线 ASR 常将字母 A 识别为“爱/艾”(ai)，升级后应命中 HIGH_CONFIDENCE 而非漏判为近音
        val eval = PinyinFuzzyMatcher.matchBest("请爱三十八号顾客到前台取餐", tasks)
        assertNotNull(eval)
        assertEquals("A38", eval!!.task.keyword)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, eval.level)
        assertTrue("期望相似度 >= 0.90，实际=${eval.confidence}", eval.confidence >= 0.90f)

        val cnWords = PinyinFuzzyMatcher.numberToChineseWords("38")
        assertTrue("数字转中文词应覆盖口语‘三十八’与逐位‘三八’", cnWords.contains("三十八") && cnWords.contains("三八"))
    }

    @Test
    fun `multi syllable English letter F12 matches oral Chinese pronunciation`() {
        val eval = PinyinFuzzyMatcher.matchBest("请艾弗十二号顾客到窗口取餐", tasks)
        assertNotNull(eval)
        assertEquals("F12", eval!!.task.keyword)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, eval.level)
        assertTrue("双音节字母 F12 期望高把握命中，实际=${eval.confidence}", eval.confidence >= 0.90f)
    }

    @Test
    fun `southwest and southern dialect homophones match safely without breaking surname guards`() {
        // 川渝/南方鼻边音(n/l)与晓非合口(hu/fu)混同 + 数字夹心“林”与“取茶/拿餐”方言尾词
        val eval208 = PinyinFuzzyMatcher.matchBest(
            "请二林八号顾客到前台拿餐",
            listOf(WatchTask("d1", "208", TaskCategory.QUEUE_NUMBER, expiresAtMs = null))
        )
        assertNotNull(eval208)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, eval208!!.level)

        val evalF12 = PinyinFuzzyMatcher.matchBest("请艾胡十二号顾客到前台取茶", tasks)
        assertNotNull(evalF12)
        assertEquals("F12", evalF12!!.task.keyword)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, evalF12.level)

        val station = WatchTask("st", "湖州站", TaskCategory.STATION_GATE, expiresAtMs = null)
        val evalHuFu = PinyinFuzzyMatcher.matchBest("请到福州站检票口候车", listOf(station))
        assertNotNull(evalHuFu)
        assertTrue(evalHuFu!!.confidence >= 0.90f)

        // 姓氏“林先生”绝不能被数字夹心“林->零”裸替污染
        val evalLin = PinyinFuzzyMatcher.matchBest(
            "请林先生到前台",
            listOf(WatchTask("d2", "0", TaskCategory.QUEUE_NUMBER, expiresAtMs = null))
        )
        assertNull(evalLin)
    }

    @Test
    fun `extended dialect vowels rl and numeric sandwich dong guai work safely`() {
        // 撮口呼展唇化（橘->吉、全->前）与南方 r/l 混同（如->路）
        val station = WatchTask("st2", "橘子洲站", TaskCategory.STATION_GATE, expiresAtMs = null)
        val evalJu = PinyinFuzzyMatcher.matchBest("前方到达吉子洲站", listOf(station))
        assertNotNull(evalJu)
        assertTrue(evalJu!!.confidence >= 0.90f)

        val nameRl = WatchTask("nm_rl", "陈露", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        val evalRl = PinyinFuzzyMatcher.matchBest("请陈如到导诊台", listOf(nameRl))
        assertNotNull(evalRl)

        // 数字夹心 洞->零、拐->七 与医疗/粤语呼叫尾词，且不污染日常“山洞/拐弯”
        val q208 = WatchTask("q208", "208", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请二洞八号患者取药", listOf(q208))!!.level)
        val q378 = WatchTask("q378", "378", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请三拐八号顾客攞餐", listOf(q378))!!.level)
        assertNull(PinyinFuzzyMatcher.matchBest("前方山洞拐弯请减速", listOf(
            WatchTask("n0", "0", TaskCategory.QUEUE_NUMBER, expiresAtMs = null),
            WatchTask("n7", "7", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        )))
    }
}
