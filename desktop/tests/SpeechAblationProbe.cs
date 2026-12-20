using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;
using System.Security.Cryptography;
using System.Web.Script.Serialization;

namespace EchoGuardDesktop
{
    /// <summary>
    /// 四级策略消融，采用客户端 50ms 帧、远场增强、300ms 预卷与先导唤醒策略。
    /// </summary>
    public static class SpeechAblationProbe
    {
        sealed class SampleSpec
        {
            public string Id;
            public string Dataset;
            public string Voice;
            public string Kind; // pos_clean | pos_noisy | neg_confusion | neg_everyday
            public string Target;
            public TaskCategory Category;
            public string WavPath;
            public float SnrDb;
        }

        sealed class BucketStats
        {
            public string Name;
            public int Total;
            public int AutoAlert;
            public int ManualReview;
            public int Missed;
            public int FalseInterruptAuto;
            public int FalseReview;
            public int TrueReject;
        }

        static short[] LoadWav16kMono(string path)
        {
            using (var br = new BinaryReader(File.OpenRead(path)))
            {
                if (br.BaseStream.Length < 12 || Encoding.ASCII.GetString(br.ReadBytes(4)) != "RIFF") return null;
                br.ReadInt32();
                if (Encoding.ASCII.GetString(br.ReadBytes(4)) != "WAVE") return null;
                int channels = 1, rate = 16000, bits = 16;
                byte[] rawData = null;
                while (br.BaseStream.Position + 8 <= br.BaseStream.Length)
                {
                    string id = Encoding.ASCII.GetString(br.ReadBytes(4));
                    int sz = br.ReadInt32();
                    if (sz < 0 || sz > br.BaseStream.Length - br.BaseStream.Position) break;
                    long next = br.BaseStream.Position + sz + (sz & 1);
                    if (id == "fmt " && sz >= 16)
                    {
                        br.ReadInt16();
                        channels = br.ReadInt16();
                        rate = br.ReadInt32();
                        br.ReadInt32();
                        br.ReadInt16();
                        bits = br.ReadInt16();
                    }
                    else if (id == "data")
                    {
                        rawData = br.ReadBytes(sz);
                    }
                    br.BaseStream.Position = next;
                }
                if (rawData == null || bits != 16 || channels <= 0) return null;
                int frameCount = rawData.Length / (2 * channels);
                var mono = new short[frameCount];
                for (int i = 0; i < frameCount; i++)
                {
                    int sum = 0;
                    for (int c = 0; c < channels; c++)
                        sum += BitConverter.ToInt16(rawData, (i * channels + c) * 2);
                    mono[i] = (short)(sum / channels);
                }
                if (rate == 16000 || mono.Length <= 1) return mono;
                int outLen = (int)Math.Max(1, Math.Round((double)mono.Length * 16000.0 / rate));
                var resampled = new short[outLen];
                for (int i = 0; i < outLen; i++)
                {
                    double pos = (double)i * rate / 16000.0;
                    int idx = (int)Math.Floor(pos);
                    double frac = pos - idx;
                    int nextIdx = Math.Min(mono.Length - 1, idx + 1);
                    resampled[i] = (short)Math.Round(mono[idx] * (1.0 - frac) + mono[nextIdx] * frac);
                }
                return resampled;
            }
        }

        static short[] AddSyntheticCrowdNoise(short[] clean, float snrDb, int seed)
        {
            double speechSq = 0.0;
            int activeCount = 0;
            foreach (short s in clean)
            {
                if (Math.Abs((int)s) > 220)
                {
                    speechSq += (double)s * s;
                    activeCount++;
                }
            }
            if (activeCount == 0 || clean.Length == 0) return (short[])clean.Clone();
            double speechRms = Math.Sqrt(speechSq / activeCount);
            double desiredNoiseRms = speechRms / Math.Pow(10.0, snrDb / 20.0);

            var rng = new Random(seed);
            var rawNoise = new double[clean.Length];
            double b0 = 0, b1 = 0, b2 = 0, sumSq = 0;
            for (int i = 0; i < clean.Length; i++)
            {
                double white = rng.NextDouble() * 2.0 - 1.0;
                // 模拟中低频食堂混响粉红噪声 + 周期人声包络调制
                b0 = 0.96 * b0 + white * 0.18;
                b1 = 0.85 * b1 + white * 0.25;
                b2 = 0.55 * b2 + white * 0.35;
                double env = 0.72 + 0.28 * Math.Sin(2.0 * Math.PI * 1.8 * i / 16000.0);
                double nVal = (b0 * 0.45 + b1 * 0.35 + b2 * 0.20) * env;
                rawNoise[i] = nVal;
                sumSq += nVal * nVal;
            }
            double scale = desiredNoiseRms / Math.Max(1e-6, Math.Sqrt(sumSq / clean.Length));
            var outPcm = new short[clean.Length];
            for (int i = 0; i < clean.Length; i++)
            {
                double mixed = clean[i] + rawNoise[i] * scale;
                if (mixed > short.MaxValue) mixed = short.MaxValue;
                if (mixed < short.MinValue) mixed = short.MinValue;
                outPcm[i] = (short)Math.Round(mixed);
            }
            return outPcm;
        }

        static short[] PadWithAmbientSilence(short[] cleanSpeech, short[] finalSpeech, int preMs, int postMs, int seed, out int headSample, out int endSample)
        {
            int preSamples = preMs * 16;
            int postSamples = postMs * 16;
            int firstVoice = 0;
            while (firstVoice < cleanSpeech.Length - 1 && Math.Abs((int)cleanSpeech[firstVoice]) <= 350) firstVoice++;
            int lastVoice = cleanSpeech.Length - 1;
            while (lastVoice > firstVoice && Math.Abs((int)cleanSpeech[lastVoice]) <= 350) lastVoice--;
            headSample = preSamples + firstVoice;
            endSample = preSamples + lastVoice + 1;
            var total = new short[preSamples + finalSpeech.Length + postSamples];
            var rng = new Random(seed + 1009);
            // 写入极低本底噪声（约 -60 dBFS），真实模拟物理等待空隙而不触发 VAD
            for (int i = 0; i < total.Length; i++)
                total[i] = (short)rng.Next(-28, 29);
            Array.Copy(finalSpeech, 0, total, preSamples, finalSpeech.Length);
            return total;
        }

        static bool BaselineSubstringHit(string transcript, WatchTask task)
        {
            if (string.IsNullOrEmpty(transcript)) return false;
            string kw = (task.Keyword ?? "").Trim().ToUpperInvariant().Replace("检票口", "").Replace("登机口", "");
            string up = transcript.ToUpperInvariant();
            if (up.Contains(kw)) return true;

            string digits = Regex.Replace(kw, "[^0-9]", "");
            if (digits.Length == 0) return false;
            string norm = QueueNumberMatcher.NormalizeContextualHomophones(transcript);
            foreach (Match m in Regex.Matches(norm, "[0-9零〇幺一二两三四五六七八九十百千万]+"))
            {
                string parsed = QueueNumberMatcher.ParseChineseNumber(m.Value);
                if (parsed == null) continue;
                // 朴素子串基线：缺少严格前导前缀与长度边界守卫，故可能误命中更长数字或纯数字子串
                if (parsed.Contains(digits) || parsed == digits.TrimStart('0'))
                    return true;
            }
            return false;
        }

        static int RankOutcome(string outcome)
        {
            return outcome == "AUTO" ? 2 : outcome == "REVIEW" ? 1 : 0;
        }

        static string AudioSha256(string path)
        {
            using (var stream = File.OpenRead(path))
            using (var sha = SHA256.Create())
                return BitConverter.ToString(sha.ComputeHash(stream)).Replace("-", "").ToLowerInvariant();
        }

        static void RecordOutcome(BucketStats stats, string kind, string outcome)
        {
            stats.Total++;
            bool isPos = kind.StartsWith("pos", StringComparison.Ordinal);
            if (isPos)
            {
                if (outcome == "AUTO") stats.AutoAlert++;
                else if (outcome == "REVIEW") stats.ManualReview++;
                else stats.Missed++;
            }
            else
            {
                if (outcome == "AUTO") stats.FalseInterruptAuto++;
                else if (outcome == "REVIEW") stats.FalseReview++;
                else stats.TrueReject++;
            }
        }

        static double Percentile(List<double> sorted, double q)
        {
            if (sorted.Count == 0) return 0.0;
            int idx = (int)Math.Floor((sorted.Count - 1) * q);
            return Math.Round(sorted[Math.Max(0, Math.Min(sorted.Count - 1, idx))], 1);
        }

        static object BucketToDict(BucketStats s)
        {
            return new Dictionary<string, object> {
                {"total", s.Total},
                {"auto_alert", s.AutoAlert},
                {"manual_review", s.ManualReview},
                {"missed", s.Missed},
                {"false_interrupt_auto", s.FalseInterruptAuto},
                {"false_review", s.FalseReview},
                {"true_reject", s.TrueReject}
            };
        }

        public static int Main(string[] args)
        {
            if (args.Length < 4 || args.Length > 5 || (args.Length == 5 && args[4] != "--strict-queue"))
            {
                Console.Error.WriteLine("Usage: SpeechAblationProbe <projectRoot> <runtimeBinDir> <manifestTsv> <outputJson> [--strict-queue]");
                return 1;
            }
            // Keep four-argument benchmarks comparable. Both modes use the probe's
            // fixed timing budget and decoder order, not live microphone scheduling.
            bool strictQueue = args.Length == 5;
            string root = args[0], binDir = args[1], manifestPath = args[2], outJson = args[3];
            PinyinFuzzyMatcher.LoadPinyinDictionary(Path.Combine(root, "desktop/assets/pinyin_map.txt"));

            var specs = new List<SampleSpec>();
            foreach (string line in File.ReadAllLines(manifestPath, Encoding.UTF8))
            {
                if (string.IsNullOrWhiteSpace(line) || line.StartsWith("#")) continue;
                var f = line.Split('\t');
                specs.Add(new SampleSpec {
                    Id = f[0],
                    Dataset = f[1],
                    Voice = f[2],
                    Kind = f[3],
                    Target = f[4],
                    Category = (TaskCategory)Enum.Parse(typeof(TaskCategory), f[5]),
                    WavPath = f[6],
                    SnrDb = float.Parse(f[7], CultureInfo.InvariantCulture)
                });
            }

            string[] stratNames = {
                "S1_Baseline_Substring",
                "S2_Boundary_Retraction",
                "S3_Hotword_Biased_Gated",
                "S4_Full_With_NoiseReview"
            };
            var byDataset = new Dictionary<string, Dictionary<string, BucketStats>>();
            var overall = new Dictionary<string, Dictionary<string, BucketStats>>();
            var sampleRecords = new List<Dictionary<string, object>>();

            var preFixedList = new List<double>();
            var preAdaptList = new List<double>();
            var detectEndList = new List<double>();
            var dispatchEndList = new List<double>();
            int headPreservedCount = 0;
            int headEvaluatedCount = 0;

            using (var engine = new NativeVoskEngine())
            using (var dialect = new DialectSpeechEngine())
            {
                engine.Initialize(binDir, Path.Combine(root, "app/src/main/assets/vosk-model-cn"));
                string dialectModelDir = Path.Combine(root, "app/src/main/assets/dolphin-dialect");
                if (Directory.Exists(dialectModelDir))
                    dialect.Initialize(Path.Combine(root, "desktop/dependencies"), dialectModelDir);
                int seedIdx = 0;
                foreach (var sp in specs)
                {
                    seedIdx++;
                    short[] cleanSpeech = LoadWav16kMono(sp.WavPath);
                    if (cleanSpeech == null || cleanSpeech.Length == 0)
                        throw new InvalidDataException("Invalid WAV for ablation: " + sp.WavPath);
                    short[] speech = sp.SnrDb < 50f ? AddSyntheticCrowdNoise(cleanSpeech, sp.SnrDb, 2026 + seedIdx * 17) : cleanSpeech;

                    int speechHead, speechEnd;
                    short[] padded = PadWithAmbientSilence(cleanSpeech, speech, 2000, 2200, seedIdx, out speechHead, out speechEnd);
                    var task = new WatchTask { Id = sp.Id, Keyword = sp.Target, Category = sp.Category };
                    var tasks = new List<WatchTask> { task };

                    engine.ResetRealtimeSession();
                    var gate = new TwoStageVadGate();
                    var t2 = new SpeechEventTracker(strictQueue);
                    var t3 = new SpeechEventTracker(strictQueue);
                    var booster = new FarFieldAudioBooster();
                    bool wasAwake = false;

                    bool s1Hit = false;
                    int s2High = 0, s2Fuzzy = 0;
                    int s3High = 0, s3Fuzzy = 0;
                    string lastPrimary = "", lastDisplay = "";
                    long s3TriggerSample = -1, s3DispatchSample = -1, s3AdaptStart = -1;
                    int instantWakeCount = 0;
                    long firstInstantWakeSample = -1;

                    for (int offset = 0; offset < padded.Length; offset += 800)
                    {
                        var frame = new short[800];
                        int n = Math.Min(800, padded.Length - offset);
                        Array.Copy(padded, offset, frame, 0, n);
                        long end = offset + 800;
                        float gain = booster.ProcessInPlace(frame, frame.Length);
                        bool spike;
                        bool wake = gate.Evaluate(frame, frame.Length, end * 1000 / 16000, out spike);
                        t2.NoteVoiceActivity(end, gate.IsEnergetic);
                        t3.NoteVoiceActivity(end, gate.IsEnergetic);

                        bool final = false;
                        PinyinFuzzyMatcher.MatchResult unused;
                        string disp = null, pri = "";
                        if (wake) {
                            short[] input = frame;
                            if (!wasAwake) {
                                int start = Math.Max(0, (int)end - 4800);
                                var rawWindow = new short[(int)end - start];
                                Array.Copy(padded, start, rawWindow, 0, Math.Min(rawWindow.Length, padded.Length - start));
                                input = FarFieldAudioBooster.BoostWindow(rawWindow, gain);
                            }
                            disp = engine.ProcessRealtimeFrame(input, input.Length, tasks, out final, out unused);
                            pri = engine.PrimaryText ?? "";
                        } else if (wasAwake) {
                            disp = engine.FlushRealtimeSession(tasks, out unused);
                            pri = engine.PrimaryText ?? "";
                            final = true;
                        }
                        if (!string.IsNullOrEmpty(pri)) lastPrimary = pri;
                        if (!string.IsNullOrEmpty(disp)) lastDisplay = disp;

                        // S1 基线：相同主识别文本上的朴素数字子串包含（无号码边界、无撤回）
                        if (!string.IsNullOrEmpty(pri) && BaselineSubstringHit(pri, task)) s1Hit = true;

                        // S2：仅主识别 + QueueNumberMatcher 号码边界 + SpeechEventTracker 撤回
                        t2.ReconcilePrimaryText(pri, final);
                        if (!string.IsNullOrEmpty(pri))
                        {
                            var m2 = PinyinFuzzyMatcher.MatchBest(pri, tasks);
                            if (m2 != null) t2.Offer(m2, end);
                        }
                        foreach (var c in t2.Advance(end, gate.IsEnergetic, final))
                            if (c.Match.Level == MatchLevel.HIGH_CONFIDENCE) s2High++; else s2Fuzzy++;

                        // S3：主识别 + 热词偏置与 SpeechMatchPolicy 门控 + SpeechEventTracker 撤回
                        t3.ReconcilePrimaryText(pri, final);
                        if (!string.IsNullOrEmpty(disp) && engine.LastMatches != null)
                        {
                            foreach (var m in engine.LastMatches)
                            {
                                t3.Offer(m, end);
                                if (m.Level == MatchLevel.HIGH_CONFIDENCE && s3TriggerSample < 0) s3TriggerSample = end;
                            }
                        }
                        if (!string.IsNullOrEmpty(disp) && wake) {
                            int count = t3.PollInstantWake(end).Count;
                            instantWakeCount += count;
                            if (count > 0 && firstInstantWakeSample < 0) firstInstantWakeSample = end;
                        }
                        foreach (var c in t3.Advance(end, gate.IsEnergetic, final))
                        {
                            if (c.Match.Level == MatchLevel.HIGH_CONFIDENCE)
                            {
                                s3High++;
                                if (s3DispatchSample < 0) { s3DispatchSample = end; s3AdaptStart = c.StartSample; }
                            }
                            else s3Fuzzy++;
                        }
                        wasAwake = wake;
                    }

                    // 结尾冲刷剩余音频状态
                    PinyinFuzzyMatcher.MatchResult tailUnused;
                    string tailDisp = engine.FlushRealtimeSession(tasks, out tailUnused);
                    string tailPri = engine.PrimaryText ?? "";
                    t2.ReconcilePrimaryText(tailPri, true);
                    if (!string.IsNullOrEmpty(tailPri))
                    {
                        lastPrimary = tailPri;
                        if (BaselineSubstringHit(tailPri, task)) s1Hit = true;
                        var m2 = PinyinFuzzyMatcher.MatchBest(tailPri, tasks);
                        if (m2 != null) t2.Offer(m2, padded.Length);
                    }
                    if (!string.IsNullOrEmpty(tailDisp)) lastDisplay = tailDisp;
                    foreach (var c in t2.Advance(padded.Length, false, true))
                        if (c.Match.Level == MatchLevel.HIGH_CONFIDENCE) s2High++; else s2Fuzzy++;

                    t3.ReconcilePrimaryText(tailPri, true);
                    if (engine.LastMatches != null)
                        foreach (var m in engine.LastMatches)
                        {
                            t3.Offer(m, padded.Length);
                            if (m.Level == MatchLevel.HIGH_CONFIDENCE && s3TriggerSample < 0) s3TriggerSample = padded.Length;
                        }
                    foreach (var c in t3.Advance(padded.Length, false, true))
                    {
                        if (c.Match.Level == MatchLevel.HIGH_CONFIDENCE)
                        {
                            s3High++;
                            if (s3DispatchSample < 0) { s3DispatchSample = padded.Length; s3AdaptStart = c.StartSample; }
                        }
                        else s3Fuzzy++;
                    }

                    // Fixed benchmark: noise first, then dialect within a shared 6 s budget.
                    // Live review uses dialect first and discards stale requests after 12 s.
                    int s4High = s3High, s4Fuzzy = s3Fuzzy;
                    string reviewedText = "";
                    var review = new NoiseReviewResult();
                    double reviewDecodeMs = 0;
                    if (s4High == 0 && s4Fuzzy == 0 && instantWakeCount == 0)
                    {
                        var reviewClock = System.Diagnostics.Stopwatch.StartNew();
                        review = NoiseReviewPipeline.Run(lastPrimary, speech, tasks, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                            engine.TranscribePrimaryPcm, engine.TranscribePrimaryAlternatives, strictQueue);
                        reviewDecodeMs = reviewClock.Elapsed.TotalMilliseconds;
                        reviewedText = review.ReviewedText;
                        if (review.Match != null && reviewDecodeMs <= 6000)
                        {
                            s4Fuzzy++;
                        }
                        else if (review.Match == null && dialect.IsReady && reviewDecodeMs < 6000)
                        {
                            string dialectText = dialect.Transcribe(speech);
                            var dMatch = DialectReviewPolicy.Choose(lastPrimary, dialectText, tasks, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), strictQueue: strictQueue);
                            reviewDecodeMs = reviewClock.Elapsed.TotalMilliseconds;
                            if (dMatch != null && reviewDecodeMs <= 6000)
                            {
                                review.Match = dMatch;
                                review.Path = "dialect";
                                reviewedText = dialectText;
                                s4Fuzzy++;
                            }
                        }
                    }

                    string r1 = s1Hit ? "AUTO" : "MISS";
                    string r2 = s2High > 0 ? "AUTO" : s2Fuzzy > 0 ? "REVIEW" : "MISS";
                    // Once a cue has interrupted the user, a later retraction cannot erase it.
                    string r3 = s3High > 0 || instantWakeCount > 0 ? "AUTO" : s3Fuzzy > 0 ? "REVIEW" : "MISS";
                    string r4 = s4High > 0 || instantWakeCount > 0 ? "AUTO" : s4Fuzzy > 0 ? "REVIEW" : "MISS";
                    string[] outcomes = { r1, r2, r3, r4 };

                    if (!byDataset.ContainsKey(sp.Dataset))
                    {
                        byDataset[sp.Dataset] = new Dictionary<string, BucketStats>();
                        foreach (var sn in stratNames) byDataset[sp.Dataset][sn] = new BucketStats { Name = sn };
                    }
                    string groupKey = sp.Kind.StartsWith("pos", StringComparison.Ordinal) ? "ALL_POSITIVE" : "ALL_NEGATIVE";
                    if (!overall.ContainsKey(groupKey))
                    {
                        overall[groupKey] = new Dictionary<string, BucketStats>();
                        foreach (var sn in stratNames) overall[groupKey][sn] = new BucketStats { Name = sn };
                    }
                    for (int si = 0; si < stratNames.Length; si++)
                    {
                        RecordOutcome(byDataset[sp.Dataset][stratNames[si]], sp.Kind, outcomes[si]);
                        RecordOutcome(overall[groupKey][stratNames[si]], sp.Kind, outcomes[si]);
                    }

                    // 记录 S5 时序指标与自适应裁剪效果
                    double? detMs = null, dispMs = null, fixPadMs = null, adaptPadMs = null;
                    if (s3High > 0 && s3TriggerSample > 0 && s3DispatchSample > 0 && s3AdaptStart >= 0 && sp.Kind.StartsWith("pos", StringComparison.Ordinal))
                    {
                        detMs = Math.Round((s3TriggerSample - speechEnd) * 1000.0 / 16000.0, 1);
                        dispMs = Math.Round((s3DispatchSample - speechEnd) * 1000.0 / 16000.0, 1);
                        long fixedStart = Math.Max(0, s3TriggerSample - 42400);
                        fixPadMs = Math.Round(Math.Max(0, speechHead - fixedStart) * 1000.0 / 16000.0, 1);
                        adaptPadMs = Math.Round(Math.Max(0, speechHead - s3AdaptStart) * 1000.0 / 16000.0, 1);
                        preFixedList.Add(fixPadMs.Value);
                        preAdaptList.Add(adaptPadMs.Value);
                        detectEndList.Add(detMs.Value);
                        dispatchEndList.Add(dispMs.Value);
                        headEvaluatedCount++;
                        if (s3AdaptStart <= speechHead + 800) headPreservedCount++;
                    }

                    sampleRecords.Add(new Dictionary<string, object> {
                        {"id", sp.Id}, {"dataset", sp.Dataset}, {"voice", sp.Voice}, {"kind", sp.Kind},
                        {"target", sp.Target}, {"snr_db", sp.SnrDb},
                        {"audio_file", Path.GetFileName(sp.WavPath)}, {"audio_sha256", AudioSha256(sp.WavPath)},
                        {"primary_transcript", lastPrimary}, {"display_transcript", lastDisplay}, {"reviewed_transcript", reviewedText},
                        {"review_path", review.Path}, {"raw_alternatives", review.RawAlternatives}, {"filtered_alternatives", review.FilteredAlternatives},
                        {"review_decode_ms", Math.Round(reviewDecodeMs, 1)}, {"review_deadline_ms", 6000},
                        {"S1", r1}, {"S2", r2}, {"S3", r3}, {"S4", r4},
                        {"instant_wake_count", instantWakeCount},
                        {"instant_wake_without_completed_auto", instantWakeCount > 0 && s3High == 0},
                        {"instant_wake_after_end_ms", firstInstantWakeSample < 0 ? (object)null : Math.Round((firstInstantWakeSample - speechEnd) * 1000.0 / 16000.0, 1)},
                        {"detect_after_end_ms", detMs}, {"dispatch_after_end_ms", dispMs},
                        {"fixed_pre_silence_ms", fixPadMs}, {"adaptive_pre_silence_ms", adaptPadMs}
                    });
                }
            }

            preFixedList.Sort(); preAdaptList.Sort(); detectEndList.Sort(); dispatchEndList.Sort();
            var datasetOut = new Dictionary<string, object>();
            foreach (var kv in byDataset)
            {
                var d = new Dictionary<string, object>();
                foreach (var sn in stratNames) d[sn] = BucketToDict(kv.Value[sn]);
                datasetOut[kv.Key] = d;
            }
            var overallOut = new Dictionary<string, object>();
            foreach (var kv in overall)
            {
                var d = new Dictionary<string, object>();
                foreach (var sn in stratNames) d[sn] = BucketToDict(kv.Value[sn]);
                overallOut[kv.Key] = d;
            }

            var report = new Dictionary<string, object> {
                {"scope", "Host synthesized TTS + deterministic +8dB ambient noise + built-in demo_clips; excludes physical phone mic, OS scheduling and Bluetooth latency"},
                {"sample_count", specs.Count},
                {"pipeline", new Dictionary<string, object> {
                    {"strict_queue", strictQueue}, {"review_budget_ms", 6000}, {"review_order", "noise_then_dialect"},
                    {"frame_samples", 800}, {"sample_rate", 16000}, {"far_field_booster", true},
                    {"gain_profile", "linear PCM; soft limiting only above magnitude 28000"},
                    {"wake_preroll_samples", 4800}, {"instant_wake_evaluated", true},
                    {"consensus_review", true}, {"dialect_supplementary_review", true}, {"max_unconditioned_alternatives", 3},
                    {"review_requires", "complete identifier with own boundary in raw and filtered alternatives; manual review only"},
                    {"automatic_interrupt_includes", "instant cue OR completed high-confidence event; retracted cues remain counted"}
                }},
                {"overall", overallOut},
                {"by_dataset", datasetOut},
                {"timing_and_preroll", new Dictionary<string, object> {
                    {"evaluated_auto_events", headEvaluatedCount},
                    {"utterance_head_preserved", headPreservedCount},
                    {"fixed_2650ms_pre_silence_p50_ms", Percentile(preFixedList, 0.5)},
                    {"adaptive_preroll_pre_silence_p50_ms", Percentile(preAdaptList, 0.5)},
                    {"detect_after_utterance_end_p50_ms", Percentile(detectEndList, 0.5)},
                    {"detect_after_utterance_end_p95_ms", Percentile(detectEndList, 0.95)},
                    {"dispatch_after_utterance_end_p50_ms", Percentile(dispatchEndList, 0.5)},
                    {"dispatch_after_utterance_end_p95_ms", Percentile(dispatchEndList, 0.95)}
                }},
                {"samples", sampleRecords}
            };

            var jsonText = new JavaScriptSerializer().Serialize(report);
            File.WriteAllText(outJson, jsonText, new UTF8Encoding(false));

            Console.WriteLine("ABLATION_EVALUATION samples=" + specs.Count + " json=" + outJson);
            foreach (var g in new[] { "ALL_POSITIVE", "ALL_NEGATIVE" })
            {
                if (!overall.ContainsKey(g)) continue;
                foreach (var sn in stratNames)
                {
                    var st = overall[g][sn];
                    Console.WriteLine(string.Format(CultureInfo.InvariantCulture,
                        "ABLATION group={0} strategy={1} total={2} auto={3} review={4} miss={5} false_auto={6} false_review={7} reject={8}",
                        g, sn, st.Total, st.AutoAlert, st.ManualReview, st.Missed, st.FalseInterruptAuto, st.FalseReview, st.TrueReject));
                }
            }
            Console.WriteLine(string.Format(CultureInfo.InvariantCulture,
                "TIMING_PREROLL events={0} head_preserved={1} fixed_pre_p50_ms={2} adapt_pre_p50_ms={3} detect_p50_ms={4} dispatch_p50_ms={5}",
                headEvaluatedCount, headPreservedCount, Percentile(preFixedList, 0.5), Percentile(preAdaptList, 0.5), Percentile(detectEndList, 0.5), Percentile(dispatchEndList, 0.5)));
            return 0;
        }
    }
}
