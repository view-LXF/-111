using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace EchoGuardDesktop
{
    /// <summary>
    /// 离线方言辅助识别复核策略：结果封顶为 FUZZY_SUSPECT，仅建议人工核对，绝不自动打断背景音频。
    /// </summary>
    public static class DialectReviewPolicy
    {
        private static readonly Regex CompactRx = new Regex(@"[^\u4e00-\u9fa5\u3007A-Za-z0-9]", RegexOptions.Compiled);

        public static PinyinFuzzyMatcher.MatchResult Choose(
            string primary,
            string dialectText,
            IList<WatchTask> tasks,
            long nowMs,
            ISet<string> alreadyNotifiedTaskIds = null,
            bool strictQueue = true)
        {
            if (string.IsNullOrWhiteSpace(dialectText) || tasks == null || tasks.Count == 0) return null;
            var active = new List<WatchTask>();
            var notified = new List<WatchTask>();
            foreach (WatchTask t in tasks)
            {
                if (t == null || !t.IsActive || t.IsExpired(nowMs)) continue;
                active.Add(t);
                if (alreadyNotifiedTaskIds != null && alreadyNotifiedTaskIds.Contains(t.Id)) notified.Add(t);
            }
            if (active.Count == 0) return null;

            var candidates = new List<PinyinFuzzyMatcher.MatchResult>();
            var seenIds = new HashSet<string>(StringComparer.Ordinal);
            foreach (WatchTask task in active)
            {
                if (seenIds.Contains(task.Id)) continue;
                PinyinFuzzyMatcher.MatchResult match = null;
                if (QueueNumberMatcher.CanHandle(task))
                {
                    if (QueueNumberMatcher.HasConflictingIdentifier(primary ?? "", task))
                    {
                        bool separatelySpoken = !QueueNumberMatcher.HasConflictingNumber(primary ?? "", task) &&
                            AnyNotifiedDistinct(primary ?? "", dialectText, notified, task);
                        if (!separatelySpoken) continue;
                    }
                    if (strictQueue && !QueueNumberMatcher.AcceptsQueueReview(primary, dialectText, task)) continue;
                    var numMatch = QueueNumberMatcher.MatchNumber(dialectText, task);
                    if (numMatch != null && numMatch.Confidence >= 0.82f) match = numMatch;
                }
                else
                {
                    var textMatches = PinyinFuzzyMatcher.MatchAll(dialectText, new List<WatchTask> { task });
                    if (textMatches.Count > 0 && textMatches[0].Confidence >= 0.90f) match = textMatches[0];
                }
                if (match == null) continue;
                float score = Math.Min(match.Confidence, Math.Min(0.84f, task.HighThreshold - 0.01f));
                if (score < task.FuzzyThreshold) continue;
                seenIds.Add(task.Id);
                candidates.Add(new PinyinFuzzyMatcher.MatchResult
                {
                    Task = match.Task,
                    Confidence = score,
                    Level = MatchLevel.FUZZY_SUSPECT,
                    MatchedSnippet = match.MatchedSnippet
                });
            }

            PinyinFuzzyMatcher.MatchResult result = null;
            int unnotifiedCount = 0;
            foreach (var c in candidates)
            {
                if (alreadyNotifiedTaskIds != null && alreadyNotifiedTaskIds.Contains(c.Task.Id)) continue;
                result = c;
                unnotifiedCount++;
            }
            if (unnotifiedCount != 1 || result == null) return null;

            // 不允许因排除已提醒任务而把单个模糊叫号/姓名强行分配给另一候选任务
            foreach (var c in candidates)
            {
                if (alreadyNotifiedTaskIds != null && alreadyNotifiedTaskIds.Contains(c.Task.Id))
                {
                    if (!DistinctEvidence(dialectText, c.Task, result.Task)) return null;
                }
            }
            return result;
        }

        private static bool AnyNotifiedDistinct(string primary, string dialectText, List<WatchTask> notified, WatchTask task)
        {
            foreach (WatchTask n in notified)
            {
                if (QueueNumberMatcher.HasClosedTargetBoundary(primary, n) &&
                    QueueNumberMatcher.HasDistinctClosedTargets(dialectText, n, task))
                {
                    return true;
                }
            }
            return false;
        }

        private static bool DistinctEvidence(string text, WatchTask first, WatchTask second)
        {
            if (QueueNumberMatcher.CanHandle(first) && QueueNumberMatcher.CanHandle(second))
                return QueueNumberMatcher.HasDistinctClosedTargets(text, first, second);
            if (QueueNumberMatcher.CanHandle(first) || QueueNumberMatcher.CanHandle(second)) return false;

            string speech = CompactRx.Replace(text ?? "", "").ToLowerInvariant();
            string a = CompactRx.Replace(first.Keyword ?? "", "").ToLowerInvariant();
            string b = CompactRx.Replace(second.Keyword ?? "", "").ToLowerInvariant();
            if (a.Length == 0 || b.Length == 0) return false;

            int i = speech.IndexOf(a, StringComparison.Ordinal);
            while (i >= 0)
            {
                int j = speech.IndexOf(b, StringComparison.Ordinal);
                while (j >= 0)
                {
                    if (i + a.Length <= j || j + b.Length <= i) return true;
                    j = speech.IndexOf(b, j + 1, StringComparison.Ordinal);
                }
                i = speech.IndexOf(a, i + 1, StringComparison.Ordinal);
            }
            return false;
        }
    }
}
