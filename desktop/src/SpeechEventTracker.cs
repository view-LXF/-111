using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace EchoGuardDesktop
{
    public sealed class SpeechEventTracker
    {
        readonly bool _strictQueue;
        public SpeechEventTracker() : this(false) { }
        public SpeechEventTracker(bool strictQueue) { _strictQueue = strictQueue; }

        static readonly Regex CleanRegex = new Regex(@"[^\u4e00-\u9fa5\u3007A-Za-z0-9]", RegexOptions.Compiled);
        public sealed class Completed {
            public PinyinFuzzyMatcher.MatchResult Match;
            public long StartSample, EndSample;
            public bool ReachedTimeLimit;
        }
        sealed class Pending {
            public PinyinFuzzyMatcher.MatchResult Match;
            public long Trigger, Start;
            public bool InstantNotified;
        }
        sealed class Previous { public long Sample; public int Rank; }
        readonly Dictionary<string,Pending> _pending = new Dictionary<string,Pending>();
        readonly Dictionary<string,Previous> _previous = new Dictionary<string,Previous>();
        readonly HashSet<string> _utteranceNotifiedTasks = new HashSet<string>(StringComparer.Ordinal);
        long _lastVoice;
        long _utteranceStart = -1;
        static int Rank(MatchLevel level) { return level == MatchLevel.HIGH_CONFIDENCE ? 2 : 1; }
        public void ReconcilePrimaryText(string text,bool final) {
            lock(this) {
                if (_pending.Count == 0) return;
                if (string.IsNullOrWhiteSpace(text)) {
                    // Keep any cues already sent, even if the final transcript is empty.
                    if (final) _pending.Clear();
                    return;
                }
                bool hasNumbers = !final && QueueNumberMatcher.Extract(text).Count > 0;
                int cleanedLen=CleanRegex.Replace(text,"").Length;
                foreach(var pair in new List<KeyValuePair<string,Pending>>(_pending)) {
                    var task = pair.Value.Match.Task;
                    if(QueueNumberMatcher.CanHandle(task)) {
                        var revised=QueueNumberMatcher.MatchNumber(text,task);
                        if (_strictQueue) revised = QueueNumberMatcher.LiveQueue(revised);
                        if (revised == null && (final || hasNumbers)) _pending.Remove(pair.Key);
                        else if (revised != null && (Rank(revised.Level) < Rank(pair.Value.Match.Level) ||
                            (_strictQueue && task.Category == TaskCategory.QUEUE_NUMBER && revised.Level == pair.Value.Match.Level)))
                            pair.Value.Match = revised;
                    } else {
                        var revisedList=PinyinFuzzyMatcher.MatchAll(text,new List<WatchTask>{task});
                        var revised=revisedList.Count>0?revisedList[0]:null;
                        int minLen=Math.Min(2,(task.Keyword??"").Trim().Length);
                        if (revised == null && (final || cleanedLen >= minLen)) _pending.Remove(pair.Key);
                        else if(revised!=null && Rank(revised.Level)<Rank(pair.Value.Match.Level))pair.Value.Match=revised;
                    }
                }
            }
        }
        public void NoteVoiceActivity(long end, bool energetic)
        {
            if (!energetic) return;
            lock (this)
            {
                if (_utteranceStart < 0 || (_pending.Count == 0 && end - _lastVoice > 9600))
                    _utteranceStart = Math.Max(0, end - 4000);
                _lastVoice = Math.Max(_lastVoice, end);
            }
        }
        public void Offer(PinyinFuzzyMatcher.MatchResult match, long end)
        {
            if (_strictQueue) match = QueueNumberMatcher.LiveQueue(match);
            if (match == null) return;
            lock (this)
            {
                Pending item;
                if (_pending.TryGetValue(match.Task.Id, out item))
                {
                    if (Rank(match.Level) >= Rank(item.Match.Level)) item.Match = match;
                    return;
                }
                Previous old;
                if (_previous.TryGetValue(match.Task.Id, out old) && end - old.Sample < 96000 && Rank(match.Level) <= old.Rank) return;
                long rawStart = Math.Max(0, end - 42400);
                long adaptedStart = (_utteranceStart >= 0 && end - _lastVoice <= 24000) ? Math.Max(rawStart, _utteranceStart) : rawStart;
                _pending[match.Task.Id] = new Pending { Match = match, Trigger = end, Start = adaptedStart };
                _lastVoice = Math.Max(_lastVoice, end);
            }
        }
        /// <summary>仅在目标号码自身后接明确边界词时先导唤醒；裸号和姓名等待完整事件，时间经过不能证明号码已结束。</summary>
        public List<PinyinFuzzyMatcher.MatchResult> PollInstantWake(long end)
        {
            lock (this)
            {
                var woken = new List<PinyinFuzzyMatcher.MatchResult>();
                foreach (var item in _pending.Values)
                {
                    if (item.InstantNotified || item.Match.Level != MatchLevel.HIGH_CONFIDENCE) continue;
                    bool locked = IsRightBoundaryLocked(item.Match);
                    if (locked)
                    {
                        item.InstantNotified = true;
                        if (_utteranceNotifiedTasks.Add(item.Match.Task.Id)) woken.Add(item.Match);
                    }
                }
                return woken;
            }
        }
        bool IsRightBoundaryLocked(PinyinFuzzyMatcher.MatchResult match)
        {
            return QueueNumberMatcher.HasClosedTargetBoundary(match.MatchedSnippet ?? "", match.Task, _strictQueue);
        }
        public List<Completed> Advance(long end, bool energetic, bool final)
        {
            lock (this)
            {
                if (energetic)
                {
                    if (_utteranceStart < 0 || (_pending.Count == 0 && end - _lastVoice > 9600))
                        _utteranceStart = Math.Max(0, end - 4000);
                    _lastVoice = Math.Max(_lastVoice, end);
                }
                var result = new List<Completed>();
                foreach (var pair in new List<KeyValuePair<string,Pending>>(_pending))
                {
                    bool limit = end - pair.Value.Trigger >= 41600, quiet = end - _lastVoice >= 8800;
                    if (!final && !limit && !quiet) continue;
                    var pending = pair.Value;
                    if (!final && _strictQueue && pending.Match.Task.Category == TaskCategory.QUEUE_NUMBER &&
                        QueueNumberMatcher.CanHandle(pending.Match.Task) && !IsRightBoundaryLocked(pending.Match)) {
                        // 等待句尾确认。识别器未返回终句时，过了环形缓存时限就丢弃该候选。
                        if (end - pending.Trigger >= CircularAudioBuffer.CapacitySamples) _pending.Remove(pair.Key);
                        continue;
                    }
                    result.Add(new Completed { Match = pair.Value.Match, StartSample = pair.Value.Start,
                        EndSample = Math.Max(pair.Value.Trigger, Math.Min(end, _lastVoice + 4000)),
                        ReachedTimeLimit = limit && !final && !quiet });
                    _utteranceNotifiedTasks.Add(pair.Key);
                    _previous[pair.Key] = new Previous { Sample = end, Rank = Rank(pair.Value.Match.Level) };
                    _pending.Remove(pair.Key);
                }
                if (_pending.Count == 0 && !energetic && end - _lastVoice > 9600)
                    _utteranceStart = -1;
                foreach (string key in new List<string>(_previous.Keys)) if (end - _previous[key].Sample > 960000) _previous.Remove(key);
                return result;
            }
        }
        public string PeekPendingKeyword()
        {
            lock (this)
            {
                Pending best = null;
                float bestScore = -1f;
                foreach (var item in _pending.Values)
                {
                    float sc = Rank(item.Match.Level) * 10f + item.Match.Confidence;
                    if (best == null || sc > bestScore) { best = item; bestScore = sc; }
                }
                return best != null ? best.Match.Task.Keyword : "";
            }
        }
        public HashSet<string> TakeUtteranceNotificationTaskIds() {
            lock(this) {
                var notified = new HashSet<string>(_utteranceNotifiedTasks, StringComparer.Ordinal);
                _utteranceNotifiedTasks.Clear();
                return notified;
            }
        }
        public bool TakeUtteranceNotificationState() {
            return TakeUtteranceNotificationTaskIds().Count > 0;
        }
        /// <summary>流式与补充复核共用单任务冷却窗，防止同一句段重复提醒同一目标。</summary>
        public bool ClaimSupplementary(string taskId, long endSample) {
            lock(this) {
                if(_pending.ContainsKey(taskId)) return false;
                Previous old;
                if(_previous.TryGetValue(taskId, out old) && (endSample <= old.Sample || endSample - old.Sample < 96000)) return false;
                _previous[taskId] = new Previous { Sample = endSample, Rank = Rank(MatchLevel.FUZZY_SUSPECT) };
                return true;
            }
        }
        public void Reset() { lock (this) { _pending.Clear(); _previous.Clear(); _lastVoice = 0; _utteranceStart = -1; _utteranceNotifiedTasks.Clear(); } }
    }
}
