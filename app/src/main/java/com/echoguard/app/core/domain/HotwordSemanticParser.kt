package com.echoguard.app.core.domain

/**
 * 端侧票据与车票文本语义提取器。
 *
 * 将 Google ML Kit 离线中文 OCR 识别出的原始杂乱多行文本，
 * 通过结构化上下文规则自动提炼为高价值的“动态监听热词 + 分类 + 办完即焚有效期”。
 */
object HotwordSemanticParser {

    // 匹配常见字母+数字取餐号/诊号（例如 A38、B106、C09、F-21）
    private val alphaNumericQueueRegex = Regex("""(?<![A-Za-z0-9])([A-Za-z])[- ]?(\d{1,4})(?![A-Za-z0-9])""")

    // 匹配纯数字/字母排号、取件码与预约办理号上下文（例如“取餐码：8056”、“办理号 A056”、“取件码 3082”）
    private val contextualNumberRegex = Regex("""(?:取餐码|取餐号|取茶码|取茶号|取药号|领药号|抽血号|缴费号|桌号|牌号|排号|排队号|叫号|号牌|单号|就诊号|诊室号|预约号|办理号|取件码)[:：\s]*([A-Za-z]\d{1,5}|[A-Za-z]{2}\d{2,3}|\d{2,5})(?![A-Za-z0-9])""")

    // 匹配高铁/火车站名（例如“南京南站”、“上海虹桥站”、“北京西”）
    private val stationRegex = Regex("""([\u4e00-\u9fa5]{2,6}?(?:(?:东站|南站|西站|北站|虹桥站|站)(?!台|内|外|点|务|房)|机场))""")

    // 匹配检票口/登机口（例如“检票口 12B”、“12B检票口”、“登机口 B08”、“B08登机口”）
    private val gateRegex = Regex("""(?:(检票口|登机口|候车室)[:：\s]*([A-Za-z0-9]{1,5})(?![A-Za-z0-9])|(?<![A-Za-z0-9])([A-Za-z]?\d{1,3}[A-Za-z]?)\s*(检票口|登机口|候车室)(?![:：\s]*[A-Za-z0-9]))""")

    // 匹配动车/高铁车次（例如 G7012、D312、C2014）与航班号（例如 MU5101、CA1234）
    private val trainCodeRegex = Regex("""(?<![A-Za-z0-9])([GDCTZK]\d{1,4})(?![A-Za-z0-9])""")
    private val flightCodeRegex = Regex("""(?<![A-Za-z0-9])([A-Za-z]{2}\d{3,4})(?![A-Za-z0-9])""")

    // Only realign two exact headings over two complete values. Keep the original OCR text for review.
    private val ticketColumns = Regex("""(?m)^[ \t]*(取餐号|取茶号|办理号|排号|取件码|窗口|柜台)[ \t]+(取餐号|取茶号|办理号|排号|取件码|窗口|柜台)[ \t]*\n[ \t]*([A-Za-z]?[0-9]{1,5})[ \t]+([A-Za-z]?[0-9]{1,5})[ \t]*$""")
    private val serviceCounter = Regex("""(?:窗口|柜台)(?:号码?)?[ \t]*(?:[:#][ \t]*(?:\n[ \t]*)?)?([A-Za-z]{1,2}[- ]?[0-9]{1,5})(?![A-Za-z0-9])|(?<![A-Za-z0-9])([A-Za-z]{1,2}[- ]?[0-9]{1,5})[ \t]*号[ \t]*(?:取餐|取件|服务)?(?:窗口|柜台)""")

    // Only fold full-width digits and Roman letters. Do not change names or other scripts.
    fun halfWidthCode(text: String): String = buildString(text.length) {
        for (ch in text) append(when (ch) {
            in '０'..'９', in 'Ａ'..'Ｚ', in 'ａ'..'ｚ' -> (ch.code - 0xfee0).toChar()
            else -> ch
        })
    }

    /** A bare D27 or G7012 may describe a ticket number or a train. */
    fun ambiguousTravelCode(text: String): Boolean =
        trainCodeRegex.matches(halfWidthCode(text.trim()).uppercase())

    fun prefixCaution(text: String): String? {
        val code = halfWidthCode(text.trim()).uppercase().removeSuffix("号").replace("-", "").replace(" ", "")
        if (!Regex("[DH][0-9]{2,5}").matches(code)) return null
        return if (code.first() == 'D') "D 容易听成“第”，可能漏报。请同时留意现场叫号屏。"
        else "H 的读法差异较大，可能漏报。请同时留意现场叫号屏。"
    }

    /** 快速输入保留用户原文，只按完整号码或站点格式选择类别。 */
    fun quickCategory(keyword: String): TaskCategory {
        val text = halfWidthCode(keyword.trim()).uppercase()
        return when {
            trainCodeRegex.matches(text) || flightCodeRegex.matches(text) ||
                gateRegex.matches(text) || stationRegex.matches(text) -> TaskCategory.STATION_GATE
            text.any { it.isDigit() } -> TaskCategory.QUEUE_NUMBER
            else -> TaskCategory.CUSTOM
        }
    }

    /**
     * 解析离线 OCR 文本，返回去重且按重要度排序的候选监听任务列表。
     */
    fun parse(ocrText: String): List<ExtractedTaskCandidate> {
        if (ocrText.isBlank()) return emptyList()

        val normalized = halfWidthCode(ocrText)
            .replace('：', ':')
            .replace("\r\n", "\n")
            .trim()
            .replace(ticketColumns) { match ->
                val (a, b, first, second) = match.destructured
                if ((a == "窗口" || a == "柜台") == (b == "窗口" || b == "柜台")) match.value
                else "$a: $first\n$b: $second"
            }
        // Compare positions, not values. The customer and window may share a code.
        val counterOffsets = serviceCounter.findAll(normalized).map {
            (it.groups[1] ?: it.groups[2]!!).range.first
        }.toSet()

        val results = LinkedHashMap<String, ExtractedTaskCandidate>()

        val isFlight = normalized.contains("航班") ||
            normalized.contains("登机") ||
            normalized.contains("机场") ||
            normalized.contains("航站楼")

        val isRailwayOrFlight = normalized.contains("高铁") ||
            normalized.contains("火车") ||
            normalized.contains("检票口") ||
            normalized.contains("铁路") ||
            isFlight ||
            trainCodeRegex.containsMatchIn(normalized)

        // 1. 车次、航班优先于无标签的普通排号，显式的取餐号等标签仍优先。
        val trainCodes = mutableSetOf<String>()
        trainCodeRegex.findAll(normalized).forEach { match ->
            if (match.range.first in counterOffsets) return@forEach
            val code = match.groupValues[1].uppercase()
            trainCodes.add(code)
        }
        val flightCodes = mutableSetOf<String>()
        if (isFlight) {
            flightCodeRegex.findAll(normalized).forEach { match ->
                if (match.range.first in counterOffsets) return@forEach
                flightCodes.add(match.groupValues[1].uppercase())
            }
        }

        // 2. 提取车站名
        stationRegex.findAll(normalized).forEach { match ->
            val station = match.groupValues[1].trim()
            if (station.length >= 3 && !station.endsWith("网站") && !station.endsWith("车站")) {
                results.putIfAbsent(
                    station,
                    ExtractedTaskCandidate(
                        keyword = station,
                        category = TaskCategory.STATION_GATE,
                        suggestedTtlMinutes = 180,
                        reason = "检测到车站/航站播报词"
                    )
                )
            }
        }

        // 3. 提取检票口 / 登机口
        val gateCodes = mutableSetOf<String>()
        gateRegex.findAll(normalized).forEach { match ->
            val postfixVal = match.groupValues[2].uppercase().trim()
            val (rawGate, suffix) = if (postfixVal.isNotBlank()) {
                postfixVal to match.groupValues[1]
            } else {
                match.groupValues[3].uppercase().trim() to match.groupValues[4]
            }
            if (rawGate.isNotBlank()) {
                gateCodes.add(rawGate)
                val gatePhrase = "$rawGate$suffix"
                results.putIfAbsent(
                    gatePhrase,
                    ExtractedTaskCandidate(
                        keyword = gatePhrase,
                        category = TaskCategory.STATION_GATE,
                        suggestedTtlMinutes = 180,
                        reason = "检测到检票/登机变更监听词"
                    )
                )
            }
        }

        // 4. 提取显式上下文叫号/预约办理词（如“取餐码: A38”、“办理号 A056”）
        contextualNumberRegex.findAll(normalized).forEach { match ->
            val code = match.groupValues[1].uppercase().trim()
            if (code.length in 2..6) {
                results.putIfAbsent(
                    code,
                    ExtractedTaskCandidate(
                        keyword = code,
                        category = TaskCategory.QUEUE_NUMBER,
                        suggestedTtlMinutes = 60,
                        reason = "从排号/取餐/预约标签上下文提取"
                    )
                )
            }
        }

        // 5. 提取字母+数字组合取餐号（如 A38、B106），排除车次号、航班号与已知检票口/登机口前缀
        val receipt = normalized.contains("取餐") || normalized.contains("取茶") ||
            normalized.contains("商品") || normalized.contains("小票") || normalized.contains("金额")
        alphaNumericQueueRegex.findAll(normalized).forEach { match ->
            if (match.range.first in counterOffsets) return@forEach
            val letter = match.groupValues[1].uppercase()
            val digits = match.groupValues[2]
            val combined = "$letter$digits"
            // On receipts a trailing x1 is a quantity. A labelled X1 was already kept in step 4.
            if (letter == "X" && digits.length <= 2 && receipt) {
                val rowStart = normalized.lastIndexOf('\n', match.range.first) + 1
                val before = normalized.substring(rowStart, match.range.first).trim()
                val quantity = before.isNotEmpty() || (digits.length == 1 && match.groupValues[1] == "x")
                if (quantity) return@forEach
            }
            val isGate = combined in gateCodes
            // 非铁路/航班票据或短号（如 A38、B106）作为高优先排号候选
            val looksLikeQueue = !isRailwayOrFlight || digits.length <= 3
            if (combined !in trainCodes && combined !in flightCodes && !isGate && looksLikeQueue) {
                results.putIfAbsent(
                    combined,
                    ExtractedTaskCandidate(
                        keyword = combined,
                        category = TaskCategory.QUEUE_NUMBER,
                        suggestedTtlMinutes = 60,
                        reason = "识别到排号，请核对后添加"
                    )
                )
            }
        }

        // 将提取到的高铁车次及航班号加入站点/出行监听候选
        for (code in trainCodes + flightCodes) {
            if (code in gateCodes) continue
            results.putIfAbsent(
                code,
                ExtractedTaskCandidate(
                    keyword = code,
                    category = TaskCategory.STATION_GATE,
                    suggestedTtlMinutes = 180,
                    reason = if (code in trainCodes) "检测到车次播报号" else "检测到航班播报号"
                )
            )
        }

        return results.values.toList()
    }
}
