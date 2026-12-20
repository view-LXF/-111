package com.echoguard.app.core.domain

/** Numbers are identifiers: a longer number must never match a shorter prefix. */
object QueueNumberMatcher {
    private val targetPattern = Regex("^([A-Za-z]{0,2})([0-9]{1,5})([A-Za-z]?)$")
    private val numericRun = Regex("[0-9零〇幺一二两三四五六七八九十百千万]+")
    private val aliases = linkedMapOf(
        "艾克斯" to "X", "爱克斯" to "X",
        "艾弗" to "F", "爱弗" to "F", "艾福" to "F", "爱福" to "F", "艾胡" to "F", "阿福" to "F",
        "艾斯" to "S", "爱斯" to "S",
        "艾尔" to "L", "爱尔" to "L",
        "艾姆" to "M", "爱姆" to "M", "爱慕" to "M", "艾慕" to "M",
        "达不溜" to "W", "达布溜" to "W", "大不溜" to "W",
        "艾尺" to "H", "爱尺" to "H", "艾奇" to "H", "爱曲" to "H",
        "阿尔" to "R", "阿儿" to "R",
        "爱伊" to "I",
        "诶" to "A", "爱" to "A", "艾" to "A", "啊" to "A", "唉" to "A",
        "比" to "B", "币" to "B", "必" to "B", "毕" to "B", "闭" to "B", "壁" to "B", "笔" to "B",
        "西" to "C", "希" to "C", "溪" to "C", "吸" to "C", "息" to "C",
        "弟" to "D", "帝" to "D", "蒂" to "D", "笛" to "D",
        "伊" to "E", "衣" to "E", "医" to "E",
        "吉" to "G", "及" to "G", "机" to "G", "基" to "G",
        "杰" to "J", "捷" to "J",
        "凯" to "K", "开" to "K",
        "恩" to "N", "嗯" to "N",
        "欧" to "O",
        "屁" to "P", "批" to "P", "披" to "P",
        "丘" to "Q", "秋" to "Q",
        "踢" to "T", "梯" to "T",
        "优" to "U", "悠" to "U", "油" to "U",
        "维" to "V", "薇" to "V",
        "歪" to "Y", "贼" to "Z"
    )
    private val repeatedMarker = Regex("^(?:[号好]\\s*){2,}")
    private const val SERVICE_ACTION = "(?:取餐|拿餐|领餐|拎餐|攞餐|取茶|取饮|取药|领药|抓药|抽血|缴费|取件|拿件|取号|就诊|候诊|进诊|办理)"
    private const val COUNTER_ACTION = "(?:$SERVICE_ACTION|领取|挂号)"
    private val destinationAfter = Regex(
        """^(?:号|好|个)?\s*(?:窗口|柜台|柜才|诊室|科室|餐台|餐才|收银台|吧台|桌|楼|层|通道|出口|入口|$COUNTER_ACTION\s*(?:窗口|窗$|柜|口))"""
    )
    private val destinationBefore = Regex("(?:(?<!轮)到|去|至|前往)$")
    private val counterAction = Regex("""^(?:号|好)?\s*$COUNTER_ACTION""")
    // A short service label can be misheard. A customer or a direction after the
    // number instead describes someone being sent to a window.
    private val namedCounter = Regex("""^[号好]\s*((?:[\u4e00-\u9fff]\s*){0,4}?)(?:窗\s*口|柜\s*台)""")
    private val customerRole = Regex("顾客|客人|旅客|乘客|患者|先生|女士|移步|请")
    private val directionAfter = Regex("[到来去往至在号]")
    private val serviceNoun = Regex("报到|挂号|取号")
    private val casualAfter = Regex("^(?:会儿|会|下|点钟|点|起|般|直|定|样|边|旁|同|共|次|个|位|名|人|碗|份|杯|分钟|秒|小时|天|岁|元|块|毛|角|斤|米|公里|千米|年|月|日|钱)")
    private val metricUnitAfter = Regex("^(?:岁|元|块|毛|角|斤|米|公里|千米|年|月|日|点钟|分钟|秒|小时|度|摄氏度|华氏度|折|倍|分贝|升|毫升|瓦|千瓦|伏|安|公斤|克|厘米|毫米|%)")
    // 单位在转写中丢失时，仍可从紧邻数字的测量语境排除误报。
    private val measurementBefore = Regex("""(?:温度|气温|湿度|时速|体温)\s*(?:为|是|达到|约为|约|达)?\s*(?:零下|负)?$""")
    private val casualBeforeOne = Regex("(?:万|唯|统|单|专|逐)$")
    private val deLeadBeforeRegex = Regex("(?:^|请|号牌|排号|取餐号|就诊号|办理号|和|与|及|、|，|,)$")
    private val deQueueAfterRegex = Regex("^(?:[A-Za-z]\\s*)?(?:号|好(?:顾客|请|到|取|就|旅|办|$)|检票|登机|顾客|$SERVICE_ACTION)")
    private val homophoneF0Regex = Regex("(?:爱|艾)茯苓")
    private val homophoneQilingRegex = Regex("((?:请|乘坐|车次|航班|排号|号牌|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼]))欺凌(?=[0-9零〇幺一二两三四五六七八九十百千万])")
    private val homophoneLinbaAfterDigitRegex = Regex("([0-9零〇幺一二两三四五六七八九十百千万])(?:淋巴|零巴)")
    private val homophoneLinbaCueRegex = Regex("(^|请|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])(?:淋巴|零巴)(?=(?:号|好(?:顾客|请|到|取|$)|检票|登机))")
    private val homophoneZeroBetweenRegex = Regex("([0-9零〇幺一二两三四五六七八九十百千万])[陵灵玲凌铃林淋邻洞]+(?=[0-9零〇幺一二两三四五六七八九十百千万])")
    private val homophoneZeroPrefixRegex = Regex("(^|请|号牌|排号|取餐号|就诊号|办理号|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼的])[陵灵玲凌铃]+(?=[0-9零〇幺一二两三四五六七八九十百千]+(?:号|好(?:顾客|请|到|取|$)|检票|登机|次))")
    private val homophoneYaoBetweenRegex = Regex("([0-9零〇幺一二两三四五六七八九十百千万])[要腰妖](?=[0-9零〇幺一二两三四五六七八九十百千万])")
    private val homophoneSevenBetweenRegex = Regex("([0-9零〇幺一二两三四五六七八九十百千万])拐(?=[0-9零〇幺一二两三四五六七八九十百千万])")
    private val homophoneEightMultiRegex = Regex("(^|请|号牌|排号|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])[把巴吧](?=(?:[零〇][0-9零〇幺一二两三四五六七八九十百千]*|[幺一二三四五六七八九]{2,4}|十[一二三四五六七八九]?|[一二三四五六七八九]?百[零〇一二三四五六七八九十]*)(?:号|好(?:顾客|请|到|取|旅|办|$)|检票口|登机口))")
    private val homophoneEightGateRegex = Regex("(至|到|去|道|为|是|请)[把巴吧](?=(?:[A-Za-z]|诶|爱|艾|啊|比|币|必|西|弟|伊)\\s*(?:检票口|登机口|号窗口|号柜台|号诊室))")
    private val homophoneBiWuRegex = Regex("([比币必毕闭壁笔])武(?=[零〇幺一二两三四五六七八九十百千]+(?:号|好(?:顾客|请|到|取|$)|顾客|取餐|拿餐|餐|检票|登机))")
    private val homophoneWuShiRegex = Regex("(^|请|号牌|排号|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])务实(?=(?:十?[一二三四五六七八九])?(?:号|好(?:顾客|请|到|取|$)|顾客|取餐|检票|登机))")
    private val homophoneBaiYiTenRegex = Regex("([一二两三四五六七八九]百)亿(?=[一二三四五六七八九]?十[一二三四五六七八九]?(?:号|好(?:顾客|请|到|取|$)|顾客|次|检票|登机))")
    private val homophoneLetterEBeforeTensRegex = Regex("(^|请|号牌|排号|取餐号|就诊号|办理号|至|到|去)一(?=[二三四五六七八九]十[一二三四五六七八九]?(?:号|好(?:顾客|请|到|取|$)|顾客|检票|登机))")
    private val compactNumberSpaceRegex = Regex("([0-9零〇幺一二两三四五六七八九十百千万陵灵玲凌铃林淋邻洞拐])\\s+(?=[0-9零〇幺一二两三四五六七八九十百千万陵灵玲凌铃林淋邻洞拐淋巴零巴])")
    private val spokenGoodAsNumberRegex = Regex("^好(?=(?:顾客|请|到|取|就|旅|办|$))")
    private val closedNumberTail = Regex("^(?:号|检票|登机|顾客|旅客|$SERVICE_ACTION|请到|到|开始|候车)")
    private val closedBareNumberTail = Regex("^(?:号(?:顾客|旅客|请|到|$SERVICE_ACTION)|顾客|旅客|$SERVICE_ACTION)")
    private val callMarker = Regex("""^号[\s，,、：:]*""")
    private val customerDestination = Regex("""^号(?:去|前往)\s*(?:窗\s*口|柜\s*台)""")
    private val shortCallEnding = Regex("""^号[\s，。！？、,.!?]*$""")
    private val shortCallLeads = setOf("", "请", "有请", "轮到", "现在请", "叫号", "排号", "取餐号", "就诊号")

    internal fun hasPlaceSuffix(tail: String, directed: Boolean = false): Boolean {
        if (destinationAfter.containsMatchIn(tail)) return true
        val label = namedCounter.find(tail)?.groupValues?.get(1)?.filterNot(Char::isWhitespace)
            ?: return false
        // A single unknown syllable after the homophone 好 is too weak to infer a place.
        if (tail.startsWith("好") && label.length == 1) return false
        // Repeated markers have their own delivery veto; do not bypass that comparison.
        if (repeatedMarker.containsMatchIn(tail) || customerRole.containsMatchIn(label)) return false
        // In “请到 A38 号 ... 窗口” the direction precedes the number. In a
        // customer call like “请 A38 号去窗口” it follows it.
        return directed || !directionAfter.containsMatchIn(label.replace(serviceNoun, ""))
    }

    private fun normalizedTail(tail: String): String =
        callMarker.replaceFirst(spokenGoodAsNumberRegex.replace(tail, "号"), "号")

    private fun leadBeforePrefix(before: String, prefix: String): String? {
        val spoken = if (prefix.isEmpty() || before.endsWith(prefix, ignoreCase = true)) prefix
            else aliases.entries.firstOrNull { it.value == prefix && before.endsWith(it.key) }?.key ?: return null
        return before.dropLast(spoken.length).trimEnd()
    }

    /** A number can be complete while its role is still unknown. Evidence belongs
     * to this occurrence only. “请到B93号” and “请B93号” are different. */
    private fun hasCallEvidence(before: String, prefix: String, tail: String, action: Boolean): Boolean {
        if (action || tail.startsWith("请到")) return true
        if (!tail.startsWith("号")) return false
        if (shortCallEnding.matches(tail)) return leadBeforePrefix(before, prefix) in shortCallLeads
        val after = callMarker.replaceFirst(tail.replaceFirst(repeatedMarker, "号"), "")
        return closedBareNumberTail.containsMatchIn("号$after") ||
            after.startsWith("领取") || after.startsWith("前往") || customerDestination.containsMatchIn(tail)
    }

    data class SpokenNumber(
        val prefix: String,
        val digits: String,
        val suffix: String,
        val isDestinationContext: Boolean = false,
        val isCasualContext: Boolean = false,
        val isRightBoundaryClosed: Boolean = false,
        val hasPlaceSuffix: Boolean = false,
        val hasCallAction: Boolean = false,
        val repeatedPlaceMarker: Boolean = false,
        val ambiguousCall: Boolean = false,
        val hasCallEvidence: Boolean = false
    ) {
        fun isContextualNonIdentifier(task: WatchTask): Boolean =
            isCasualContext || (isDestinationContext && task.category != TaskCategory.STATION_GATE)
    }
    private fun target(task: WatchTask) = targetPattern.matchEntire(
        task.keyword.trim().removeSuffix("检票口").removeSuffix("登机口").removeSuffix("号").replace(" ", "").replace("-", ""))

    fun isNumberTask(task: WatchTask): Boolean =
        target(task) != null &&
            task.category != TaskCategory.PERSONAL_NAME

    internal fun isExactPrefix(token: String, expected: String): Boolean =
        token.uppercase() == expected || aliases[token] == expected

    /** 匹配前置中文口语字母别名（支持双字母前缀如 MU -> 艾姆优、CA -> 西诶）。 */
    private fun matchSpokenLetterPrefix(before: String): String {
        val first = aliases.entries.firstOrNull { before.endsWith(it.key) } ?: return ""
        val remaining = before.substring(0, before.length - first.key.length)
        val second = aliases.entries.firstOrNull { remaining.endsWith(it.key) }
        return if (second != null) second.value + first.value else first.value
    }

    /** 仅在明确呼叫语境与排号尾缀之间允许“的/地”映射为字母 D，防止“我的十二个”等日常用语误报。 */
    private fun matchContextualDePrefix(before: String, trimmedAfter: String): String {
        if (!before.endsWith("的") && !before.endsWith("地")) return ""
        val lead = before.substring(0, before.length - 1)
        if (!deLeadBeforeRegex.containsMatchIn(lead)) return ""
        return if (deQueueAfterRegex.containsMatchIn(trimmedAfter)) "D" else ""
    }

    /** 在严格排号结构内归一化离线中文 ASR 常见同音字（零通用词典裸替）。 */
    fun normalizeContextualHomophones(text: String): String {
        var result = compactNumberSpaceRegex.replace(text, "$1")
        result = homophoneF0Regex.replace(result, "艾弗零")
        result = homophoneQilingRegex.replace(result, "$1七零")
        result = homophoneLinbaAfterDigitRegex.replace(result, "$1零八")
        result = homophoneLinbaCueRegex.replace(result, "$1零八")
        result = homophoneZeroBetweenRegex.replace(result, "$1零")
        result = homophoneZeroPrefixRegex.replace(result, "$1零")
        result = homophoneYaoBetweenRegex.replace(result, "$1幺")
        result = homophoneSevenBetweenRegex.replace(result, "$1七")
        result = homophoneEightMultiRegex.replace(result, "$1八")
        result = homophoneEightGateRegex.replace(result, "$1八")
        result = homophoneBiWuRegex.replace(result, "$1五")
        result = homophoneWuShiRegex.replace(result, "$1五十")
        result = homophoneBaiYiTenRegex.replace(result, "$1一")
        result = homophoneLetterEBeforeTensRegex.replace(result, "$1伊")
        return result
    }

    /** 判定口语识别数字串是否与目标数字等价（兼容 A056/A08 前导零播报为五十六/八，且绝不让 A38 匹配 A380）。 */
    fun digitsEquivalent(spokenDigits: String, targetDigits: String): Boolean {
        if (spokenDigits == targetDigits) return true
        if (!targetDigits.startsWith("0")) return false
        val strippedTarget = targetDigits.trimStart('0').ifEmpty { "0" }
        val strippedSpoken = spokenDigits.trimStart('0').ifEmpty { "0" }
        return strippedSpoken == strippedTarget && spokenDigits.length <= targetDigits.length
    }

    fun extract(text: String): List<SpokenNumber> {
        val compact = normalizeContextualHomophones(text)
            .replace(Regex("(?<=[0-9零〇幺一二两三四五六七八九十百千万])\\s+(?=[0-9零〇幺一二两三四五六七八九十百千万])"), "")
        return numericRun.findAll(compact).mapNotNull { run ->
            val digits = parseChineseNumber(run.value) ?: return@mapNotNull null
            val before = compact.substring(0, run.range.first).trimEnd(' ', '\t', '-', ':', '：')
            val after = compact.substring(run.range.last + 1)
            val trimmedAfter = after.trimStart(' ', '\t')
            val prefix = when {
                before.lastOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true ->
                    before.takeLastWhile { it in 'A'..'Z' || it in 'a'..'z' }.uppercase()
                else -> matchSpokenLetterPrefix(before).ifEmpty {
                    matchContextualDePrefix(before, trimmedAfter)
                }
            }
            val suffix = if (after.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true)
                after.takeWhile { it in 'A'..'Z' || it in 'a'..'z' }.uppercase()
            else aliases.entries.firstOrNull { after.startsWith(it.key) }?.value.orEmpty()
            val suffixLength = if (after.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true)
                suffix.length
            else aliases.entries.firstOrNull { after.startsWith(it.key) }?.key?.length ?: 0
            val afterUnitView = normalizedTail(trimmedAfter)
            var isDestination = false
            var isCasual = (metricUnitAfter.containsMatchIn(afterUnitView) ||
                (prefix.isEmpty() && measurementBefore.containsMatchIn(before)) ||
                ((before.endsWith("打") || Regex("衣服|服装|商品|折扣|打折|优惠|促销|售价|原价|现价|价格").containsMatchIn(before)) && Regex("^(?:折|着)").containsMatchIn(afterUnitView)) ||
                before.endsWith("百分之")) && !afterUnitView.startsWith("号")
            if (!isCasual && prefix.isEmpty() && suffix.isEmpty()) {
                isDestination = hasPlaceSuffix(afterUnitView) ||
                    (destinationBefore.containsMatchIn(before) && afterUnitView.startsWith("号"))
                if (!isDestination && run.value.none { it in '0'..'9' } && !afterUnitView.startsWith("号")) {
                    isCasual = casualAfter.containsMatchIn(afterUnitView) ||
                        (run.value == "一" && casualBeforeOne.containsMatchIn(before))
                }
            }
            val tail = if (suffixLength == 0) afterUnitView
                else normalizedTail(after.substring(suffixLength).trimStart(' ', '\t'))
            val closedTail = if (prefix.isEmpty() && suffix.isEmpty()) closedBareNumberTail else closedNumberTail
            val closed = closedTail.containsMatchIn(tail) || customerDestination.containsMatchIn(tail)
            val action = closedBareNumberTail.containsMatchIn(tail)
            // “请到A38号取餐” points to a place. Without a direction, wait for a final
            // hypothesis or more words to distinguish “请A38号取餐” from “A38号取餐窗口”.
            val directed = leadBeforePrefix(before, prefix)?.let(destinationBefore::containsMatchIn) == true
            val roleTail = tail.replaceFirst(repeatedMarker, "号")
            val counter = counterAction.containsMatchIn(roleTail)
            SpokenNumber(prefix, digits, suffix, isDestination, isCasual, closed,
                hasPlaceSuffix = hasPlaceSuffix(tail, directed) || (directed && counter),
                // Service names may still grow into a window even after the verb.
                hasCallAction = action && !counter,
                hasCallEvidence = closed && hasCallEvidence(before, prefix, tail, action),
                repeatedPlaceMarker = repeatedMarker.containsMatchIn(tail) &&
                    hasPlaceSuffix(tail.replaceFirst(repeatedMarker, "号")),
                ambiguousCall = tail.startsWith("到") || (prefix == "D" &&
                    (before.endsWith("的") || before.endsWith("地") || before.endsWith("第"))))
        }.toList()
    }

    fun hasClosedTargetBoundary(text: String, task: WatchTask): Boolean {
        val target = target(task) ?: return false
        if (!isNumberTask(task)) return false
        return extract(text).any { isClosedExact(it, task, target) }
    }

    /** Require two separate, complete identifiers before treating one broadcast as two calls. */
    fun hasDistinctClosedTargets(text: String, first: WatchTask, second: WatchTask): Boolean {
        if (!isNumberTask(first) || !isNumberTask(second)) return false
        val firstTarget = target(first) ?: return false
        val secondTarget = target(second) ?: return false
        val candidates = extract(text)
        return candidates.indices.any { i ->
            isClosedExact(candidates[i], first, firstTarget) && candidates.indices.any { j ->
                i != j && isClosedExact(candidates[j], second, secondTarget)
            }
        }
    }

    private fun isClosedExact(candidate: SpokenNumber, task: WatchTask, target: MatchResult): Boolean =
        !candidate.isContextualNonIdentifier(task) && candidate.isRightBoundaryClosed &&
            candidate.prefix == target.groupValues[1].uppercase() &&
            digitsEquivalent(candidate.digits, target.groupValues[2]) &&
            candidate.suffix == target.groupValues[3].uppercase()

    fun hasConflictingNumber(text: String, task: WatchTask): Boolean {
        val target = target(task) ?: return false
        val targetPrefix = target.groupValues[1].uppercase()
        val targetDigits = target.groupValues[2]
        return extract(text).any {
            !it.isContextualNonIdentifier(task) &&
                (it.prefix.isEmpty() || it.prefix == targetPrefix) &&
                !digitsEquivalent(it.digits, targetDigits)
        }
    }

    /** 兼容双字母前缀（如 MU5101 / CA123）只听清或吞音错位一位字母时转入人工核对，单字母任务严格互斥。 */
    private fun isPartialTwoLetterPrefix(spokenPrefix: String, targetPrefix: String, targetDigitsLength: Int): Boolean {
        if (targetPrefix.length != 2) return false
        if (spokenPrefix.length == 1) return targetPrefix[0] == spokenPrefix[0] || targetPrefix[1] == spokenPrefix[0]
        return spokenPrefix.length == 2 && targetDigitsLength >= 3 &&
            (spokenPrefix[0] == targetPrefix[0] || spokenPrefix[1] == targetPrefix[1])
    }

    fun hasConflictingIdentifier(text: String, task: WatchTask): Boolean {
        val target = target(task) ?: return false
        val prefix = target.groupValues[1].uppercase()
        val digits = target.groupValues[2]
        val suffix = target.groupValues[3].uppercase()
        val candidates = extract(text).filterNot { it.isContextualNonIdentifier(task) }
        if (candidates.isEmpty()) return false
        val matchesTarget = candidates.any {
            digitsEquivalent(it.digits, digits) &&
                (it.prefix.isEmpty() || it.prefix == prefix || isPartialTwoLetterPrefix(it.prefix, prefix, digits.length)) &&
                (it.suffix.isEmpty() || it.suffix == suffix)
        }
        return !matchesTarget
    }

    fun match(text: String, task: WatchTask): PinyinFuzzyMatcher.MatchEvaluation? {
        val target = target(task) ?: return null
        val prefix = target.groupValues[1].uppercase()
        val digits = target.groupValues[2]
        val suffix = target.groupValues[3].uppercase()
        var best: PinyinFuzzyMatcher.MatchEvaluation? = null
        for (candidate in extract(text)) {
            if (candidate.isContextualNonIdentifier(task)) continue
            if (candidate.prefix.isNotEmpty() && candidate.prefix != prefix &&
                !isPartialTwoLetterPrefix(candidate.prefix, prefix, digits.length)) continue
            if (candidate.suffix.isNotEmpty() && candidate.suffix != suffix) continue
            val letterComplete = candidate.prefix == prefix && candidate.suffix == suffix
            val score = when {
                digitsEquivalent(candidate.digits, digits) && letterComplete -> 1f
                digitsEquivalent(candidate.digits, digits) -> 0.82f // missing letter needs human confirmation
                // A380 / A381 cannot match A38, including through the phonetic fallback.
                candidate.digits.length != digits.length -> continue
                candidate.prefix == prefix && candidate.digits.zip(digits).count { it.first != it.second } == 1 -> 0.75f
                else -> continue
            }
            val level = when {
                score >= task.highConfidenceThreshold && !task.manualReviewOnly -> MatchLevel.HIGH_CONFIDENCE
                score >= task.fuzzyAlertThreshold -> MatchLevel.FUZZY_SUSPECT
                else -> continue
            }
            if (best == null || score > best.confidence) {
                best = PinyinFuzzyMatcher.MatchEvaluation(task, score, level, text.trim())
            }
        }
        return best
    }

    fun parseChineseNumber(raw: String): String? {
        if (raw.all { it in '0'..'9' }) return raw
        if (raw.any { it in '0'..'9' }) return null
        val values = mapOf('零' to 0, '〇' to 0, '幺' to 1, '一' to 1, '二' to 2,
            '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        if (raw.none { it in "十百千万" }) {
            return raw.map { values[it] ?: return null }.joinToString("")
        }
        // 剥离带单位排号前导零（如“零五十六”-> 前导 1 个 0 + “五十六”-> “056”）
        val leadingZeros = raw.takeWhile { it == '零' || it == '〇' }.length
        val body = raw.substring(leadingZeros)
        if (body.isEmpty()) return null
        // 折叠流式 ASR 尾音叠字单位与十位重复尾音组（如“三百八十十”->“三百八十”、“六十四十四”->“六十四”、“二百零九九”->“二百零九”）
        var normalized = body.replace(Regex("([十百千万])\\1+"), "$1")
        normalized = normalized.replace(Regex("(十[一二三四五六七八九])\\1+$"), "$1")
        normalized = normalized.replace(Regex("([百千万][零〇])([一二两三四五六七八九])\\2+$"), "$1$2")
        if (Regex("[百千万][一二两三四五六七八九]$").containsMatchIn(normalized) ||
            Regex("[一二两三四五六七八九]{2}|^[零〇]|[零〇]$").containsMatchIn(normalized)) return null
        var total = 0
        var section = 0
        var current = 0
        var previousUnit = 10_000
        for (char in normalized) {
            val digit = values[char]
            if (digit != null) { current = digit; continue }
            val unit = when (char) { '十' -> 10; '百' -> 100; '千' -> 1000; '万' -> 10000; else -> return null }
            if (unit == 10000) {
                if (total != 0) return null
                total += (section + current).coerceAtLeast(1) * unit; section = 0; previousUnit = 10_000
            } else {
                if (unit >= previousUnit) return null
                previousUnit = unit
                section += current.coerceAtLeast(1) * unit
            }
            current = 0
        }
        val parsed = (total + section + current).toString()
        return "0".repeat(leadingZeros) + parsed
    }
}
