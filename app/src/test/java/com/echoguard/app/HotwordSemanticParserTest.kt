package com.echoguard.app

import com.echoguard.app.core.domain.HotwordSemanticParser
import com.echoguard.app.core.domain.TaskCategory
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧离线 OCR 票据文本语义提取器单元测试。
 */
class HotwordSemanticParserTest {

    @Test
    fun `parses milk tea receipt queue code`() {
        val ocr = """
            喜茶 HEYTEA 取茶凭证
            取餐码: A38
            商品: 多肉葡萄 x1
            门店: 大学城商业街店
        """.trimIndent()

        val candidates = HotwordSemanticParser.parse(ocr)
        assertTrue(candidates.any { it.keyword == "A38" && it.category == TaskCategory.QUEUE_NUMBER })
    }

    @Test
    fun `parses high speed railway station and gate`() {
        val ocr = """
            中国铁路电子客票
            G7012 上海站 -> 南京南站
            检票口: 12B
            座位: 05车12F
        """.trimIndent()

        val candidates = HotwordSemanticParser.parse(ocr)
        assertTrue(candidates.any { it.keyword == "南京南站" && it.category == TaskCategory.STATION_GATE })
        assertTrue(candidates.any { it.keyword == "12B检票口" && it.category == TaskCategory.STATION_GATE })
    }

    @Test
    fun `parses hospital queue number`() {
        val ocr = """
            校医院门诊排队候诊单
            就诊号：B106
            全科门诊 2诊室
        """.trimIndent()

        val candidates = HotwordSemanticParser.parse(ocr)
        assertTrue(candidates.any { it.keyword == "B106" && it.category == TaskCategory.QUEUE_NUMBER })
    }

    @Test
    fun `parses appointment and flight boarding info`() {
        val appointment = "政务中心预约提醒：您的办理号 A056，请留意大厅广播"
        val appCandidates = HotwordSemanticParser.parse(appointment)
        assertTrue(appCandidates.any { it.keyword == "A056" && it.category == TaskCategory.QUEUE_NUMBER })

        val flight = "航班 MU5101 登机口变更至 B08登机口"
        val flightCandidates = HotwordSemanticParser.parse(flight)
        assertTrue(flightCandidates.any { it.keyword == "B08登机口" && it.category == TaskCategory.STATION_GATE })
        assertTrue(flightCandidates.any { it.keyword == "MU5101" && it.category == TaskCategory.STATION_GATE })
    }

    @Test fun travelCodesTouchingChineseTextAreNotQueueNumbers() {
        val items = HotwordSemanticParser.parse("高铁G1205次，航班MU5101已开始登机")
        for (code in listOf("G1205", "MU5101")) {
            assertTrue(items.any { it.keyword == code && it.category == TaskCategory.STATION_GATE })
        }
    }

    @Test fun explicitQueueLabelBeatsAmbiguousTrainPrefix() {
        val items = HotwordSemanticParser.parse("取餐号：C09")
        assertTrue(items.single().let { it.keyword == "C09" && it.category == TaskCategory.QUEUE_NUMBER })
    }

    @Test fun preservesWaitingRoomLabelAndRejectsPartialCodes() {
        val items = HotwordSemanticParser.parse("候车室：3A，取件码 12345678，检票口 ABC123456")
        assertTrue(items.map { it.keyword } == listOf("3A候车室"))
    }

    @Test fun trainImmediatelyBeforeGateLabelDoesNotConsumeTheGate() {
        val items = HotwordSemanticParser.parse("高铁G123 检票口 12B")
        assertTrue(items.map { it.keyword }.toSet() == setOf("G123", "12B检票口"))
        assertTrue(items.all { it.category == TaskCategory.STATION_GATE })
    }

    private fun keywords(s: String) = HotwordSemanticParser.parse(s).map { it.keyword }

    @Test fun customerLabelSurvivesNearbyCountersAndReversedColumns() {
        for (text in listOf("取餐号 A38、窗口 B32", "取餐号 A38\n窗口：\nB32", "取餐号 Ａ３８ 柜台 Ｂ３２",
            "取餐号 窗口\nA38 B32", "窗口 取餐号\nB32 A38", "取餐号 A38\n去 B32号取餐窗口", "取餐号 A38\n窗口 D27")) {
            assertTrue(text, keywords(text) == listOf("A38"))
        }
        assertTrue(keywords("取餐号 B32，窗口 B32") == listOf("B32"))
        assertTrue(keywords("取餐号 A38，取餐号 B32") == listOf("A38", "B32"))
        assertTrue(keywords("登机口 B32") == listOf("B32登机口"))
        assertTrue(keywords("A38 窗口 B32") == listOf("A38"))
    }

    @Test fun receiptQuantityIsNotAPickupCode() {
        val ocr = "取餐码: A38\n商品: 多肉葡萄(少冰少甜) x1\n商品：果茶 X 2"
        assertTrue(keywords(ocr).toString(), keywords(ocr) == listOf("A38"))
        assertTrue(keywords("取餐码：A38\n奶茶\nx1") == listOf("A38"))
        assertTrue(keywords("取餐号：X1\n果茶 x2") == listOf("X1"))
        assertTrue(keywords("X38") == listOf("X38"))
        assertTrue(keywords("x1") == listOf("X1"))
    }

    @Test fun railwayInstructionsAreNotNames() {
        val rail = "G7012 上海站 -> 南京南站\n检票口: 12B\n候车提醒: 请注意站台及检票口变更广播"
        val expected = setOf("G7012", "上海站", "南京南站", "12B检票口")
        assertTrue(keywords(rail).toString(), keywords(rail).toSet() == expected)
        assertTrue(keywords("请注意站台\n请留意站内广播\n请在站外等候").isEmpty())
        assertTrue("上海虹桥站" in keywords("上海虹桥站 站台 3"))
        assertTrue("深圳北站" in keywords("深圳北站站台 2"))
    }

    @Test fun completeLabelledQueueNumberCanHaveFiveDigits() {
        assertTrue(keywords("取件码：D02184") == listOf("D02184"))
        assertTrue(keywords("取餐号：A123456").isEmpty())
        assertTrue(keywords("排号：Ａ０３８") == listOf("A038"))
        assertTrue(keywords("检票口：１２Ｂ") == listOf("12B检票口"))
    }

    @Test fun distinguishTrainFromQueueOnlyWhenInputIsAmbiguous() {
        for (word in listOf("D27", "c09", "Ｋ１５", " G7012 ", "Z1")) {
            assertTrue(word, HotwordSemanticParser.ambiguousTravelCode(word))
        }
        for (word in listOf("A38", "12B检票口", "C12345", "MU5101", "D27号", "D-38", "B106")) {
            assertTrue(word, !HotwordSemanticParser.ambiguousTravelCode(word))
        }
        assertTrue(HotwordSemanticParser.prefixCaution("Ｄ２７号")!!.contains("第"))
        assertTrue(HotwordSemanticParser.prefixCaution("h-001")!!.contains("H"))
        assertTrue(HotwordSemanticParser.prefixCaution("HR 服务") == null)
    }
}
