package com.echoguard.app

import com.echoguard.app.core.domain.*
import com.echoguard.app.core.audio.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class StreamingRegressionTest {
    private val task = WatchTask("a38", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
    private fun match(text: String) = PinyinFuzzyMatcher.matchBest(text, listOf(task))

    @Test fun longerNumbersAndOtherPrefixesNeverTrigger() {
        for (text in listOf("请A380号取餐", "请A381号取餐", "请BA38号取餐",
            "请爱三百八十号取餐", "请B38号取餐", "请一百三十八号取餐")) {
            assertNull(text, match(text))
        }
    }
    @Test fun biasedDecoderCannotInventAConfidentQueueNumber() {
        val biased = match("请诶三十八号")!!
        assertNull(SpeechMatchPolicy.choose(null, biased, "今天吃什么"))
        val missing = match("三十八号")!!
        assertEquals(MatchLevel.FUZZY_SUSPECT, SpeechMatchPolicy.choose(missing, biased, "三十八号")!!.level)
        assertNull(SpeechMatchPolicy.choose(null, biased, "请A380号取餐"))
    }
    @Test fun completeOralIdentifiersMatchButMissingLettersNeedConfirmation() {
        assertEquals(MatchLevel.HIGH_CONFIDENCE, match("请 A 38 号取餐")!!.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, match("请诶三十八号取餐")!!.level)
        assertEquals(MatchLevel.FUZZY_SUSPECT, match("三十八号取餐")!!.level)
        assertEquals(MatchLevel.FUZZY_SUSPECT, match("请诶三十号取餐")!!.level)
    }
    @Test fun feedbackCanSwitchAnExactNumberToManualReview() {
        val manual = task.copy(manualReviewOnly = true)
        assertEquals(MatchLevel.FUZZY_SUSPECT, PinyinFuzzyMatcher.matchBest("请A38号取餐", listOf(manual))!!.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请A38号取餐", listOf(manual.copy(manualReviewOnly = false)))!!.level)
    }
    @Test fun gateNumbersRespectTheirFullIdentifier() {
        val gate = WatchTask("g", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请到十二比检票口", listOf(gate))!!.level)
        assertNull(PinyinFuzzyMatcher.matchBest("请到一百二十比检票口", listOf(gate)))
    }
    @Test fun ambiguousOrMalformedChineseUnitsDoNotCreateAnExactIdentifier() {
        for (text in listOf("三百八", "三一十", "一百三千", "一百零"))
            assertNull(text, QueueNumberMatcher.parseChineseNumber(text))
        assertEquals("308", QueueNumberMatcher.parseChineseNumber("三百零八"))
        assertEquals("380", QueueNumberMatcher.parseChineseNumber("三百八十"))
        assertEquals("380", QueueNumberMatcher.parseChineseNumber("三百八十十"))
        assertEquals("056", QueueNumberMatcher.parseChineseNumber("零五十六"))
        assertEquals("0038", QueueNumberMatcher.parseChineseNumber("零零三八"))
    }
    @Test fun leadingZeroStutteredUnitsContextWordsShortNamesAndGateChanges() {
        // 前导零排号（A056/A08）：兼容广播按数值念或按零念，且绝不误匹配 A560，也不允许把普通无前导零数字的 A56 当成 A056
        val a056 = WatchTask("z1", "A056", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请爱五十六号到前台", listOf(a056))!!.level)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请A零五十六号办理", listOf(a056))!!.level)
        assertNull(PinyinFuzzyMatcher.matchBest("请A五百六十号办理", listOf(a056)))
        assertNull(PinyinFuzzyMatcher.matchBest("请A三百八十号到B56号", listOf(a056)))
        assertNull(PinyinFuzzyMatcher.matchBest("请A380号到A560号", listOf(a056)))

        // Vosk 流式叠字“三百八十十”命中 A380 且不误触发 A38
        val a380 = WatchTask("z2", "A380", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请爱三百八十十号取餐", listOf(a380))!!.level)
        assertNull(PinyinFuzzyMatcher.matchBest("请爱三百八十十号取餐", listOf(task)))

        // 非排号语境词不得在直调 QueueNumberMatcher.match 中误唤醒
        val t2 = WatchTask("z3", "2", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        val t1 = WatchTask("z4", "1", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        assertNull(QueueNumberMatcher.match("请A99号顾客到二号窗口取餐", t2))
        assertNull(QueueNumberMatcher.match("请等一会儿", t1))

        // 双字母航班号
        val flight = WatchTask("z5", "MU5101", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest("请艾姆优五幺零幺次航班登机", listOf(flight))!!.level)

        // 短词姓名不因偶发单字同音或日常短语误报（但保留近音口音纠错如“王见国”/“王健果”仍可提示）
        val nameTask = WatchTask("z6", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        assertNull(PinyinFuzzyMatcher.matchBest("刚才见过他", listOf(nameTask)))
        assertNull(PinyinFuzzyMatcher.matchBest("我们去吃饭", listOf(nameTask)))
        assertNotNull(PinyinFuzzyMatcher.matchBest("请王见国到前台", listOf(nameTask)))

        // 广播动态变更感知接力（赛题 2 核心场景）
        val trainTask = WatchTask("z7", "G7012", TaskCategory.STATION_GATE, expiresAtMs = null)
        val change = BroadcastChangeDetector.detect("乘坐G7012次列车的旅客请注意检票口变更至8A检票口", trainTask, listOf(trainTask))
        assertNotNull(change)
        assertEquals("8A检票口", change!!.keyword)
        val spokenChange = BroadcastChangeDetector.detect("G7012次列车检票口改到十二比检票口", trainTask, listOf(trainTask))
        assertNotNull(spokenChange)
        assertEquals("12B检票口", spokenChange!!.keyword)
    }
    @Test fun fuzzyPartialUpgradesAndCollectsTheSentenceTail() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请诶三十号")!!, 25600)
        assertTrue(tracker.advance(25600, true).isEmpty())
        tracker.offer(match("请诶三十八号到二号窗口")!!, 30400)
        assertTrue(tracker.advance(40000, true).isEmpty())
        assertTrue(tracker.advance(48000, false).isEmpty())
        val done = tracker.advance(52800, false).single()
        assertEquals(MatchLevel.HIGH_CONFIDENCE, done.match.level)
        assertTrue("must include audio after the keyword", done.endSample > 30400)
        assertEquals("请诶三十八号到二号窗口", done.match.matchedSnippet)
    }
    @Test fun cooldownNeverPreventsAnUpgrade() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请诶三十号")!!, 16000)
        assertEquals(MatchLevel.FUZZY_SUSPECT, tracker.advance(16000, false, true).single().match.level)
        tracker.offer(match("请诶三十八号")!!, 20000)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, tracker.advance(20000, false, true).single().match.level)
        tracker.offer(match("请诶三十八号")!!, 24000)
        assertTrue(tracker.advance(24000, false, true).isEmpty())
    }
    @Test fun aRevisedPartialRetractsOrDowngradesAnEarlierNumber() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请A38")!!, 16000)
        tracker.reconcilePrimaryText("请A380号", true)
        assertTrue(tracker.advance(24000, false, true).isEmpty())
        tracker.offer(match("请A38")!!, 32000)
        tracker.reconcilePrimaryText("请B38号", true)
        assertTrue(tracker.advance(40000, false, true).isEmpty())
        tracker.offer(match("请A38")!!, 48000)
        tracker.reconcilePrimaryText("请三十八号", true)
        assertEquals(MatchLevel.FUZZY_SUSPECT, tracker.advance(56000, false, true).single().match.level)
        tracker.offer(match("请A38")!!, 64000)
        tracker.reconcilePrimaryText("请A38到二号窗口", true)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, tracker.advance(72000, false, true).single().match.level)
    }
    @Test fun finalTranscriptWithoutTheTargetCancelsPendingAlertsOnly() {
        for (finalText in listOf("请稍候", " ", "请")) {
            val tracker = SpeechEventTracker()
            val name = WatchTask("wang", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
            tracker.offer(match("请A38")!!, 16000)
            tracker.offer(PinyinFuzzyMatcher.matchBest("请王建国", listOf(name))!!, 16000)
            tracker.reconcilePrimaryText("请", false)
            assertNotNull(tracker.peekPendingKeyword())
            tracker.reconcilePrimaryText(finalText, true)
            assertTrue(finalText, tracker.advance(20000, false, true).isEmpty())
            assertFalse(tracker.takeUtteranceNotificationState())
            assertTrue(tracker.claimSupplementary(task.id, 20000))
        }
        val tracker = SpeechEventTracker()
        tracker.offer(match("请A38号取餐")!!, 16000)
        assertEquals(1, tracker.pollInstantWake(16000).size)
        tracker.reconcilePrimaryText("", true)
        assertTrue(tracker.advance(20000, false, true).isEmpty())
        assertEquals(setOf(task.id), tracker.takeUtteranceNotificationTaskIds())
    }
    @Test fun boundedWaitFinishesEvenWithContinuousBackgroundNoise() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请诶三十八号")!!, 16000)
        val event = tracker.advance(80000, true).single()
        assertTrue(event.reachedTimeLimit)
        assertEquals(80000L, event.endSample)
    }
    @Test fun rangeReadDoesNotSubstituteTheCurrentTail() {
        val ring = CircularAudioBuffer(10, 1)
        ring.write(ShortArray(8) { it.toShort() })
        val end = ring.samplePosition()
        ring.write(ShortArray(5) { (it + 8).toShort() })
        assertArrayEquals(shortArrayOf(3,4,5,6,7), ring.readRange(0, end))
        assertArrayEquals(shortArrayOf(10,11,12), ring.readRange(10, 13))
    }
    @Test fun stationaryNoiseCanBeLearnedAndEmptyInputIsSafe() {
        val gate = TwoStageVadGate()
        assertFalse(gate.evaluate(shortArrayOf()).shouldWakeAiEngine)
        val random = Random(7)
        repeat(300) { frame ->
            val noise = ShortArray(1600) { random.nextInt(-1200, 1201).toShort() }
            gate.evaluate(noise, nowMs = (frame + 1) * 100L)
        }
        assertEquals("stationary noise should not keep recognition permanently awake", true, gate.sleepRatioPercent > 70)
    }

    @Test fun nameFalsePositiveRetractsWhenRevisedToAnotherName() {
        val wang = WatchTask("wang", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        // 1. 偏置解码器在主识别器说出“黄建国”时不得强行制造高置信误报
        val biasedOnly = PinyinFuzzyMatcher.matchAll("王建国", listOf(wang))
        assertTrue(SpeechMatchPolicy.chooseAll(emptyList(), biasedOnly, "请黄建国到前台").isEmpty())

        // 2. 流式中间帧一度误判“王建国”，终句修正为“请黄建国到前台”后应完全撤回，0 提醒输出
        val tracker = SpeechEventTracker()
        tracker.offer(biasedOnly.first(), 16000)
        tracker.reconcilePrimaryText("请黄建国到前台", true)
        assertTrue(tracker.advance(24000, energetic = false, isFinal = true).isEmpty())
    }

    @Test fun multipleTasksInSingleUtteranceAreOrderIndependentAndComplete() {
        val a38 = WatchTask("t1", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        val b24 = WatchTask("t2", "B24", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        val sentence = "请A38号和B24号顾客到前台取餐"
        val order1 = PinyinFuzzyMatcher.matchAll(sentence, listOf(a38, b24))
        val order2 = PinyinFuzzyMatcher.matchAll(sentence, listOf(b24, a38))
        assertEquals(listOf("A38", "B24"), order1.map { it.task.keyword })
        assertEquals(listOf("A38", "B24"), order2.map { it.task.keyword })

        val tracker = SpeechEventTracker()
        order1.forEach { tracker.offer(it, 16000) }
        val completed = tracker.advance(24000, energetic = false, isFinal = true)
        assertEquals(setOf("A38", "B24"), completed.map { it.match.task.keyword }.toSet())
    }

    @Test fun postposedRumorAndNegationNeverSuggestGateChange() {
        val gate = WatchTask("g12b", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = null)
        val g7012 = WatchTask("t7012", "G7012", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertNull(BroadcastChangeDetector.detect("12B改到8A的消息不属实", gate, listOf(gate)))
        assertNull(BroadcastChangeDetector.detect("12B检票口改到8A检票口，请勿相信", gate, listOf(gate)))
        assertNull(BroadcastChangeDetector.detect("网传G7012次列车检票口改到8A检票口", g7012, listOf(g7012)))
        assertEquals("8A检票口", BroadcastChangeDetector.detect("12B改到8A，请尽快候车", gate, listOf(gate))?.keyword)
    }

    @Test fun contextualHomophonesMatchAndCasualPhrasesNeverFalseAlert() {
        val cases = listOf(
            "B26" to "请必二十六号顾客到前采取餐",
            "C09" to "请西陵九号顾客到前采取餐",
            "D12" to "请的十二号顾客到前采取餐",
            "A208" to "情爱二百淋巴好顾客到前采取餐",
            "8056" to "请把零五六号顾客到前采取餐",
            "82" to "请吧十二号顾客到前采取餐",
            "G64" to "请及六十四十四号顾客到前采取餐",
            "F07" to "请爱茯苓七号顾客到前采取餐",
            "A209" to "请爱二百零九九号顾客到前采取餐"
        )
        for ((kw, transcript) in cases) {
            val t = WatchTask("h_$kw", kw, TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
            assertEquals("Failed homophone case $kw -> $transcript", MatchLevel.HIGH_CONFIDENCE, PinyinFuzzyMatcher.matchBest(transcript, listOf(t))?.level)
        }
        // 第三十八号（B38 常见混淆）不得越权变成 D38 高置信
        assertNull(PinyinFuzzyMatcher.matchBest("请第三十八号顾客到前采取餐", listOf(WatchTask("d38", "D38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)))?.takeIf { it.level == MatchLevel.HIGH_CONFIDENCE })

        // 严格防过拟合日常口语反例（全部必须为 null）
        val traps = listOf(
            "80" to "请把零钱和雨伞收好",
            "8" to "请把零钱和雨伞收好",
            "85" to "请把五个餐盘端走",
            "5" to "请把五个餐盘端走",
            "82" to "我们走吧十二点吃饭",
            "12" to "我们走吧十二点吃饭",
            "D12" to "我的十二个同学到了",
            "12" to "我的十二个同学到了",
            "C09" to "欢迎来到西陵峡风景区",
            "08" to "体检显示淋巴结正常",
            "208" to "体检显示淋巴结正常",
            "B26" to "他必二十六岁才毕业",
            "26" to "他必二十六岁才毕业"
        )
        for ((kw, phrase) in traps) {
            val t = WatchTask("trap_$kw", kw, TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
            assertNull("Overfit false positive for $kw on '$phrase'", QueueNumberMatcher.match(phrase, t))
        }

        // 广播同音换道与谣言拦截对齐
        val train = WatchTask("tg", "G7012", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertEquals("8A检票口", BroadcastChangeDetector.detect("乘坐及欺凌一二次列车的旅客请注意检票口变更去把爱检票口", train, listOf(train))?.keyword)
        val g12b = WatchTask("tg2", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertNull(BroadcastChangeDetector.detect("关于十二比检票口改道吧爱检票口的消息不属实，请仍在原检票口候车", g12b, listOf(g12b)))
    }

    @Test fun adaptivePreRollTrimsLeadingSilenceWhileKeepingUtteranceHead() {
        val tracker = SpeechEventTracker()
        // 前 4 秒仅环境底噪未唤醒，第 4.1 秒起检测到有效语音
        for (end in 1600L..64000L step 1600L) {
            tracker.advance(end, energetic = false, isFinal = false)
        }
        tracker.advance(65600L, energetic = true, isFinal = false)
        tracker.advance(67200L, energetic = true, isFinal = false)
        tracker.offer(match("请诶三十八号")!!, 80000L)
        val done = tracker.advance(89600L, energetic = false, isFinal = true).single()
        // 自适应起点应接近 65600 - 4000 = 61600，裁剪掉 4 秒前的大量死等，同时保留句首前 250ms
        assertTrue("Expected adaptive start >= 60000 but was ${done.startSample}", done.startSample in 60000L..62000L)
    }

    @Test fun farFieldBoosterAmplifiesWeakVoiceWithoutBoostingStationaryNoise() {
        val booster = FarFieldAudioBooster()
        val silent = ShortArray(800)
        booster.processInPlace(silent)
        assertTrue("Silence must remain all zero", silent.all { it.toInt() == 0 })

        // 25 帧微弱平稳底噪（振幅 ~70，约 -56 dBFS）应维持约 1.0x 不放大
        val rng = Random(19)
        repeat(25) {
            val noiseFrame = ShortArray(800) { rng.nextInt(-70, 71).toShort() }
            booster.processInPlace(noiseFrame)
        }
        assertTrue("Stationary noise gain should stay <= 1.05x, got ${booster.lastAppliedGain}", booster.lastAppliedGain <= 1.05f)

        // 突发 3 帧模拟 4~5 米远场弱人声（振幅仅 500，约 -39 dBFS）应快速拉升至 >= 4.0x 且不削波
        var boostedPeak = 0
        repeat(3) {
            val weakVoice = ShortArray(800) { i ->
                (500.0 * kotlin.math.sin(2.0 * kotlin.math.PI * 520.0 * i / 16_000.0)).toInt().toShort()
            }
            booster.processInPlace(weakVoice)
            boostedPeak = maxOf(boostedPeak, weakVoice.maxOf { kotlin.math.abs(it.toInt()) })
        }
        assertTrue("Expected boosted gain >= 4.0x, got ${booster.lastAppliedGain}", booster.lastAppliedGain >= 4.0f)
        assertTrue("Expected weak voice peak >= 2000 without clipping, got $boostedPeak", boostedPeak in 2000..31000)
    }

    @Test fun instantWakeFiresImmediatelyOnBoundedNumberAndWaitsOrRetractsAmbiguousPrefix() {
        val tracker = SpeechEventTracker()
        // 已带“号”尾缀边界封口的高置信命中：0ms 附加等待即触发瞬时先导唤醒
        tracker.offer(match("请A38号")!!, 16000L)
        val immediate = tracker.pollInstantWake(16000L)
        assertEquals(1, immediate.size)
        assertEquals("A38", immediate.first().task.keyword)
        // 同一事件不得重复触发第二次瞬时唤醒
        assertTrue(tracker.pollInstantWake(16800L).isEmpty())

        // 未封口裸号或姓名在修正窗口期内若被终句修正撤回，不得误发先导音
        val wang = WatchTask("wang2", "王建国", TaskCategory.PERSONAL_NAME, expiresAtMs = null)
        val tracker2 = SpeechEventTracker()
        tracker2.offer(PinyinFuzzyMatcher.matchAll("王建国", listOf(wang)).first(), 16000L)
        assertTrue("Names wait for a completed event", tracker2.pollInstantWake(24000L).isEmpty())
        tracker2.reconcilePrimaryText("请黄建国到前台", true)
        assertTrue(tracker2.pollInstantWake(24000L).isEmpty())
    }

    @Test fun bareNumberCannotWakeBeforeALaterDigitRevision() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请A38")!!, 16000L)
        assertTrue(tracker.pollInstantWake(20000L).isEmpty())
        assertTrue(tracker.pollInstantWake(40000L).isEmpty())
        tracker.reconcilePrimaryText("请A380号", true)
        assertTrue(tracker.advance(40800L, false, true).isEmpty())
    }

    @Test fun boundaryWordsMustFollowTheMatchedIdentifier() {
        assertTrue(QueueNumberMatcher.hasClosedTargetBoundary("请爱三十八好顾客", task))
        for (text in listOf("请到前台等候A38", "请A38和B24号")) {
            val tracker = SpeechEventTracker()
            tracker.offer(match(text)!!, 16000L)
            assertTrue("Unrelated boundary in $text", tracker.pollInstantWake(24000L).isEmpty())
        }
        val tracker = SpeechEventTracker()
        tracker.offer(match("请A38号")!!, 16000L)
        assertEquals(1, tracker.pollInstantWake(16000L).size)
    }

    @Test fun gateLetterSuffixMustBeCompleteBeforeEarlyWake() {
        val gate = WatchTask("gate", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = null)
        assertFalse(QueueNumberMatcher.hasClosedTargetBoundary("12B", gate))
        assertTrue(QueueNumberMatcher.hasClosedTargetBoundary("12B检票口", gate))
        assertTrue(QueueNumberMatcher.hasClosedTargetBoundary("十二比检票口", gate))
        assertFalse(QueueNumberMatcher.hasClosedTargetBoundary("12检票口", gate))
        assertFalse(QueueNumberMatcher.hasClosedTargetBoundary("12B和8A检票口", gate))
    }

    @Test fun bareNumericDestinationPartialNeverProducesACue() {
        for (keyword in listOf("2", "8")) {
            val target = WatchTask("dest_$keyword", keyword, TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
            for (text in listOf("到${keyword}号", "到${keyword}号窗", "到${keyword}号窗口", "到${keyword}号餐台")) {
                val tracker = SpeechEventTracker()
                QueueNumberMatcher.match(text, target)?.let { tracker.offer(it, 16000L) }
                assertTrue("Destination partial interrupted: $text", tracker.pollInstantWake(24000L).isEmpty())
            }
            assertTrue(QueueNumberMatcher.hasClosedTargetBoundary("请${keyword}号顾客取餐", target))
        }
    }

    @Test fun measurementsAndDiscountNumbersAreNotQueueIdentifiers() {
        val cases = listOf("26" to "今天气温二十六度", "18" to "室温十八摄氏度",
            "82" to "这件衣服现在打八二折", "82" to "这件衣服现在打八二着",
            "60" to "音量为六十分贝", "500" to "请加五百毫升水",
            "50" to "完成百分之五十", "20" to "用二十瓦充电器",
            "82" to "这件衣服现在的八二着", "75" to "商品优惠七五着",
            "9" to "请到九号贪财领取餐具")
        for ((keyword, text) in cases) {
            val task = WatchTask("metric_$keyword", keyword, TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
            assertNull("Measurement matched: $text", QueueNumberMatcher.match(text, task))
            assertEquals(MatchLevel.HIGH_CONFIDENCE, QueueNumberMatcher.match("请${keyword}号顾客取餐", task)?.level)
        }
    }

    @Test fun frontEndUnityGainPreservesOrdinarySpeechWaveform() {
        val booster = FarFieldAudioBooster()
        val pcm = ShortArray(800) { i -> (20000 * kotlin.math.sin(2 * kotlin.math.PI * 520 * i / 16000)).toInt().toShort() }
        val original = pcm.copyOf()
        assertEquals(1f, booster.processInPlace(pcm), 0f)
        assertArrayEquals(original, pcm)
    }

    @Test fun frontEndHeadroomLimitingPreservesWeakPeaksAndBoundsOverload() {
        val output = FarFieldAudioBooster.boostWindow(shortArrayOf(1000,-1000,0,32767,-32768),8.5f)
        assertArrayEquals(shortArrayOf(8500,-8500,0),output.copyOfRange(0,3))
        assertTrue(output[3]>28000 && output[4]<-28000)
    }

    @Test fun retractedTentativeMatchesDoNotSuppressEndpointReview() {
        val tracker = SpeechEventTracker()
        tracker.offer(match("请A38")!!,16000L)
        tracker.reconcilePrimaryText("请A380号",true)
        assertTrue(tracker.advance(24000L,false,true).isEmpty())
        assertFalse(tracker.takeUtteranceNotificationState())
        tracker.offer(match("请A38号")!!,32000L)
        assertEquals(1,tracker.pollInstantWake(32000L).size)
        tracker.reconcilePrimaryText("请A380号",true)
        assertTrue(tracker.advance(40000L,false,true).isEmpty())
        assertTrue(tracker.takeUtteranceNotificationState())
        assertFalse(tracker.takeUtteranceNotificationState())
        tracker.offer(match("请A38号")!!,50000L)
        tracker.advance(56000L,false,true)
        assertTrue(tracker.takeUtteranceNotificationState())
        tracker.reset()
        assertFalse(tracker.takeUtteranceNotificationState())
    }

    @Test fun supplementaryAlertsUsePerTaskCooldownAndPreserveStrongUpgrades() {
        val tracker = SpeechEventTracker()
        val b24 = WatchTask("b24", "B24", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
        tracker.offer(match("请A38号取餐")!!, 16000L)
        tracker.advance(24000L, energetic = false, isFinal = true)
        assertEquals(setOf(task.id), tracker.takeUtteranceNotificationTaskIds())
        assertFalse(tracker.claimSupplementary(task.id, 26000L))
        assertTrue(tracker.claimSupplementary(b24.id, 26000L))
        assertFalse(tracker.claimSupplementary(b24.id, 28000L))
        val strong = PinyinFuzzyMatcher.matchBest("请B24号取餐", listOf(b24))!!
        tracker.offer(strong, 30000L)
        assertEquals(MatchLevel.HIGH_CONFIDENCE, tracker.advance(32000L, false, true).single().match.level)
        assertFalse(tracker.claimSupplementary(b24.id, 30000L))
        assertTrue(tracker.claimSupplementary(b24.id, 128001L))
    }
}
