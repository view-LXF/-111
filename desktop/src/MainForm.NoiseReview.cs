using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Text.RegularExpressions;
using System.Threading;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        sealed class SupplementaryRequest
        {
            public short[] Raw;
            public string Primary;
            public List<WatchTask> Tasks;
            public HashSet<string> NotifiedTaskIds;
            public long Session, EndSample, Generation, QueuedAt;
            public bool UseDialect, UseNoise;
        }

        static readonly Regex PunctuationCompactRx = new Regex(@"[\s，。！？、,.!?:：；;]+", RegexOptions.Compiled);
        readonly BoundedReviewQueue<SupplementaryRequest> _reviewQueue =
            new BoundedReviewQueue<SupplementaryRequest>(2, delegate(SupplementaryRequest req) {
                if (req != null && req.Raw != null) Array.Clear(req.Raw, 0, req.Raw.Length);
            });

        static long MonotonicMs() { return Stopwatch.GetTimestamp() * 1000 / Stopwatch.Frequency; }

        List<WatchTask> SnapshotActiveTasks()
        {
            var result = new List<WatchTask>(); long now = NowMs();
            lock (_tasks) foreach (var task in _tasks)
            {
                if (!task.IsActive || task.IsExpired(now)) continue;
                result.Add(new WatchTask
                {
                    Id = task.Id, Keyword = task.Keyword, Category = task.Category, IsActive = true,
                    CreatedAtMs = task.CreatedAtMs, ExpiresAtMs = task.ExpiresAtMs, HighThreshold = task.HighThreshold,
                    FuzzyThreshold = task.FuzzyThreshold, ManualReviewOnly = task.ManualReviewOnly
                });
            }
            return result;
        }

        void ScheduleSupplementaryReview(CaptureFrame frame, long start, string primary, IList<WatchTask> tasks, HashSet<string> notifiedTaskIds)
        {
            if (!_isMonitoring || frame.Session != Interlocked.Read(ref _session)) return;
            var currentTasks = new List<WatchTask>(tasks);
            var numeric = new List<WatchTask>();
            bool hasUnnotifiedNumeric = false;
            foreach (var task in currentTasks)
            {
                if (QueueNumberMatcher.CanHandle(task))
                {
                    if (numeric.Count < 8) numeric.Add(task);
                    if (notifiedTaskIds == null || !notifiedTaskIds.Contains(task.Id)) hasUnnotifiedNumeric = true;
                }
            }
            long now = MonotonicMs();
            bool doDialect = _dialectReviewEnabled && _dialectReady && currentTasks.Count > 0;
            bool doNoise = _noiseReviewEnabled && hasUnnotifiedNumeric && (now - Interlocked.Read(ref _lastNoiseReviewMs) >= 8000);
            if (!doDialect && !doNoise) return;

            var raw = _audioBuffer.ReadRange(Math.Max(start, frame.End - 120000), frame.End);
            if (raw.Length < 8000) { Array.Clear(raw, 0, raw.Length); return; }

            var request = new SupplementaryRequest
            {
                Raw = raw,
                Primary = primary ?? "",
                Tasks = currentTasks,
                NotifiedTaskIds = notifiedTaskIds != null ? new HashSet<string>(notifiedTaskIds, StringComparer.Ordinal) : new HashSet<string>(StringComparer.Ordinal),
                Session = frame.Session,
                EndSample = frame.End,
                Generation = Interlocked.Read(ref _noiseReviewGeneration),
                QueuedAt = now,
                UseDialect = doDialect,
                UseNoise = doNoise
            };
            var worker = _reviewQueue.Offer(request);
            if (worker == null) return;

            ThreadPool.QueueUserWorkItem(delegate
            {
                var next = worker.First;
                try
                {
                    while (!_closing && next != null)
                    {
                        var current = next;
                        try { RunSupplementaryReview(current); }
                        catch (Exception error)
                        {
                            if (current.Session == Interlocked.Read(ref _session) && !_closing)
                                ShowError("辅助识别暂不可用，实时监听继续：" + error.Message);
                        }
                        finally
                        {
                            if (current.Raw != null) Array.Clear(current.Raw, 0, current.Raw.Length);
                        }
                        next = _reviewQueue.Next(worker.Token);
                    }
                }
                finally
                {
                    if (next != null && next.Raw != null) Array.Clear(next.Raw, 0, next.Raw.Length);
                    _reviewQueue.Abort(worker.Token);
                }
            });
        }

        bool IsReviewStillRelevant(SupplementaryRequest req)
        {
            return !_closing && _isMonitoring &&
                req.Session == Interlocked.Read(ref _session) &&
                req.Generation == Interlocked.Read(ref _noiseReviewGeneration) &&
                MonotonicMs() - req.QueuedAt <= 12000;
        }

        void RunSupplementaryReview(SupplementaryRequest req)
        {
            if (!IsReviewStillRelevant(req)) return;
            var handled = new HashSet<string>(req.NotifiedTaskIds, StringComparer.Ordinal);

            if (req.UseDialect && _dialectReviewEnabled && _dialectReady)
            {
                Interlocked.Increment(ref _dialectAttempts);
                string dialectText = "";
                try { dialectText = _dialect.Transcribe(req.Raw); }
                catch (Exception error)
                {
                    if (IsReviewStillRelevant(req)) ShowError("方言辅助识别暂不可用，其他识别继续：" + error.Message);
                }
                if (IsReviewStillRelevant(req) && !string.IsNullOrWhiteSpace(dialectText))
                {
                    if (PunctuationCompactRx.Replace(dialectText, "") != PunctuationCompactRx.Replace(req.Primary, ""))
                    {
                        string refSub = "方言参考：" + dialectText;
                        Ui(delegate
                        {
                            if (IsReviewStillRelevant(req) && _dialectReviewEnabled)
                            {
                                AddSubtitle(refSub, LiveSource);
                                PushFullState(false);
                            }
                        });
                    }
                    var match = DialectReviewPolicy.Choose(req.Primary, dialectText, req.Tasks, NowMs(), handled);
                    if (match != null && IsReviewStillRelevant(req))
                    {
                        var clip = (short[])req.Raw.Clone();
                        Ui(delegate
                        {
                            if (IsReviewStillRelevant(req) && _dialectReviewEnabled && _tracker.ClaimSupplementary(match.Task.Id, req.EndSample))
                            {
                                DispatchAlert(match, clip, LiveSource, "方言辅助识别，仅供核对");
                                Interlocked.Increment(ref _dialectMatches);
                                PushFullState(false);
                            }
                            else
                            {
                                Array.Clear(clip, 0, clip.Length);
                            }
                        });
                        handled.Add(match.Task.Id);
                    }
                }
            }

            var numeric = new List<WatchTask>();
            bool needNoise = false;
            foreach (var task in req.Tasks)
            {
                if (QueueNumberMatcher.CanHandle(task))
                {
                    if (numeric.Count < 8) numeric.Add(task);
                    if (!handled.Contains(task.Id)) needNoise = true;
                }
            }
            if (req.UseNoise && needNoise && _noiseReviewEnabled && IsReviewStillRelevant(req))
            {
                long now = MonotonicMs();
                if (now - Interlocked.Read(ref _lastNoiseReviewMs) >= 8000 && Interlocked.CompareExchange(ref _noiseReviewBusy, 1, 0) == 0)
                {
                    Interlocked.Exchange(ref _lastNoiseReviewMs, now);
                    Interlocked.Increment(ref _noiseReviewAttempts);
                    Ui(delegate { PushFullState(false); });
                    try
                    {
                        var review = NoiseReviewPipeline.Run(req.Primary, req.Raw, numeric, NowMs(), _vosk.TranscribePrimaryPcm, _vosk.TranscribePrimaryAlternatives);
                        var match = review.Match;
                        if (match != null && !handled.Contains(match.Task.Id) && MonotonicMs() - now <= 6000 && IsReviewStillRelevant(req))
                        {
                            var clip = (short[])req.Raw.Clone();
                            Ui(delegate
                            {
                                if (IsReviewStillRelevant(req) && _noiseReviewEnabled && _tracker.ClaimSupplementary(match.Task.Id, req.EndSample))
                                {
                                    DispatchAlert(match, clip, LiveSource, review.Path == "consensus" ? "候选结果复核，仅供核对" : "降噪复核，仅供核对");
                                    Interlocked.Increment(ref _noiseReviewMatches);
                                    PushFullState(false);
                                }
                                else Array.Clear(clip, 0, clip.Length);
                            });
                        }
                    }
                    catch (Exception error)
                    {
                        if (IsReviewStillRelevant(req)) ShowError("降噪复核暂不可用，实时监听继续：" + error.Message);
                    }
                    finally
                    {
                        Interlocked.Exchange(ref _noiseReviewBusy, 0);
                        Ui(delegate { PushFullState(false); });
                    }
                }
            }
        }

    }
}
