using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace EchoGuardDesktop
{
    public static class QueueNumberMatcher
    {
        static readonly Regex Target = new Regex(@"^([A-Za-z]{0,2})([0-9]{1,5})([A-Za-z]?)$");
        static readonly Regex Runs = new Regex(@"[0-9零〇幺一二两三四五六七八九十百千万]+");
        static readonly string[,] Aliases = {
            {"艾克斯","X"},{"爱克斯","X"},
            {"艾弗","F"},{"爱弗","F"},{"艾福","F"},{"爱福","F"},{"艾胡","F"},{"阿福","F"},
            {"艾斯","S"},{"爱斯","S"},
            {"艾尔","L"},{"爱尔","L"},
            {"艾姆","M"},{"爱姆","M"},{"爱慕","M"},{"艾慕","M"},
            {"达不溜","W"},{"达布溜","W"},{"大不溜","W"},
            {"艾尺","H"},{"爱尺","H"},{"艾奇","H"},{"爱曲","H"},
            {"阿尔","R"},{"阿儿","R"},
            {"爱伊","I"},
            {"诶","A"},{"爱","A"},{"艾","A"},{"啊","A"},{"唉","A"},
            {"比","B"},{"币","B"},{"必","B"},{"毕","B"},{"闭","B"},{"壁","B"},{"笔","B"},
            {"西","C"},{"希","C"},{"溪","C"},{"吸","C"},{"息","C"},
            {"弟","D"},{"帝","D"},{"蒂","D"},{"笛","D"},
            {"伊","E"},{"衣","E"},{"医","E"},
            {"吉","G"},{"及","G"},{"机","G"},{"基","G"},
            {"杰","J"},{"捷","J"},
            {"凯","K"},{"开","K"},
            {"恩","N"},{"嗯","N"},
            {"欧","O"},
            {"屁","P"},{"批","P"},{"披","P"},
            {"丘","Q"},{"秋","Q"},
            {"踢","T"},{"梯","T"},
            {"优","U"},{"悠","U"},{"油","U"},
            {"维","V"},{"薇","V"},
            {"歪","Y"},{"贼","Z"}
        };
        static readonly Regex DestinationAfter = new Regex(@"^(?:号|个)?\s*(?:窗口|柜台|柜才|诊室|科室|餐台|餐才|收银台|吧台|桌|楼|层|通道|出口|入口)");
        const string ServiceAction = @"(?:取餐|拿餐|领餐|拎餐|攞餐|取茶|取饮|取药|领药|抓药|抽血|缴费|取件|拿件|取号|就诊|候诊|进诊|办理)";
        static readonly Regex QueueMarker = new Regex(@"^(?:[号好][\s，,、：:]*)+");
        static readonly Regex BareQueueLead = new Regex(@"(?:^|请|第|轮到|叫号|排号|取餐号|下一位|下一个|现在)[\s，,：:]*$");
        static readonly Regex Direction = new Regex(@"(?:(?<!轮)到|去|至|前往)$");
        static readonly Regex CounterAction = new Regex(@"^号?(?:" + ServiceAction + @"|领取|挂号)\s*");
        static readonly Regex CounterTail = new Regex(@"^(?:窗口|窗$|柜|口)");
        static readonly Regex NamedCounter = new Regex(@"^[号好]\s*((?:[\u4e00-\u9fff]\s*){0,4}?)(?:窗\s*口|柜\s*台)");
        static readonly Regex CustomerRole = new Regex(@"顾客|客人|旅客|乘客|患者|先生|女士|移步|请");
        static readonly Regex ServiceNoun = new Regex(@"报到|挂号|取号");
        static readonly Regex OutgoingDirection = new Regex(@"[到来去往至在号]");
        static readonly Regex CompleteCall = new Regex(@"^号(?:[\s，。！？、,.!?]*$|患者|客人|乘客|先生|女士|领取|前往|去\s*(?:窗\s*口|柜\s*台))");
        static readonly Regex CasualAfter = new Regex(@"^(?:会儿|会|下|点钟|点|起|般|直|定|样|边|旁|同|共|次|个|位|名|人|碗|份|杯|分钟|秒|小时|天|岁|元|块|毛|角|斤|米|公里|千米|年|月|日|钱)");
        static readonly Regex MetricUnitAfter = new Regex(@"^(?:岁|元|块|毛|角|斤|米|公里|千米|年|月|日|点钟|分钟|秒|小时|度|摄氏度|华氏度|折|倍|分贝|升|毫升|瓦|千瓦|伏|安|公斤|克|厘米|毫米|%)");
        static readonly Regex CasualBeforeOne = new Regex(@"(?:万|唯|统|单|专|逐)$");
        static readonly Regex DeLeadBefore = new Regex(@"(?:^|请|号牌|排号|取餐号|就诊号|办理号|和|与|及|、|，|,)$");
        static readonly Regex DeQueueAfter = new Regex(@"^(?:[A-Za-z]\s*)?(?:号|好(?:顾客|请|到|取|就|旅|办|$)|检票|登机|顾客|取餐|拿餐|领餐|拎餐|攞餐|取茶|取饮|取药|领药|抓药|抽血|缴费|取件|拿件|取号|就诊|候诊|进诊|办理)");
        static readonly Regex HomophoneF0 = new Regex(@"(?:爱|艾)茯苓");
        static readonly Regex HomophoneQiling = new Regex(@"((?:请|乘坐|车次|航班|排号|号牌|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼]))欺凌(?=[0-9零〇幺一二两三四五六七八九十百千万])");
        static readonly Regex HomophoneLinbaAfterDigit = new Regex(@"([0-9零〇幺一二两三四五六七八九十百千万])(?:淋巴|零巴)");
        static readonly Regex HomophoneLinbaCue = new Regex(@"(^|请|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])(?:淋巴|零巴)(?=(?:号|好(?:顾客|请|到|取|$)|检票|登机))");
        static readonly Regex HomophoneZeroBetween = new Regex(@"([0-9零〇幺一二两三四五六七八九十百千万])[陵灵玲凌铃林淋邻洞]+(?=[0-9零〇幺一二两三四五六七八九十百千万])");
        static readonly Regex HomophoneZeroPrefix = new Regex(@"(^|请|号牌|排号|取餐号|就诊号|办理号|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼的])[陵灵玲凌铃]+(?=[0-9零〇幺一二两三四五六七八九十百千]+(?:号|好(?:顾客|请|到|取|$)|检票|登机|次))");
        static readonly Regex HomophoneYaoBetween = new Regex(@"([0-9零〇幺一二两三四五六七八九十百千万])[要腰妖](?=[0-9零〇幺一二两三四五六七八九十百千万])");
        static readonly Regex HomophoneSevenBetween = new Regex(@"([0-9零〇幺一二两三四五六七八九十百千万])拐(?=[0-9零〇幺一二两三四五六七八九十百千万])");
        static readonly Regex HomophoneEightMulti = new Regex(@"(^|请|号牌|排号|至|到|去|道|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])[把巴吧](?=(?:[零〇][0-9零〇幺一二两三四五六七八九十百千]*|[幺一二三四五六七八九]{2,4}|十[一二三四五六七八九]?|[一二三四五六七八九]?百[零〇一二三四五六七八九十]*)(?:号|好(?:顾客|请|到|取|旅|办|$)|检票口|登机口))");
        static readonly Regex HomophoneEightGate = new Regex(@"(至|到|去|道|为|是|请)[把巴吧](?=(?:[A-Za-z]|诶|爱|艾|啊|比|币|必|西|弟|伊)\s*(?:检票口|登机口|号窗口|号柜台|号诊室))");
        static readonly Regex HomophoneBiWu = new Regex(@"([比币必毕闭壁笔])武(?=[零〇幺一二两三四五六七八九十百千]+(?:号|好(?:顾客|请|到|取|$)|顾客|取餐|拿餐|餐|检票|登机))");
        static readonly Regex HomophoneWuShi = new Regex(@"(^|请|号牌|排号|[A-Za-z诶爱艾啊唉比币必毕闭壁笔西希溪吸息弟帝蒂笛伊衣医吉及机基杰捷凯开恩嗯欧屁批披丘秋踢梯优悠油维薇歪贼])务实(?=(?:十?[一二三四五六七八九])?(?:号|好(?:顾客|请|到|取|$)|顾客|取餐|检票|登机))");
        static readonly Regex HomophoneBaiYiTen = new Regex(@"([一二两三四五六七八九]百)亿(?=[一二三四五六七八九]?十[一二三四五六七八九]?(?:号|好(?:顾客|请|到|取|$)|顾客|次|检票|登机))");
        static readonly Regex HomophoneLetterEBeforeTens = new Regex(@"(^|请|号牌|排号|取餐号|就诊号|办理号|至|到|去)一(?=[二三四五六七八九]十[一二三四五六七八九]?(?:号|好(?:顾客|请|到|取|$)|顾客|检票|登机))");
        static readonly Regex CompactNumberSpace = new Regex(@"([0-9零〇幺一二两三四五六七八九十百千万陵灵玲凌铃林淋邻洞拐])\s+(?=[0-9零〇幺一二两三四五六七八九十百千万陵灵玲凌铃林淋邻洞拐淋巴零巴])");
        static readonly Regex SpokenGoodAsNumber = new Regex(@"^好(?=(?:顾客|请|到|取|就|旅|办|$))");
        static readonly Regex ClosedNumberTail = new Regex(@"^(?:号|检票|登机|顾客|旅客|" + ServiceAction + @"|请到|到|开始|候车)");
        static readonly Regex ClosedBareNumberTail = new Regex(@"^(?:号(?:顾客|旅客|请|到|" + ServiceAction + @")|顾客|旅客|" + ServiceAction + @")");
        public sealed class Number
        {
            public string Prefix, Digits, Suffix;
            public bool IsDestinationContext, IsCasualContext;
            public bool IsRightBoundaryClosed;
            internal bool IsQueuePlace, IsDirectedFragment, HasCallAction, HasCallEvidence, IsBareCall;
            public bool IsContextualNonIdentifier(WatchTask task)
            {
                return IsCasualContext || (IsDestinationContext && task.Category != TaskCategory.STATION_GATE) ||
                    (task.Category == TaskCategory.QUEUE_NUMBER && IsQueuePlace);
            }
        }
        static Match GetTarget(WatchTask task)
        {
            string value = Regex.Replace((task.Keyword ?? "").Trim(), "(检票口|登机口|号)$", "");
            return Target.Match(value.Replace(" ", "").Replace("-", ""));
        }
        public static bool CanHandle(WatchTask task) { return task.Category != TaskCategory.PERSONAL_NAME && GetTarget(task).Success; }
        static string MatchSpokenLetterPrefix(string before, out int length)
        {
            length = 0;
            for (int i = 0; i < Aliases.GetLength(0); i++)
            {
                string key = Aliases[i, 0];
                if (!before.EndsWith(key, StringComparison.Ordinal)) continue;
                length = key.Length;
                string val = Aliases[i, 1];
                string rem = before.Substring(0, before.Length - key.Length);
                for (int j = 0; j < Aliases.GetLength(0); j++)
                {
                    if (rem.EndsWith(Aliases[j, 0], StringComparison.Ordinal)) {
                        length += Aliases[j, 0].Length;
                        return Aliases[j, 1] + val;
                    }
                }
                return val;
            }
            return "";
        }
        static string MatchContextualDePrefix(string before, string trimmedAfter)
        {
            if (!before.EndsWith("的", StringComparison.Ordinal) && !before.EndsWith("地", StringComparison.Ordinal)) return "";
            string lead = before.Substring(0, before.Length - 1);
            if (!DeLeadBefore.IsMatch(lead)) return "";
            return DeQueueAfter.IsMatch(trimmedAfter) ? "D" : "";
        }
        public static string NormalizeContextualHomophones(string text)
        {
            string result = CompactNumberSpace.Replace(text ?? "", "$1");
            result = HomophoneF0.Replace(result, "艾弗零");
            result = HomophoneQiling.Replace(result, "$1七零");
            result = HomophoneLinbaAfterDigit.Replace(result, "$1零八");
            result = HomophoneLinbaCue.Replace(result, "$1零八");
            result = HomophoneZeroBetween.Replace(result, "$1零");
            result = HomophoneZeroPrefix.Replace(result, "$1零");
            result = HomophoneYaoBetween.Replace(result, "$1幺");
            result = HomophoneSevenBetween.Replace(result, "$1七");
            result = HomophoneEightMulti.Replace(result, "$1八");
            result = HomophoneEightGate.Replace(result, "$1八");
            result = HomophoneBiWu.Replace(result, "$1五");
            result = HomophoneWuShi.Replace(result, "$1五十");
            result = HomophoneBaiYiTen.Replace(result, "$1一");
            result = HomophoneLetterEBeforeTens.Replace(result, "$1伊");
            return result;
        }
        public static bool DigitsEquivalent(string spokenDigits, string targetDigits)
        {
            if (spokenDigits == targetDigits) return true;
            if (string.IsNullOrEmpty(targetDigits) || targetDigits[0] != '0') return false;
            string strippedTarget = targetDigits.TrimStart('0');
            if (strippedTarget.Length == 0) strippedTarget = "0";
            string strippedSpoken = spokenDigits.TrimStart('0');
            if (strippedSpoken.Length == 0) strippedSpoken = "0";
            return strippedSpoken == strippedTarget && spokenDigits.Length <= targetDigits.Length;
        }
        public static List<Number> Extract(string text)
        {
            string compact = Regex.Replace(NormalizeContextualHomophones(text), @"(?<=[0-9零〇幺一二两三四五六七八九十百千万])\s+(?=[0-9零〇幺一二两三四五六七八九十百千万])", "");
            var result = new List<Number>();
            foreach (Match run in Runs.Matches(compact))
            {
                string digits = ParseChineseNumber(run.Value);
                if (digits == null) continue;
                string before = compact.Substring(0, run.Index).TrimEnd(' ', '\t', '-', ':', '：');
                string after = compact.Substring(run.Index + run.Length);
                string trimmedAfter = after.TrimStart(' ', '\t');
                string prefix = Regex.Match(before, "[A-Za-z]+$").Value.ToUpperInvariant();
                string suffix = Regex.Match(after, "^[A-Za-z]+").Value.ToUpperInvariant();
                int suffixLength = suffix.Length;
                int prefixLength = prefix.Length;
                if (prefix.Length == 0) prefix = MatchSpokenLetterPrefix(before, out prefixLength);
                if (prefix.Length == 0) {
                    prefix = MatchContextualDePrefix(before, trimmedAfter);
                    prefixLength = prefix.Length;
                }
                bool directed = Direction.IsMatch(before.Substring(0, before.Length - prefixLength).TrimEnd());
                if (suffix.Length == 0)
                    for (int i = 0; i < Aliases.GetLength(0); i++)
                        if (after.StartsWith(Aliases[i,0], StringComparison.Ordinal)) { suffix = Aliases[i,1]; suffixLength = Aliases[i,0].Length; break; }
                string afterUnitView = SpokenGoodAsNumber.Replace(trimmedAfter, "号");
                bool isDestination = false;
                bool isCasual = (MetricUnitAfter.IsMatch(afterUnitView) ||
                    ((before.EndsWith("打", StringComparison.Ordinal) || Regex.IsMatch(before, "衣服|服装|商品|折扣|打折|优惠|促销|售价|原价|现价|价格")) && Regex.IsMatch(afterUnitView, "^(?:折|着)")) ||
                    before.EndsWith("百分之", StringComparison.Ordinal)) && !afterUnitView.StartsWith("号", StringComparison.Ordinal);
                if (!isCasual && prefix.Length == 0 && suffix.Length == 0)
                {
                    isDestination = DestinationAfter.IsMatch(afterUnitView) || (directed && afterUnitView.StartsWith("号", StringComparison.Ordinal));
                    if (!isDestination && !Regex.IsMatch(run.Value, "[0-9]") && !afterUnitView.StartsWith("号", StringComparison.Ordinal))
                        isCasual = CasualAfter.IsMatch(afterUnitView) || (run.Value == "一" && CasualBeforeOne.IsMatch(before));
                }
                string tail = SpokenGoodAsNumber.Replace(after.Substring(suffixLength).TrimStart(' ', '\t'), "号");
                // “请A38号取餐”也可能接“窗口”。方向词只归属于紧跟它的那个号码。
                string queueTail = QueueMarker.Replace(tail, "号");
                Match counter = CounterAction.Match(queueTail);
                Match named = NamedCounter.Match(queueTail);
                string label = Regex.Replace(named.Groups[1].Value, @"\s+", "");
                bool serviceWindow = named.Success && !(tail.StartsWith("好",StringComparison.Ordinal) && label.Length==1)
                    && !CustomerRole.IsMatch(label) && (directed || !OutgoingDirection.IsMatch(ServiceNoun.Replace(label,"")));
                bool place = DestinationAfter.IsMatch(queueTail) || queueTail == "号窗" || serviceWindow ||
                    (counter.Success && (directed || CounterTail.IsMatch(queueTail.Substring(counter.Length))));
                bool action = ClosedBareNumberTail.IsMatch(queueTail);
                bool inferredD = prefix == "D" && (before.EndsWith("的",StringComparison.Ordinal) || before.EndsWith("地",StringComparison.Ordinal));
                result.Add(new Number { Prefix = prefix, Digits = digits, Suffix = suffix, IsDestinationContext = isDestination, IsCasualContext = isCasual,
                    IsQueuePlace = place, IsDirectedFragment = directed && Regex.IsMatch(queueTail, @"^号?[\s，。！？、,.!?]*$"),
                    IsBareCall = prefix.Length == 0 && suffix.Length == 0 && BareQueueLead.IsMatch(before) &&
                        (action || queueTail.StartsWith("号", StringComparison.Ordinal)),
                    HasCallAction = action && !counter.Success && !inferredD,
                    HasCallEvidence = !inferredD && (action || CompleteCall.IsMatch(queueTail)),
                    IsRightBoundaryClosed = (prefix.Length == 0 && suffix.Length == 0 ? ClosedBareNumberTail : ClosedNumberTail).IsMatch(tail) });
            }
            return result;
        }
        public static bool HasClosedTargetBoundary(string text, WatchTask task)
        {
            return HasClosedTargetBoundary(text, task, false);
        }
        internal static bool HasClosedTargetBoundary(string text, WatchTask task, bool requireCallAction)
        {
            Match target = GetTarget(task);
            if (!target.Success || !CanHandle(task)) return false;
            foreach (Number number in Extract(text))
                if (IsClosedExact(number, task, target) &&
                    (!requireCallAction || task.Category != TaskCategory.QUEUE_NUMBER || number.HasCallAction)) return true;
            return false;
        }
        /// <summary>要求同一句话中存在两个互不重叠的完整目标识别串，防止将单个模糊叫号误拆分为两个任务。</summary>
        public static bool HasDistinctClosedTargets(string text, WatchTask first, WatchTask second)
        {
            if (!CanHandle(first) || !CanHandle(second)) return false;
            Match firstTarget = GetTarget(first);
            Match secondTarget = GetTarget(second);
            if (!firstTarget.Success || !secondTarget.Success) return false;
            List<Number> candidates = Extract(text);
            for (int i = 0; i < candidates.Count; i++)
            {
                if (!IsClosedExact(candidates[i], first, firstTarget)) continue;
                for (int j = 0; j < candidates.Count; j++)
                {
                    if (i != j && IsClosedExact(candidates[j], second, secondTarget)) return true;
                }
            }
            return false;
        }
        static bool IsClosedExact(Number number, WatchTask task, Match target)
        {
            return !number.IsContextualNonIdentifier(task) &&
                (number.IsRightBoundaryClosed || (task.Category == TaskCategory.QUEUE_NUMBER && number.HasCallAction)) &&
                number.Prefix == target.Groups[1].Value.ToUpperInvariant() &&
                DigitsEquivalent(number.Digits, target.Groups[2].Value) &&
                number.Suffix == target.Groups[3].Value.ToUpperInvariant();
        }
        public static bool HasConflictingNumber(string text, WatchTask task)
        {
            Match t = GetTarget(task);
            if (!t.Success) return false;
            string targetPrefix = t.Groups[1].Value.ToUpperInvariant(), targetDigits = t.Groups[2].Value;
            foreach (Number n in Extract(text))
                if (!n.IsContextualNonIdentifier(task) && (n.Prefix.Length == 0 || n.Prefix == targetPrefix) && !DigitsEquivalent(n.Digits, targetDigits)) return true;
            return false;
        }
        /// <summary>兼容双字母前缀（如 MU5101）只听清或吞音错位一位字母时转入人工核对，单字母任务严格互斥。</summary>
        private static bool IsPartialTwoLetterPrefix(string spokenPrefix, string targetPrefix, int targetDigitsLength)
        {
            if (targetPrefix.Length != 2) return false;
            if (spokenPrefix.Length == 1) return targetPrefix[0] == spokenPrefix[0] || targetPrefix[1] == spokenPrefix[0];
            return spokenPrefix.Length == 2 && targetDigitsLength >= 3 &&
                (targetPrefix[0] == spokenPrefix[0] || targetPrefix[1] == spokenPrefix[1]);
        }
        // “请38号顾客到A38号柜台” contains a perfect A38, but only as a destination.
        // A separate exact customer mention in the same sentence still takes precedence.
        static bool OnlyNamesPlace(List<Number> numbers, WatchTask task, string prefix, string digits, string suffix)
        {
            if (task.Category != TaskCategory.QUEUE_NUMBER) return false;
            bool place = false;
            foreach (Number n in numbers) {
                if (n.Prefix != prefix || n.Suffix != suffix || !DigitsEquivalent(n.Digits, digits)) continue;
                if (n.IsQueuePlace) place = true;
                else if (!n.IsContextualNonIdentifier(task) && (n.IsRightBoundaryClosed || n.HasCallEvidence)) return false;
            }
            return place;
        }
        internal static bool OnlyNamesPlace(string text, WatchTask task)
        {
            if (task.Category != TaskCategory.QUEUE_NUMBER || string.IsNullOrEmpty(text)) return false;
            Match t = GetTarget(task);
            return t.Success && OnlyNamesPlace(Extract(text), task, t.Groups[1].Value.ToUpperInvariant(),
                t.Groups[2].Value, t.Groups[3].Value.ToUpperInvariant());
        }

        static Match StrictQueueTarget(WatchTask task)
        {
            if (task.Category != TaskCategory.QUEUE_NUMBER) return null;
            Match target = GetTarget(task);
            if (!target.Success || target.Groups[1].Length > 1 || target.Groups[2].Length < 2 ||
                target.Groups[3].Length != 0) return null;
            return target;
        }

        // Keep the legacy recognizer scores for replays. Live queue dispatch needs the
        // complete unprompted ticket before it can even ask the listener to confirm.
        internal static PinyinFuzzyMatcher.MatchResult LiveQueue(PinyinFuzzyMatcher.MatchResult match)
        {
            if (match == null) return null;
            WatchTask task = match.Task;
            Match t = StrictQueueTarget(task);
            if (t == null) return match;
            string prefix = t.Groups[1].Value.ToUpperInvariant();
            bool found = false;
            foreach (Number n in Extract(match.MatchedSnippet ?? "")) {
                if (n.IsContextualNonIdentifier(task) || n.Prefix != prefix || n.Suffix.Length != 0 ||
                    n.Digits != t.Groups[2].Value) continue;
                if (n.HasCallEvidence && !n.IsDirectedFragment) return match;
                found = true;
            }
            if (!found) return null;
            float score = Math.Min(match.Confidence, Math.Min(.80f, task.HighThreshold - .01f));
            if (score < task.FuzzyThreshold) return null;
            return new PinyinFuzzyMatcher.MatchResult { Task=task, MatchedSnippet=match.MatchedSnippet,
                Confidence=score, Level=MatchLevel.FUZZY_SUSPECT };
        }

        static bool ReviewableCall(Number n, WatchTask task)
        {
            return !n.IsContextualNonIdentifier(task) && !n.IsDirectedFragment &&
                (n.IsRightBoundaryClosed || n.HasCallEvidence);
        }

        internal static bool AcceptsAlternative(string text, WatchTask task, bool strictQueue)
        {
            if (!strictQueue || StrictQueueTarget(task) == null) return HasClosedTargetBoundary(text, task);
            return AcceptsQueueReview("", text, task);
        }

        // Secondary decoders may request a manual check, but cannot supply a missing
        // letter from the watch list or turn an explicit "第38号" into "D38".
        internal static bool AcceptsQueueReview(string primary, string reviewed, WatchTask task, bool consensus = false)
        {
            Match target = StrictQueueTarget(task);
            if (target == null) return true;
            string prefix = target.Groups[1].Value.ToUpperInvariant(), digits = target.Groups[2].Value;
            Predicate<Number> complete = n => ReviewableCall(n, task) && n.Prefix == prefix &&
                n.Digits == digits && n.Suffix.Length == 0;
            if (!Extract(reviewed).Exists(complete)) return false;
            if (string.IsNullOrWhiteSpace(primary)) return true;

            // An independent complete call in the same sentence takes precedence.
            var spoken = Extract(primary);
            if (spoken.Exists(complete)) return true;
            if (OnlyNamesPlace(spoken, task, prefix, digits, "")) return false;
            if (consensus && HasConflictingIdentifier(primary, task)) return false;
            foreach (var n in spoken) {
                // "第38号" conflicts with D38 even if the action that follows is unknown.
                // A floor or window by itself is not a competing call.
                if (prefix.Length != 0 && n.IsBareCall && !n.IsContextualNonIdentifier(task)) return false;
                if (!ReviewableCall(n, task)) continue;
                if (n.Prefix == prefix && n.Digits != digits && DigitsEquivalent(n.Digits, digits)) return false;
            }
            return true;
        }

        public static bool HasConflictingIdentifier(string text, WatchTask task)
        {
            Match t = GetTarget(task);
            if (!t.Success) return false;
            string prefix = t.Groups[1].Value.ToUpperInvariant(), digits = t.Groups[2].Value, suffix = t.Groups[3].Value.ToUpperInvariant();
            var numbers = Extract(text);
            if (OnlyNamesPlace(numbers, task, prefix, digits, suffix)) return true;
            bool hasCandidate = false;
            foreach (Number n in numbers)
            {
                if (n.IsContextualNonIdentifier(task)) continue;
                hasCandidate = true;
                if (DigitsEquivalent(n.Digits, digits) && (n.Prefix.Length == 0 || n.Prefix == prefix || IsPartialTwoLetterPrefix(n.Prefix, prefix, digits.Length)) && (n.Suffix.Length == 0 || n.Suffix == suffix))
                    return false;
            }
            return hasCandidate;
        }
        public static PinyinFuzzyMatcher.MatchResult MatchNumber(string text, WatchTask task)
        {
            Match t = GetTarget(task);
            if (!t.Success) return null;
            string prefix = t.Groups[1].Value.ToUpperInvariant(), digits = t.Groups[2].Value, suffix = t.Groups[3].Value.ToUpperInvariant();
            var numbers = Extract(text);
            if (OnlyNamesPlace(numbers, task, prefix, digits, suffix)) return null;
            PinyinFuzzyMatcher.MatchResult best = null;
            foreach (Number n in numbers)
            {
                if (n.IsContextualNonIdentifier(task)) continue;
                if ((n.Prefix.Length > 0 && n.Prefix != prefix && !IsPartialTwoLetterPrefix(n.Prefix, prefix, digits.Length)) || (n.Suffix.Length > 0 && n.Suffix != suffix)) continue;
                float score;
                if (DigitsEquivalent(n.Digits, digits)) score = n.Prefix == prefix && n.Suffix == suffix ? 1f : .82f;
                else
                {
                    if (n.Digits.Length != digits.Length || n.Prefix != prefix) continue;
                    int different = 0;
                    for (int i = 0; i < digits.Length; i++) if (n.Digits[i] != digits[i]) different++;
                    if (different != 1) continue;
                    score = .75f;
                }
                if (task.Category == TaskCategory.QUEUE_NUMBER && n.IsDirectedFragment)
                    score = Math.Min(score, Math.Min(.80f, task.HighThreshold - .01f));
                if (score < task.FuzzyThreshold) continue;
                if (best == null || score > best.Confidence) best = new PinyinFuzzyMatcher.MatchResult {
                    Task = task, Confidence = score, MatchedSnippet = text.Trim(),
                    Level = score >= task.HighThreshold && !task.ManualReviewOnly ? MatchLevel.HIGH_CONFIDENCE : MatchLevel.FUZZY_SUSPECT
                };
            }
            return best;
        }
        public static string ParseChineseNumber(string raw)
        {
            if (Regex.IsMatch(raw, "^[0-9]+$")) return raw;
            if (Regex.IsMatch(raw, "[0-9]")) return null;
            const string chars = "零〇幺一二两三四五六七八九";
            int[] values = { 0,0,1,1,2,2,3,4,5,6,7,8,9 };
            if (raw.IndexOfAny(new[]{'十','百','千','万'}) < 0)
            {
                var text = new System.Text.StringBuilder();
                foreach (char c in raw) { int i = chars.IndexOf(c); if (i < 0) return null; text.Append(values[i]); }
                return text.ToString();
            }
            int leadingZeros = 0;
            while (leadingZeros < raw.Length && (raw[leadingZeros] == '零' || raw[leadingZeros] == '〇')) leadingZeros++;
            string body = raw.Substring(leadingZeros);
            if (body.Length == 0) return null;
            string normalized = Regex.Replace(body, @"([十百千万])\1+", "$1");
            normalized = Regex.Replace(normalized, @"(十[一二三四五六七八九])\1+$", "$1");
            normalized = Regex.Replace(normalized, @"([百千万][零〇])([一二两三四五六七八九])\2+$", "$1$2");
            if (Regex.IsMatch(normalized, "[百千万][一二两三四五六七八九]$|[一二两三四五六七八九]{2}|^[零〇]|[零〇]$")) return null;
            int total = 0, section = 0, current = 0, previousUnit = 10000;
            foreach (char c in normalized)
            {
                int i = chars.IndexOf(c);
                if (i >= 0) { current = values[i]; continue; }
                int unit = c == '十' ? 10 : c == '百' ? 100 : c == '千' ? 1000 : c == '万' ? 10000 : 0;
                if (unit == 0) return null;
                if (unit == 10000) { if (total != 0) return null; total += Math.Max(1, section + current) * unit; section = 0; previousUnit = 10000; }
                else { if (unit >= previousUnit) return null; previousUnit = unit; section += Math.Max(1, current) * unit; }
                current = 0;
            }
            string parsed = (total + section + current).ToString(System.Globalization.CultureInfo.InvariantCulture);
            return leadingZeros > 0 ? new string('0', leadingZeros) + parsed : parsed;
        }
    }
}
