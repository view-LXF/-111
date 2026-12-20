using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace EchoGuardDesktop
{
    public enum TaskCategory
    {
        QUEUE_NUMBER,
        STATION_GATE,
        PERSONAL_NAME,
        CUSTOM
    }

    public enum MatchLevel
    {
        HIGH_CONFIDENCE,
        FUZZY_SUSPECT,
        HAZARD_SIREN
    }

    public enum HazardDirection
    {
        LEFT,
        RIGHT,
        CENTER
    }

    /// <summary>
    /// 动态监听热词实体（支持到时自动销毁与误报阈值自适应上调）。
    /// </summary>
    public sealed class WatchTask
    {
        public string Id;
        public string Keyword;
        public TaskCategory Category;
        public bool IsActive = true;
        public long CreatedAtMs;
        public long? ExpiresAtMs;
        public float HighThreshold = 0.90f;
        public float FuzzyThreshold = 0.65f;
        public string Note = "";
        public bool ManualReviewOnly;

        public bool IsExpired(long nowMs)
        {
            return ExpiresAtMs.HasValue && nowMs >= ExpiresAtMs.Value;
        }

        public int? RemainingMinutes(long nowMs)
        {
            if (!ExpiresAtMs.HasValue) return null;
            long diff = ExpiresAtMs.Value - nowMs;
            if (diff <= 0) return 0;
            return (int)Math.Ceiling(diff / 60000.0);
        }

        public static string CategoryLabel(TaskCategory c)
        {
            switch (c)
            {
                case TaskCategory.QUEUE_NUMBER: return "取餐/叫号";
                case TaskCategory.STATION_GATE: return "车站/登机";
                case TaskCategory.PERSONAL_NAME: return "姓名常驻";
                default: return "自定义";
            }
        }

        public static int? DefaultTtlMinutes(TaskCategory c)
        {
            switch (c)
            {
                case TaskCategory.QUEUE_NUMBER: return 60;
                case TaskCategory.STATION_GATE: return 180;
                case TaskCategory.PERSONAL_NAME: return null;
                default: return 120;
            }
        }
    }

    /// <summary>
    /// 提醒事件实体与内存声学快照（原始带噪 PCM vs 512 点 STFT 谱减增强 PCM，严禁落盘）。
    /// </summary>
    public sealed class AlertEvent
    {
        public string Id;
        public string Title;
        public string MatchedTaskId;
        public string Keyword;
        public string Transcript;
        public float Confidence;
        public MatchLevel Level;
        public HazardDirection Direction = HazardDirection.CENTER;
        public string Provenance;
        public string ProcessingLabel = "";
        public long TimestampMs;
        public float SnrGainDb;
        public string FeedbackGiven = "";
        public string SuggestedNextKeyword = "";
        public TaskCategory SuggestedNextCategory = TaskCategory.STATION_GATE;
        public short[] RawPcm;
        public short[] EnhancedPcm;
    }

    /// <summary>
    /// 15 秒声音行车记录仪（16kHz 单声道环形内存缓冲，固定占用 468.75 KB RAM，0 个本地音频文件落盘）。
    /// </summary>
    public sealed class CircularAudioBuffer
    {
        public const int SampleRate = 16000;
        public const int CapacitySamples = SampleRate * 15; // 240,000 samples = 480,000 bytes = 468.75 KB
        public const int DefaultLatencyCompMs = 650;

        private readonly short[] _ring = new short[CapacitySamples];
        private readonly object _sync = new object();
        private int _writePos = 0;
        private int _validCount = 0;
        private long _position;
        public long SamplePosition { get { lock (_sync) return _position; } }
        public short[] ReadRange(long startSample, long endSample)
        {
            lock (_sync)
            {
                long start = Math.Max(startSample, _position - _validCount), end = Math.Min(endSample, _position);
                if (start >= end) return new short[0];
                int count = (int)(end-start);
                int index = (int)((_writePos - (_position-start)) % CapacitySamples);
                if (index < 0) index += CapacitySamples;
                var result = new short[count];
                int first = Math.Min(count, CapacitySamples-index);
                Array.Copy(_ring,index,result,0,first);
                if (first < count) Array.Copy(_ring,0,result,first,count-first);
                return result;
            }
        }

        public void Write(short[] samples, int count)
        {
            if (samples == null || count <= 0) return;
            int n = Math.Min(count, samples.Length);
            lock (_sync)
            {
                int srcOffset = n > CapacitySamples ? n - CapacitySamples : 0;
                int copyLen = n - srcOffset;
                int first = Math.Min(copyLen, CapacitySamples - _writePos);
                Array.Copy(samples, srcOffset, _ring, _writePos, first);
                if (first < copyLen)
                {
                    Array.Copy(samples, srcOffset + first, _ring, 0, copyLen - first);
                }
                _writePos = (_writePos + copyLen) % CapacitySamples;
                _validCount = Math.Min(CapacitySamples, _validCount + n);
                _position += n;
            }
        }

        public short[] ReadLastMillis(int millis)
        {
            lock (_sync)
            {
                if (_validCount == 0 || millis <= 0) return new short[0];
                int wanted = (SampleRate * millis) / 1000;
                int take = Math.Min(wanted, _validCount);
                short[] result = new short[take];
                int start = (_writePos - take + CapacitySamples) % CapacitySamples;
                int first = Math.Min(take, CapacitySamples - start);
                Array.Copy(_ring, start, result, 0, first);
                if (first < take)
                {
                    Array.Copy(_ring, 0, result, first, take - first);
                }
                return result;
            }
        }

        public short[] ExtractRetroactiveClip(int preRollMs)
        {
            return ReadLastMillis(preRollMs + DefaultLatencyCompMs);
        }

        public float BufferedSeconds()
        {
            lock (_sync)
            {
                return (float)_validCount / (float)SampleRate;
            }
        }

        public float[] RecentWaveformPeaks(int bars)
        {
            float[] outBars = new float[bars];
            if (bars <= 0) return outBars;
            lock (_sync)
            {
                if (_validCount == 0)
                {
                    for (int i = 0; i < bars; i++) outBars[i] = 0.05f;
                    return outBars;
                }
                int wanted = SampleRate * 3;
                int count = Math.Min(wanted, _validCount);
                int startIdx = (_writePos - count + CapacitySamples) % CapacitySamples;
                int step = Math.Max(1, count / bars);
                for (int b = 0; b < bars; b++)
                {
                    int s = b * step;
                    if (s >= count) s = count - 1;
                    int e = Math.Min(count, (b + 1) * step);
                    int maxAbs = 0;
                    for (int j = s; j < e; j++)
                    {
                        int idx = startIdx + j;
                        if (idx >= CapacitySamples) idx -= CapacitySamples;
                        int v = Math.Abs((int)_ring[idx]);
                        if (v > maxAbs) maxAbs = v;
                    }
                    float norm = (float)maxAbs / 18000.0f;
                    if (norm < 0.05f) norm = 0.05f;
                    if (norm > 1.0f) norm = 1.0f;
                    outBars[b] = norm;
                }
                return outBars;
            }
        }

        public static float[] ComputeEnvelope(short[] pcm, int points)
        {
            float[] env = new float[points];
            if (pcm == null || pcm.Length == 0) return env;
            int step = Math.Max(1, pcm.Length / points);
            for (int i = 0; i < points; i++)
            {
                int s = i * step;
                int e = Math.Min(pcm.Length, s + step);
                double sumSq = 0;
                int cnt = 0;
                for (int j = s; j < e; j++)
                {
                    double v = pcm[j] / 32768.0;
                    sumSq += v * v;
                    cnt++;
                }
                float rms = cnt > 0 ? (float)Math.Sqrt(sumSq / cnt) * 3.2f : 0f;
                if (rms > 1.0f) rms = 1.0f;
                env[i] = rms;
            }
            return env;
        }

        public void Clear()
        {
            lock (_sync)
            {
                Array.Clear(_ring, 0, _ring.Length);
                _writePos = 0;
                _validCount = 0;
                _position = 0;
            }
        }
    }

    /// <summary>
    /// 二阶巴特沃斯 200Hz 高通 IIR 滤波器（手机进兜遮挡模式切除 &lt;200Hz 布料摩擦低频轰鸣）。
    /// </summary>
    public sealed class BiquadHighPassFilter
    {
        private readonly double _b0, _b1, _b2, _a1, _a2;
        private double _x1, _x2, _y1, _y2;

        public BiquadHighPassFilter(double sampleRate = 16000.0, double cutoffHz = 200.0, double q = 0.70710678)
        {
            double w0 = 2.0 * Math.PI * cutoffHz / sampleRate;
            double cosW0 = Math.Cos(w0);
            double sinW0 = Math.Sin(w0);
            double alpha = sinW0 / (2.0 * q);
            double a0 = 1.0 + alpha;
            _b0 = ((1.0 + cosW0) / 2.0) / a0;
            _b1 = (-(1.0 + cosW0)) / a0;
            _b2 = ((1.0 + cosW0) / 2.0) / a0;
            _a1 = (-2.0 * cosW0) / a0;
            _a2 = (1.0 - alpha) / a0;
        }

        public void ProcessInPlace(short[] samples, int length)
        {
            int n = Math.Min(length, samples.Length);
            for (int i = 0; i < n; i++)
            {
                double x0 = samples[i];
                double y0 = _b0 * x0 + _b1 * _x1 + _b2 * _x2 - _a1 * _y1 - _a2 * _y2;
                _x2 = _x1;
                _x1 = x0;
                _y2 = _y1;
                _y1 = y0;
                int clamped = (int)Math.Round(y0);
                if (clamped > short.MaxValue) clamped = short.MaxValue;
                if (clamped < short.MinValue) clamped = short.MinValue;
                samples[i] = (short)clamped;
            }
        }
    }

    /// <summary>
    /// 远场人声前级增强器（噪声门控预增益 + 85Hz 高通去直流 + 软限幅），最高提振微弱人声 +18.6 dB（8.5x）。
    /// </summary>
    public sealed class FarFieldAudioBooster
    {
        public const float MaxGain = 8.5f;
        private float _noiseFloorDb = -62.0f;
        private float _currentGain = 1.0f;
        private double _prevX = 0.0, _prevY = 0.0;
        private readonly Queue<float> _recent = new Queue<float>();
        private readonly object _sync = new object();

        public float LastAppliedGain { get { lock (_sync) return _currentGain; } }

        public float ProcessInPlace(short[] samples, int length)
        {
            lock (_sync)
            {
                int n = Math.Min(Math.Max(0, length), samples != null ? samples.Length : 0);
                if (n <= 0) return _currentGain;

                double sumSq = 0.0;
                int peak = 0;
                for (int i = 0; i < n; i++)
                {
                    double x = samples[i];
                    double y = x - _prevX + 0.9672 * _prevY;
                    _prevX = x;
                    _prevY = y;
                    int ay = Math.Abs((int)y);
                    if (ay > peak) peak = ay;
                    sumSq += y * y;
                }
                if (peak == 0)
                {
                    for (int i = 0; i < n; i++) samples[i] = 0;
                    _currentGain = _currentGain * 0.85f + 0.15f;
                    return 1.0f;
                }

                double rms = Math.Sqrt(sumSq / n);
                float rmsDb = (float)Math.Max(-90.0, Math.Min(0.0, 20.0 * Math.Log10(Math.Max(rms / 32768.0, 1e-5))));

                _recent.Enqueue(rmsDb);
                if (_recent.Count > 24) _recent.Dequeue();
                if (_recent.Count >= 20)
                {
                    float[] levels = _recent.ToArray();
                    Array.Sort(levels);
                    float low = levels[levels.Length / 5];
                    float high = levels[levels.Length * 4 / 5];
                    if (high - low < 3.0f)
                        _noiseFloorDb = Math.Max(-80.0f, Math.Min(-24.0f, low));
                }

                float snrDb = rmsDb - _noiseFloorDb;
                if (rmsDb <= _noiseFloorDb + 3.0f)
                    _noiseFloorDb = Math.Max(-80.0f, Math.Min(-28.0f, _noiseFloorDb * 0.90f + rmsDb * 0.10f));
                else
                    _noiseFloorDb = Math.Max(-80.0f, Math.Min(-28.0f, _noiseFloorDb * 0.996f + rmsDb * 0.004f));

                float targetGain = 1.0f;
                if (snrDb >= 4.5f && rmsDb >= -64.0f && peak >= 50)
                {
                    float desired = Math.Max(1.0f, Math.Min(MaxGain, 11500.0f / Math.Max(peak, 100)));
                    float gateFactor = Math.Max(0.25f, Math.Min(1.0f, (snrDb - 4.5f) / 4.0f));
                    targetGain = 1.0f + (desired - 1.0f) * gateFactor;
                }

                float prevGain = _currentGain;
                _currentGain = targetGain > _currentGain
                    ? _currentGain * 0.35f + targetGain * 0.65f
                    : _currentGain * 0.82f + targetGain * 0.18f;

                for (int i = 0; i < n; i++)
                {
                    float alpha = (float)(i + 1) / n;
                    float g = prevGain + (_currentGain - prevGain) * alpha;
                    int clamped = LimitPcm(samples[i] * (double)g);
                    if (clamped > short.MaxValue) clamped = short.MaxValue;
                    if (clamped < short.MinValue) clamped = short.MinValue;
                    samples[i] = (short)clamped;
                }
                return _currentGain;
            }
        }

        public void Reset()
        {
            lock (_sync) { _noiseFloorDb = -62.0f; _currentGain = 1.0f; _prevX = 0.0; _prevY = 0.0; _recent.Clear(); }
        }

        // Preserve ordinary PCM linearly; compress only peaks near the 16-bit limit.
        static int LimitPcm(double sample)
        {
            double magnitude = Math.Abs(sample);
            double limited = magnitude <= 28000.0 ? magnitude :
                28000.0 + 4767.0 * Math.Tanh((magnitude - 28000.0) / 4767.0);
            return (int)Math.Round(Math.Sign(sample) * limited);
        }

        public static short[] BoostWindow(short[] samples, float gain)
        {
            if (samples == null || samples.Length == 0 || gain <= 1.05f) return samples;
            float g = Math.Max(1.0f, Math.Min(MaxGain, gain));
            short[] output = new short[samples.Length];
            for (int i = 0; i < samples.Length; i++)
            {
                int clamped = LimitPcm(samples[i] * (double)g);
                if (clamped > short.MaxValue) clamped = short.MaxValue;
                if (clamped < short.MinValue) clamped = short.MinValue;
                output[i] = (short)clamped;
            }
            return output;
        }
    }

    /// <summary>
    /// 两级省电门控 VAD（动态底噪追踪 + 1200ms Hangover 防截尾 + 省电率统计）。
    /// </summary>
    public sealed class TwoStageVadGate
    {
        public float BaseThresholdDb = -52.0f;
        public long HangoverMs = 1200L;
        public long TotalFrames = 0;
        public long SleepingFrames = 0;

        private float _noiseFloorDb = -58.0f;
        private long _lastActiveMs = 0L;
        private readonly Queue<float> _recent = new Queue<float>();
        public bool IsEnergetic { get; private set; }
        public void Reset() { TotalFrames=0; SleepingFrames=0; _noiseFloorDb=-62f; _lastActiveMs=0; _recent.Clear(); CurrentRmsDb=-90f; IsEnergetic=false; }

        public float CurrentRmsDb { get; private set; }
        public float SleepRatioPercent
        {
            get
            {
                if (TotalFrames <= 0) return 0f;
                return (float)((double)SleepingFrames * 100.0 / (double)TotalFrames);
            }
        }

        public bool Evaluate(short[] samples, int length, long nowMs, out bool isSpike)
        {
            isSpike = false;
            int n = Math.Min(length, samples.Length);
            if (n <= 0) return false;

            TotalFrames++;
            double sumSq = 0.0;
            int peak = 0;
            for (int i = 0; i < n; i++)
            {
                int v = Math.Abs((int)samples[i]);
                if (v > peak) peak = v;
                double norm = samples[i] / 32768.0;
                sumSq += norm * norm;
            }
            double rms = Math.Sqrt(sumSq / n);
            float rmsDb = (float)(20.0 * Math.Log10(Math.Max(rms, 1e-5)));
            CurrentRmsDb = rmsDb;

            float peakDb = (float)(20.0 * Math.Log10(Math.Max(peak / 32768.0, 1e-5)));
            isSpike = (peakDb > -16.0f && (peakDb - rmsDb) > 9.0f);

            if (rmsDb < BaseThresholdDb)
            {
                _noiseFloorDb = _noiseFloorDb * 0.96f + rmsDb * 0.04f;
            }

            _recent.Enqueue(rmsDb);
            if (_recent.Count > 24) _recent.Dequeue();
            if (_recent.Count >= 20 && !isSpike)
            {
                float[] levels = _recent.ToArray();
                Array.Sort(levels);
                if (levels[levels.Length*4/5]-levels[levels.Length/5] < 3f)
                    _noiseFloorDb = Math.Max(-80f, Math.Min(-20f, levels[levels.Length/5]));
            }
            float quietFactor = Math.Max(0f, Math.Min(1f, (-48.0f - _noiseFloorDb) / 6.0f));
            float effectiveMargin = 9.5f - 3.0f * quietFactor;
            float dynamicGate = Math.Max(BaseThresholdDb, _noiseFloorDb + effectiveMargin);
            bool activeNow = (rmsDb >= dynamicGate) || isSpike;
            IsEnergetic = activeNow;
            if (activeNow)
            {
                _lastActiveMs = nowMs;
                return true;
            }
            if (_lastActiveMs > 0 && nowMs - _lastActiveMs <= HangoverMs)
            {
                return true;
            }
            SleepingFrames++;
            return false;
        }
    }

    /// <summary>
    /// 512 点基-2 FFT 重叠相加 STFT 频域谱减语音增强器（剥离稳态底噪并提亮 300~3400Hz 人声共振峰）。
    /// </summary>
    public static class SpectralVoiceEnhancer
    {
        private const int N = 512;
        private const int Hop = 256;
        private static readonly double[] Win = new double[N];
        private static readonly double[] WinSq = new double[N];
        private static readonly double[] BandGain = new double[N / 2 + 1];
        private static readonly double[][] FwdTwiddleCos = new double[10][];
        private static readonly double[][] FwdTwiddleSin = new double[10][];
        private static readonly double[][] InvTwiddleCos = new double[10][];
        private static readonly double[][] InvTwiddleSin = new double[10][];

        static SpectralVoiceEnhancer()
        {
            for (int i = 0; i < N; i++)
            {
                double w = 0.5 * (1.0 - Math.Cos(2.0 * Math.PI * i / (N - 1)));
                Win[i] = w;
                WinSq[i] = w * w;
            }
            for (int k = 0; k <= N / 2; k++)
            {
                double freqHz = (double)k * 16000.0 / N;
                if (freqHz < 140.0) BandGain[k] = 0.25;
                else if (freqHz >= 300.0 && freqHz <= 3400.0) BandGain[k] = 1.25;
                else BandGain[k] = 1.0;
            }
            for (int stage = 1; stage <= 9; stage++)
            {
                int len = 1 << stage;
                int half = len >> 1;
                FwdTwiddleCos[stage] = new double[half];
                FwdTwiddleSin[stage] = new double[half];
                InvTwiddleCos[stage] = new double[half];
                InvTwiddleSin[stage] = new double[half];
                for (int k = 0; k < half; k++)
                {
                    double ang = 2.0 * Math.PI * k / len;
                    FwdTwiddleCos[stage][k] = Math.Cos(-ang);
                    FwdTwiddleSin[stage][k] = Math.Sin(-ang);
                    InvTwiddleCos[stage][k] = Math.Cos(ang);
                    InvTwiddleSin[stage][k] = Math.Sin(ang);
                }
            }
        }

        public static short[] Enhance(short[] rawPcm, out float snrImprovementDb)
        {
            snrImprovementDb = 0f;
            if (rawPcm == null || rawPcm.Length < N)
            {
                return rawPcm ?? new short[0];
            }

            int origLen = rawPcm.Length;
            int remainder = (origLen - N) % Hop;
            int padLen = remainder == 0 ? 0 : (Hop - remainder);
            int paddedLen = origLen + padLen;
            double[] padded = new double[paddedLen];
            for (int i = 0; i < origLen; i++) padded[i] = rawPcm[i] / 32768.0;

            int numFrames = 1 + (paddedLen - N) / Hop;
            if (numFrames <= 1) return (short[])rawPcm.Clone();

            int bins = N / 2 + 1;
            double[][] magFrames = new double[numFrames][];
            double[][] reFrames = new double[numFrames][];
            double[][] imFrames = new double[numFrames][];
            double[] energies = new double[numFrames];

            double[] re = new double[N];
            double[] im = new double[N];

            for (int f = 0; f < numFrames; f++)
            {
                int offset = f * Hop;
                for (int i = 0; i < N; i++)
                {
                    re[i] = padded[offset + i] * Win[i];
                    im[i] = 0.0;
                }
                Fft(re, im, false);

                magFrames[f] = new double[bins];
                reFrames[f] = new double[N];
                imFrames[f] = new double[N];
                Array.Copy(re, reFrames[f], N);
                Array.Copy(im, imFrames[f], N);

                double e = 0.0;
                for (int k = 0; k < bins; k++)
                {
                    double m = Math.Sqrt(re[k] * re[k] + im[k] * im[k]);
                    magFrames[f][k] = m;
                    e += m * m;
                }
                energies[f] = e;
            }

            // 取能量最低的 20% 帧估计稳态环境底噪谱
            int[] idxOrder = new int[numFrames];
            for (int i = 0; i < numFrames; i++) idxOrder[i] = i;
            double[] energyKeys = (double[])energies.Clone();
            Array.Sort(energyKeys, idxOrder);
            int noiseCount = Math.Max(1, numFrames / 5);
            double[] noiseMag = new double[bins];
            for (int idx = 0; idx < noiseCount; idx++)
            {
                int nf = idxOrder[idx];
                for (int k = 0; k < bins; k++) noiseMag[k] += magFrames[nf][k];
            }
            for (int k = 0; k < bins; k++) noiseMag[k] /= noiseCount;

            double rawBgRms = ComputeQuietFramesRms(rawPcm, idxOrder, noiseCount);

            double[] outBuf = new double[paddedLen];
            double[] winSum = new double[paddedLen];

            const double alpha = 1.65;
            const double beta = 0.12;

            for (int f = 0; f < numFrames; f++)
            {
                Array.Copy(reFrames[f], re, N);
                Array.Copy(imFrames[f], im, N);

                for (int k = 0; k < bins; k++)
                {
                    double origMag = magFrames[f][k];
                    double cleanMag = Math.Max(origMag - alpha * noiseMag[k], beta * origMag) * BandGain[k];

                    double gain = origMag > 1e-9 ? (cleanMag / origMag) : 0.0;
                    re[k] *= gain;
                    im[k] *= gain;
                    if (k > 0 && k < N / 2)
                    {
                        re[N - k] *= gain;
                        im[N - k] *= gain;
                    }
                }

                Fft(re, im, true);

                int offset = f * Hop;
                for (int i = 0; i < N; i++)
                {
                    outBuf[offset + i] += re[i] * Win[i];
                    winSum[offset + i] += WinSq[i];
                }
            }

            short[] enhanced = new short[origLen];
            double peakNormalized = 0.0;
            for (int i = 0; i < origLen; i++)
            {
                if (winSum[i] > 0.08) outBuf[i] /= winSum[i];
                else outBuf[i] = padded[i];
                double absVal = Math.Abs(outBuf[i]);
                if (absVal > peakNormalized) peakNormalized = absVal;
            }
            double normGain = peakNormalized > 0.03 ? Math.Min(1.6, 0.82 / peakNormalized) : 1.0;

            for (int i = 0; i < origLen; i++)
            {
                int s = (int)Math.Round(outBuf[i] * normGain * 32767.0);
                if (s > short.MaxValue) s = short.MaxValue;
                if (s < short.MinValue) s = short.MinValue;
                enhanced[i] = (short)s;
            }

            double enhBgRms = ComputeQuietFramesRms(enhanced, idxOrder, noiseCount);
            if (rawBgRms > 1e-6 && enhBgRms > 1e-6)
            {
                float diff = (float)(20.0 * Math.Log10(rawBgRms / enhBgRms));
                snrImprovementDb = Math.Max(0f, Math.Min(18.0f, diff));
            }
            else
            {
                snrImprovementDb = 0f;
            }

            return enhanced;
        }

        private static double ComputeQuietFramesRms(short[] pcm, int[] idxOrder, int noiseCount)
        {
            double sum = 0;
            long cnt = 0;
            for (int i = 0; i < noiseCount; i++)
            {
                int off = idxOrder[i] * Hop;
                int end = Math.Min(pcm.Length, off + N);
                for (int j = off; j < end; j++)
                {
                    double v = pcm[j] / 32768.0;
                    sum += v * v;
                    cnt++;
                }
            }
            return cnt > 0 ? Math.Sqrt(sum / cnt) : 0.0;
        }

        internal static void Fft(double[] re, double[] im, bool inverse)
        {
            int n = re.Length;
            int j = 0;
            for (int i = 1; i < n; i++)
            {
                int bit = n >> 1;
                while ((j & bit) != 0)
                {
                    j ^= bit;
                    bit >>= 1;
                }
                j ^= bit;
                if (i < j)
                {
                    double tr = re[i]; re[i] = re[j]; re[j] = tr;
                    double ti = im[i]; im[i] = im[j]; im[j] = ti;
                }
            }

            int stage = 1;
            for (int len = 2; len <= n; len <<= 1, stage++)
            {
                int half = len >> 1;
                if (n == N && stage <= 9)
                {
                    double[] tCos = inverse ? InvTwiddleCos[stage] : FwdTwiddleCos[stage];
                    double[] tSin = inverse ? InvTwiddleSin[stage] : FwdTwiddleSin[stage];
                    for (int i = 0; i < n; i += len)
                    {
                        for (int k = 0; k < half; k++)
                        {
                            int u = i + k;
                            int v = u + half;
                            double rk = re[v], ik = im[v];
                            double c = tCos[k], s = tSin[k];
                            double vr = rk * c - ik * s;
                            double vi = rk * s + ik * c;
                            re[v] = re[u] - vr;
                            im[v] = im[u] - vi;
                            re[u] += vr;
                            im[u] += vi;
                        }
                    }
                }
                else
                {
                    double ang = 2.0 * Math.PI / len * (inverse ? 1.0 : -1.0);
                    double wlenRe = Math.Cos(ang);
                    double wlenIm = Math.Sin(ang);
                    for (int i = 0; i < n; i += len)
                    {
                        double wRe = 1.0, wIm = 0.0;
                        for (int k = 0; k < half; k++)
                        {
                            int u = i + k;
                            int v = i + k + half;
                            double vr = re[v] * wRe - im[v] * wIm;
                            double vi = re[v] * wIm + im[v] * wRe;
                            re[v] = re[u] - vr;
                            im[v] = im[u] - vi;
                            re[u] += vr;
                            im[u] += vi;
                            double nextWRe = wRe * wlenRe - wIm * wlenIm;
                            wIm = wRe * wlenIm + wIm * wlenRe;
                            wRe = nextWRe;
                        }
                    }
                }
            }

            if (inverse)
            {
                for (int i = 0; i < n; i++)
                {
                    re[i] /= n;
                    im[i] /= n;
                }
            }
        }
    }

    /// <summary>
    /// 口语谐音归一化与拼音混合编辑距离双层匹配器（与 Android Kotlin V2.0.1 源码 1:1 完全对齐）。
    /// </summary>
    public static class PinyinFuzzyMatcher
    {
        private static readonly Dictionary<int, string> CharPinyin = new Dictionary<int, string>();
        private static readonly Dictionary<char, string[][]> LetterOralMap = new Dictionary<char, string[][]>();
        private static readonly ConcurrentDictionary<string, List<List<string>>> VariantCache = new ConcurrentDictionary<string, List<List<string>>>(StringComparer.Ordinal);
        private static readonly Regex CleanRx = new Regex(@"[^\u4e00-\u9fa5\u3007A-Za-z0-9]", RegexOptions.Compiled);
        private static readonly Regex NumWithLetterRx = new Regex(@"^[A-Za-z](\d{2,4})$", RegexOptions.Compiled);
        private static readonly Dictionary<char, string> DigitPinyin = new Dictionary<char, string>
        {
            { '0', "ling" }, { '1', "yi" }, { '2', "er" }, { '3', "san" }, { '4', "si" },
            { '5', "wu" }, { '6', "liu" }, { '7', "qi" }, { '8', "ba" }, { '9', "jiu" }
        };

        public sealed class MatchResult
        {
            public WatchTask Task;
            public MatchLevel Level;
            public float Confidence;
            public string MatchedSnippet;
        }

        static PinyinFuzzyMatcher()
        {
            LetterOralMap['A'] = new[] { new[] { "ei" }, new[] { "ai" }, new[] { "a" } };
            LetterOralMap['B'] = new[] { new[] { "bi" }, new[] { "bei" } };
            LetterOralMap['C'] = new[] { new[] { "xi" }, new[] { "sei" }, new[] { "si" } };
            LetterOralMap['D'] = new[] { new[] { "di" }, new[] { "dei" } };
            LetterOralMap['E'] = new[] { new[] { "yi" }, new[] { "e" } };
            LetterOralMap['F'] = new[] { new[] { "ai", "fu" }, new[] { "ai", "hu" }, new[] { "a", "fu" }, new[] { "fu" } };
            LetterOralMap['G'] = new[] { new[] { "ji" }, new[] { "gei" } };
            LetterOralMap['H'] = new[] { new[] { "ai", "chi" }, new[] { "ai", "qi" }, new[] { "ai", "qu" }, new[] { "ha" } };
            LetterOralMap['I'] = new[] { new[] { "ai" }, new[] { "yi" } };
            LetterOralMap['J'] = new[] { new[] { "jie" }, new[] { "ji" } };
            LetterOralMap['K'] = new[] { new[] { "kei" }, new[] { "ka" } };
            LetterOralMap['L'] = new[] { new[] { "ai", "er" }, new[] { "le" } };
            LetterOralMap['M'] = new[] { new[] { "ai", "mu" }, new[] { "mu" } };
            LetterOralMap['N'] = new[] { new[] { "en" } };
            LetterOralMap['O'] = new[] { new[] { "ou" }, new[] { "o" } };
            LetterOralMap['P'] = new[] { new[] { "pi" } };
            LetterOralMap['Q'] = new[] { new[] { "kiu" }, new[] { "qiu" } };
            LetterOralMap['R'] = new[] { new[] { "a", "er" }, new[] { "er" } };
            LetterOralMap['S'] = new[] { new[] { "ai", "si" }, new[] { "si" } };
            LetterOralMap['T'] = new[] { new[] { "ti" } };
            LetterOralMap['U'] = new[] { new[] { "you" }, new[] { "wu" } };
            LetterOralMap['V'] = new[] { new[] { "wei" }, new[] { "vi" } };
            LetterOralMap['W'] = new[] { new[] { "da", "bu", "liu" }, new[] { "da", "bu", "niu" }, new[] { "wa" } };
            LetterOralMap['X'] = new[] { new[] { "ai", "ke", "si" }, new[] { "cha" } };
            LetterOralMap['Y'] = new[] { new[] { "wai" }, new[] { "ya" } };
            LetterOralMap['Z'] = new[] { new[] { "zei" }, new[] { "zi" } };
        }

        public static void LoadPinyinDictionary(string filePath)
        {
            if (!File.Exists(filePath)) return;
            lock (CharPinyin)
            {
                CharPinyin.Clear();
                foreach (string line in File.ReadAllLines(filePath, Encoding.UTF8))
                {
                    int eq = line.IndexOf('=');
                    if (eq <= 0) continue;
                    int code;
                    if (int.TryParse(line.Substring(0, eq), NumberStyles.HexNumber, CultureInfo.InvariantCulture, out code))
                    {
                        CharPinyin[code] = NormalizeDialect(line.Substring(eq + 1).Trim());
                    }
                }
                VariantCache.Clear();
            }
        }

        public static int CleanLength(string text) { return CleanRx.Replace(text ?? "", "").Length; }

        public static MatchResult MatchBest(string transcript, IList<WatchTask> tasks)
        {
            var all = MatchAll(transcript, tasks);
            return all.Count > 0 ? all[0] : null;
        }

        public static List<MatchResult> MatchAll(string transcript, IList<WatchTask> tasks)
        {
            var results = new List<MatchResult>();
            string cleaned = CleanRx.Replace(transcript ?? "", "");
            if (cleaned.Length == 0 || tasks == null || tasks.Count == 0) return results;

            List<string> transSyl = null;
            long nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

            foreach (WatchTask task in tasks)
            {
                if (!task.IsActive || task.IsExpired(nowMs)) continue;
                if (QueueNumberMatcher.CanHandle(task))
                {
                    var numeric = QueueNumberMatcher.MatchNumber(transcript, task);
                    if (numeric != null) results.Add(numeric);
                    continue;
                }
                string kwClean = CleanRx.Replace(task.Keyword ?? "", "");
                if (kwClean.Length == 0) continue;

                if (cleaned.IndexOf(kwClean, StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    results.Add(new MatchResult
                    {
                        Task = task,
                        Level = task.ManualReviewOnly ? MatchLevel.FUZZY_SUSPECT : MatchLevel.HIGH_CONFIDENCE,
                        Confidence = 0.99f,
                        MatchedSnippet = transcript.Trim()
                    });
                    continue;
                }

                if (transSyl == null) transSyl = ExpandOralVariants(cleaned)[0];
                if (transSyl.Count == 0) continue;
                List<List<string>> cachedVariants;
                if (!VariantCache.TryGetValue(kwClean, out cachedVariants))
                {
                    cachedVariants = ExpandOralVariants(kwClean);
                    if (VariantCache.Count >= 256) VariantCache.Clear();
                    VariantCache[kwClean] = cachedVariants;
                }
                List<List<string>> variants = new List<List<string>>(cachedVariants);
                // 针对取餐/叫号场景（如 A38）：店员常直呼“三十八号”或环境底噪吞掉首字母轻音，若精确包含多位数字+"号"给予高把握变体
                Match numWithLetter = NumWithLetterRx.Match(kwClean);
                if (numWithLetter.Success && (transcript ?? "").IndexOf("号", StringComparison.Ordinal) >= 0)
                {
                    foreach (List<string> numSyl in ExpandNumberSyllables(numWithLetter.Groups[1].Value))
                    {
                        List<string> numHao = new List<string>(numSyl);
                        numHao.Add("hao");
                        variants.Add(numHao);
                    }
                }
                float bestScore = 0f;

                foreach (List<string> targetSyl in variants)
                {
                    if (targetSyl.Count == 0) continue;
                    int tLen = targetSyl.Count;
                    if (transSyl.Count < tLen) continue;
                    int minW = tLen <= 3 ? tLen : Math.Max(1, tLen - 1);
                    int maxW = tLen <= 3 ? tLen : Math.Min(transSyl.Count, tLen + 1);
                    for (int w = minW; w <= maxW; w++)
                    {
                        for (int start = 0; start + w <= transSyl.Count; start++)
                        {
                            List<string> slice = transSyl.GetRange(start, w);
                            float sc = SyllableSeqSimilarity(slice, targetSyl);
                            if (sc > bestScore) bestScore = sc;
                        }
                    }
                }

                MatchLevel? level = null;
                if (bestScore >= task.HighThreshold && !task.ManualReviewOnly) level = MatchLevel.HIGH_CONFIDENCE;
                else if (bestScore >= task.FuzzyThreshold) level = MatchLevel.FUZZY_SUSPECT;

                if (level.HasValue)
                {
                    results.Add(new MatchResult
                    {
                        Task = task,
                        Level = level.Value,
                        Confidence = bestScore,
                        MatchedSnippet = transcript.Trim()
                    });
                }
            }

            results.Sort(delegate(MatchResult a, MatchResult b)
            {
                int ra = a.Level == MatchLevel.HIGH_CONFIDENCE ? 2 : 1;
                int rb = b.Level == MatchLevel.HIGH_CONFIDENCE ? 2 : 1;
                if (rb != ra) return rb.CompareTo(ra);
                int cmpConf = b.Confidence.CompareTo(a.Confidence);
                if (cmpConf != 0) return cmpConf;
                string ka = (a.Task.Keyword ?? "").Trim().ToUpperInvariant();
                string kb = (b.Task.Keyword ?? "").Trim().ToUpperInvariant();
                int cmpKw = string.CompareOrdinal(ka, kb);
                if (cmpKw != 0) return cmpKw;
                return string.CompareOrdinal(a.Task.Id ?? "", b.Task.Id ?? "");
            });

            return results;
        }

        public static List<string> NumberToChineseWords(string digits)
        {
            string[] map = { "零", "一", "二", "三", "四", "五", "六", "七", "八", "九" };
            List<string> res = new List<string>();
            if (string.IsNullOrEmpty(digits)) return res;

            StringBuilder sbDigit = new StringBuilder();
            StringBuilder sbYao = new StringBuilder();
            foreach (char c in digits)
            {
                int d = c - '0';
                if (d >= 0 && d <= 9)
                {
                    sbDigit.Append(map[d]);
                    sbYao.Append(d == 1 ? "幺" : map[d]);
                }
            }
            res.Add(sbDigit.ToString());
            if (sbYao.ToString() != sbDigit.ToString()) res.Add(sbYao.ToString());

            int n;
            if (int.TryParse(digits, out n) && n >= 10 && n <= 99)
            {
                int tens = n / 10;
                int ones = n % 10;
                string prefix = tens == 1 ? "十" : (map[tens] + "十");
                res.Add(ones == 0 ? prefix : (prefix + map[ones]));
            }
            else if (int.TryParse(digits, out n) && n >= 100 && n <= 999)
            {
                int h = n / 100;
                int rem = n % 100;
                int tens = rem / 10;
                int ones = rem % 10;
                if (rem == 0) res.Add(map[h] + "百");
                else if (tens == 0) res.Add(map[h] + "百零" + map[ones]);
                else if (ones == 0) res.Add(map[h] + "百" + map[tens] + "十");
                else res.Add(map[h] + "百" + map[tens] + "十" + map[ones]);
            }
            return res;
        }

        private static List<List<string>> ExpandOralVariants(string text)
        {
            List<List<string>> results = new List<List<string>> { new List<string>() };
            int i = 0;
            while (i < text.Length)
            {
                char ch = text[i];
                if (char.IsDigit(ch))
                {
                    int j = i;
                    while (j < text.Length && char.IsDigit(text[j])) j++;
                    string block = text.Substring(i, j - i);
                    List<List<string>> numOpts = ExpandNumberSyllables(block);
                    results = Combine(results, numOpts);
                    i = j;
                }
                else if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'))
                {
                    char up = char.ToUpperInvariant(ch);
                    List<List<string>> opts = new List<List<string>>();
                    string[][] mapped;
                    if (LetterOralMap.TryGetValue(up, out mapped))
                    {
                        foreach (string[] seq in mapped) opts.Add(new List<string>(seq));
                    }
                    else
                    {
                        opts.Add(new List<string> { up.ToString().ToLowerInvariant() });
                    }
                    results = Combine(results, opts);
                    i++;
                }
                else
                {
                    string py;
                    if (ch == '〇') py = "ling";
                    else lock (CharPinyin)
                    {
                        if (!CharPinyin.TryGetValue((int)ch, out py))
                        {
                            py = ch.ToString();
                        }
                    }
                    results = Combine(results, new List<List<string>> { new List<string> { py } });
                    i++;
                }
            }
            return results;
        }

        private static List<List<string>> ExpandNumberSyllables(string digits)
        {
            List<List<string>> opts = new List<List<string>>();
            List<string> byDigit = new List<string>();
            List<string> byYao = new List<string>();
            foreach (char d in digits)
            {
                string py;
                if (!DigitPinyin.TryGetValue(d, out py)) py = "ling";
                byDigit.Add(py);
                byYao.Add(d == '1' ? "yao" : py);
            }
            opts.Add(byDigit);
            if (digits.IndexOf('1') >= 0) opts.Add(byYao);

            int n;
            if (int.TryParse(digits, out n) && n >= 10 && n <= 99 && !digits.StartsWith("0"))
            {
                int tens = n / 10;
                int ones = n % 10;
                List<string> oral = new List<string>();
                if (tens > 1) oral.Add(DigitPinyin[(char)('0' + tens)]);
                oral.Add("shi");
                if (ones > 0) oral.Add(DigitPinyin[(char)('0' + ones)]);
                opts.Add(oral);
            }
            else if (int.TryParse(digits, out n) && n >= 100 && n <= 999 && !digits.StartsWith("0"))
            {
                int h = n / 100;
                int rem = n % 100;
                int tens = rem / 10;
                int ones = rem % 10;
                List<string> oral = new List<string>();
                oral.Add(DigitPinyin[(char)('0' + h)]);
                oral.Add("bai");
                if (rem > 0)
                {
                    if (tens == 0)
                    {
                        oral.Add("ling");
                        oral.Add(DigitPinyin[(char)('0' + ones)]);
                    }
                    else
                    {
                        oral.Add(DigitPinyin[(char)('0' + tens)]);
                        oral.Add("shi");
                        if (ones > 0) oral.Add(DigitPinyin[(char)('0' + ones)]);
                    }
                }
                opts.Add(oral);
            }
            return opts;
        }

        private static List<List<string>> Combine(List<List<string>> prefixes, List<List<string>> suffixes)
        {
            List<List<string>> next = new List<List<string>>();
            foreach (List<string> p in prefixes)
            {
                foreach (List<string> s in suffixes)
                {
                    if (next.Count >= 16) break;
                    List<string> merged = new List<string>(p.Count + s.Count);
                    merged.AddRange(p);
                    merged.AddRange(s);
                    next.Add(merged);
                }
            }
            return next;
        }

        private static string NormalizeDialect(string py)
        {
            string s = (py ?? "").ToLowerInvariant().Trim();
            if (s.StartsWith("zh")) s = "z" + s.Substring(2);
            else if (s.StartsWith("ch")) s = "c" + s.Substring(2);
            else if (s.StartsWith("sh")) s = "s" + s.Substring(2);

            if (s.EndsWith("ang")) s = s.Substring(0, s.Length - 3) + "an";
            else if (s.EndsWith("eng")) s = s.Substring(0, s.Length - 3) + "en";
            else if (s.EndsWith("ing")) s = s.Substring(0, s.Length - 3) + "in";
            return s;
        }

        private static float SyllableSeqSimilarity(List<string> a, List<string> b)
        {
            int n = a.Count, m = b.Count;
            float[,] dp = new float[n + 1, m + 1];
            for (int i = 0; i <= n; i++) dp[i, 0] = i;
            for (int j = 0; j <= m; j++) dp[0, j] = j;

            for (int i = 1; i <= n; i++)
            {
                for (int j = 1; j <= m; j++)
                {
                    float subCost = 1.0f - SingleSyllableSim(a[i - 1], b[j - 1]);
                    float del = dp[i - 1, j] + 1.0f;
                    float ins = dp[i, j - 1] + 1.0f;
                    float sub = dp[i - 1, j - 1] + subCost;
                    dp[i, j] = Math.Min(del, Math.Min(ins, sub));
                }
            }
            float maxLen = Math.Max(n, m);
            float score = 1.0f - dp[n, m] / maxLen;
            if (score < 0f) score = 0f;
            if (score > 1f) score = 1f;
            if (m >= 2 && m <= 3)
            {
                if (n == m)
                {
                    for (int idx = 0; idx < m; idx++)
                    {
                        if (SingleSyllableSim(a[idx], b[idx]) < 0.32f)
                            return Math.Min(score, 0.58f);
                    }
                }
                else
                {
                    int ordered = 0, searchStart = 0;
                    for (int j = 0; j < m; j++)
                    {
                        for (int i = searchStart; i < n; i++)
                        {
                            if (SingleSyllableSim(a[i], b[j]) >= 0.72f)
                            {
                                ordered++;
                                searchStart = i + 1;
                                break;
                            }
                        }
                    }
                    if (ordered < m) return Math.Min(score, 0.58f);
                }
            }
            return score;
        }

        private static float SingleSyllableSim(string s1, string s2)
        {
            if (s1 == s2) return 1.0f;
            string n1 = NormalizeDialect(s1);
            string n2 = NormalizeDialect(s2);
            if (n1 == n2) return 0.94f;
            if (n1.Length == 0 || n2.Length == 0) return 0f;
            if (n1.Length >= 2 && n2.Length >= 2 && n1[0] != n2[0])
            {
                bool nlPair = (n1[0] == 'n' && n2[0] == 'l') || (n1[0] == 'l' && n2[0] == 'n');
                if (nlPair && n1.Substring(1) == n2.Substring(1)) return 0.92f;
            }
            if (IsXiaoFeiDialectPair(n1, n2)) return 0.90f;
            if (IsDialectVowelOrInitialPair(n1, n2)) return 0.90f;
            int dist = CharLevenshtein(n1, n2);
            int mx = Math.Max(n1.Length, n2.Length);
            float raw = mx > 0 ? Math.Max(0f, 1.0f - (float)dist / mx) : 0f;
            if (raw < 0.6f) return raw * 0.25f;
            if (n1[0] != n2[0])
            {
                char a = n1[0], b = n2[0];
                bool commonConfusion = (a == 'n' && b == 'l') || (a == 'l' && b == 'n') ||
                                       (a == 'f' && b == 'h') || (a == 'h' && b == 'f') ||
                                       (a == 'r' && b == 'l') || (a == 'l' && b == 'r');
                if (!commonConfusion) return raw * 0.45f;
            }
            return raw;
        }

        private static bool IsXiaoFeiDialectPair(string n1, string n2)
        {
            string a = string.CompareOrdinal(n1, n2) <= 0 ? n1 : n2;
            string b = string.CompareOrdinal(n1, n2) <= 0 ? n2 : n1;
            return (a == "fu" && b == "hu") || (a == "fa" && b == "hua") ||
                   (a == "fan" && b == "huan") || (a == "fen" && b == "hun");
        }

        private static bool IsDialectVowelOrInitialPair(string n1, string n2)
        {
            string a = string.CompareOrdinal(n1, n2) <= 0 ? n1 : n2;
            string b = string.CompareOrdinal(n1, n2) <= 0 ? n2 : n1;
            return (a == "ji" && b == "ju") || (a == "qi" && b == "qu") || (a == "xi" && b == "xu") ||
                   (a == "li" && b == "lv") || (a == "ni" && b == "nv") ||
                   (a == "jian" && b == "juan") || (a == "qian" && b == "quan") || (a == "xian" && b == "xuan") ||
                   (a == "li" && b == "ri") || (a == "lu" && b == "ru") || (a == "lou" && b == "rou") ||
                   (a == "luan" && b == "ruan") || (a == "lun" && b == "run");
        }

        private static int CharLevenshtein(string x, string y)
        {
            int[,] dp = new int[x.Length + 1, y.Length + 1];
            for (int i = 0; i <= x.Length; i++) dp[i, 0] = i;
            for (int j = 0; j <= y.Length; j++) dp[0, j] = j;
            for (int i = 1; i <= x.Length; i++)
            {
                for (int j = 1; j <= y.Length; j++)
                {
                    int c = x[i - 1] == y[j - 1] ? 0 : 1;
                    dp[i, j] = Math.Min(dp[i - 1, j] + 1, Math.Min(dp[i, j - 1] + 1, dp[i - 1, j - 1] + c));
                }
            }
            return dp[x.Length, y.Length];
        }
    }

    /// <summary>
    /// 票据与分享文本语义抽词解析器。
    /// </summary>
    public static class HotwordSemanticParser
    {
        public sealed class Candidate
        {
            public string Keyword;
            public TaskCategory Category;
            public int? SuggestedTtl;
            public string Reason;
        }

        private static readonly Regex QueueLabeled = new Regex(@"(?:取餐号|取餐码|取茶号|取茶码|取药号|领药号|抽血号|缴费号|桌号|牌号|排号|排队号|叫号|诊室号|就诊号|预约号|办理号|号码|单号|取件码|号牌)[:：\s]*([A-Za-z]{0,2}\d{1,5}[号]?)(?![A-Za-z0-9])", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex GateRegex = new Regex(@"(?:(检票口|登机口|候车室)[:：\s]*([A-Za-z0-9]{1,5})|([A-Za-z]?\d{1,3}[A-Za-z]?)\s*(检票口|登机口))", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex StationRegex = new Regex(@"([\u4e00-\u9fa5]{2,5}(?:南站|北站|东站|西站|虹桥站|站|机场))", RegexOptions.Compiled);
        private static readonly Regex TrainCodeRegex = new Regex(@"\b([GDCTZK]\d{1,4})\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex FlightCodeRegex = new Regex(@"\b([A-Za-z]{2}\d{3,4})\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex StandaloneQueue = new Regex(@"\b([A-HJ-NP-Z]\d{2,4})\b", RegexOptions.Compiled);

        private static readonly Regex TicketColumns = new Regex(@"(?m)^[ \t]*(取餐号|取茶号|办理号|排号|取件码|窗口|柜台)[ \t]+(取餐号|取茶号|办理号|排号|取件码|窗口|柜台)[ \t]*\n[ \t]*([A-Za-z]?[0-9]{1,5})[ \t]+([A-Za-z]?[0-9]{1,5})[ \t]*$");
        private static readonly Regex ServiceCounter = new Regex(@"(?:窗口|柜台)(?:号码?)?[ \t]*(?:[:#][ \t]*(?:\n[ \t]*)?)?([A-Za-z]{1,2}[- ]?[0-9]{1,5})(?![A-Za-z0-9])|(?<![A-Za-z0-9])([A-Za-z]{1,2}[- ]?[0-9]{1,5})[ \t]*号[ \t]*(?:取餐|取件|服务)?(?:窗口|柜台)");

        public static List<Candidate> Parse(string rawText)
        {
            List<Candidate> list = new List<Candidate>();
            if (string.IsNullOrWhiteSpace(rawText)) return list;
            // Normalize only the code alphabet. Do not change the text shown in the OCR preview.
            char[] chars = rawText.Replace("\r\n","\n").Replace('：',':').ToCharArray();
            for (int i=0; i<chars.Length; ++i) {
                char c=chars[i];
                if ((c>='０' && c<='９') || (c>='Ａ' && c<='Ｚ') || (c>='ａ' && c<='ｚ'))
                    chars[i]=(char)(c-0xfee0);
            }
            rawText = TicketColumns.Replace(new string(chars), delegate(Match m) {
                string a=m.Groups[1].Value, b=m.Groups[2].Value;
                if ((a=="窗口" || a=="柜台") == (b=="窗口" || b=="柜台")) return m.Value;
                return a+": "+m.Groups[3].Value+"\n"+b+": "+m.Groups[4].Value;
            });
            var counterOffsets = new HashSet<int>();
            foreach (Match m in ServiceCounter.Matches(rawText))
                counterOffsets.Add(m.Groups[1].Success ? m.Groups[1].Index : m.Groups[2].Index);
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            bool isFlight = rawText.Contains("航班") || rawText.Contains("登机") || rawText.Contains("机场") || rawText.Contains("航站楼");
            bool isRail = rawText.Contains("高铁") || rawText.Contains("火车") || rawText.Contains("检票口") || rawText.Contains("铁路") || TrainCodeRegex.IsMatch(rawText);
            HashSet<string> trainCodes = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Match m in TrainCodeRegex.Matches(rawText))
            {
                if (!counterOffsets.Contains(m.Index)) trainCodes.Add(m.Groups[1].Value.ToUpperInvariant());
            }
            HashSet<string> flightCodes = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            if (isFlight)
            {
                foreach (Match m in FlightCodeRegex.Matches(rawText))
                {
                    if (!counterOffsets.Contains(m.Index)) flightCodes.Add(m.Groups[1].Value.ToUpperInvariant());
                }
            }

            foreach (Match m in StationRegex.Matches(rawText))
            {
                string kw = m.Groups[1].Value;
                if (kw != "火车站" && kw != "高铁站" && !kw.EndsWith("网站") && !kw.EndsWith("车站") && seen.Add(kw))
                    list.Add(new Candidate { Keyword = kw, Category = TaskCategory.STATION_GATE, SuggestedTtl = 180, Reason = "识别到行程站点" });
            }
            foreach (Match m in GateRegex.Matches(rawText))
            {
                string postfixVal = m.Groups[2].Value.ToUpperInvariant().Trim();
                string rawGate;
                string suffix;
                if (!string.IsNullOrEmpty(postfixVal))
                {
                    rawGate = postfixVal;
                    suffix = m.Groups[1].Value == "登机口" ? "登机口" : "检票口";
                }
                else
                {
                    rawGate = m.Groups[3].Value.ToUpperInvariant().Trim();
                    suffix = m.Groups[4].Value;
                }
                if (!string.IsNullOrEmpty(rawGate))
                {
                    string kw = rawGate + suffix;
                    if (seen.Add(kw))
                        list.Add(new Candidate { Keyword = kw, Category = TaskCategory.STATION_GATE, SuggestedTtl = 180, Reason = "识别到检票/登机口" });
                }
            }
            foreach (Match m in QueueLabeled.Matches(rawText))
            {
                string kw = m.Groups[1].Value.TrimEnd('号').ToUpperInvariant();
                if (!counterOffsets.Contains(m.Groups[1].Index) && seen.Add(kw))
                    list.Add(new Candidate { Keyword = kw, Category = TaskCategory.QUEUE_NUMBER, SuggestedTtl = 60, Reason = "识别到票面/预约排号标签" });
            }
            foreach (Match m in StandaloneQueue.Matches(rawText))
            {
                if (counterOffsets.Contains(m.Index)) continue;
                string kw = m.Groups[1].Value.ToUpperInvariant();
                bool isGatePrefix = false;
                foreach (string existing in seen)
                {
                    if ((existing.EndsWith("检票口") || existing.EndsWith("登机口")) && existing.StartsWith(kw, StringComparison.OrdinalIgnoreCase))
                    {
                        isGatePrefix = true;
                        break;
                    }
                }
                if (!trainCodes.Contains(kw) && !flightCodes.Contains(kw) && !isGatePrefix && !kw.StartsWith("G") && !kw.StartsWith("D") && seen.Add(kw))
                    list.Add(new Candidate { Keyword = kw, Category = TaskCategory.QUEUE_NUMBER, SuggestedTtl = 60, Reason = "识别到独立排号编码" });
            }
            if (isRail)
            {
                foreach (string code in trainCodes)
                {
                    if (seen.Add(code))
                        list.Add(new Candidate { Keyword = code, Category = TaskCategory.STATION_GATE, SuggestedTtl = 180, Reason = "识别到高铁/列车车次" });
                }
            }
            if (isFlight)
            {
                foreach (string code in flightCodes)
                {
                    bool isGatePrefix = false;
                    foreach (string existing in seen)
                    {
                        if (existing.StartsWith(code, StringComparison.OrdinalIgnoreCase)) { isGatePrefix = true; break; }
                    }
                    if (!isGatePrefix && seen.Add(code))
                        list.Add(new Candidate { Keyword = code, Category = TaskCategory.STATION_GATE, SuggestedTtl = 180, Reason = "识别到航班播报号" });
                }
            }
            return list;
        }
    }

    /// <summary>
    /// 端侧离线 Vosk 神经网络语音引擎（UTF-8 原生 C 接口直连，支持单字词元级动态热词偏置与线程物理隔离推理）。
    /// </summary>
    public sealed class NativeVoskEngine : IDisposable
    {
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool SetDllDirectory(string lpPathName);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern void vosk_set_log_level(int level);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_model_new(byte[] pathUtf8);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern void vosk_model_free(IntPtr model);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_recognizer_new(IntPtr model, float sampleRate);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern void vosk_recognizer_set_max_alternatives(IntPtr recognizer, int count);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_recognizer_new_grm(IntPtr model, float sampleRate, byte[] grammarUtf8);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern int vosk_recognizer_accept_waveform_s(IntPtr recognizer, short[] data, int length);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_recognizer_result(IntPtr recognizer);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_recognizer_partial_result(IntPtr recognizer);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr vosk_recognizer_final_result(IntPtr recognizer);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern void vosk_recognizer_reset(IntPtr recognizer);

        [DllImport("libvosk.dll", CallingConvention = CallingConvention.Cdecl)]
        private static extern void vosk_recognizer_free(IntPtr recognizer);

        private readonly object _lock = new object();
        private IntPtr _model = IntPtr.Zero;
        private IntPtr _mainRec = IntPtr.Zero;
        private IntPtr _biasedRec = IntPtr.Zero;
        private string _grammarSig = "";
        private string _lastPartial = "";

        public bool IsReady { get { return _model != IntPtr.Zero; } }
        public string PrimaryText { get; private set; }
        public List<PinyinFuzzyMatcher.MatchResult> LastMatches { get; private set; }

        public NativeVoskEngine()
        {
            LastMatches = new List<PinyinFuzzyMatcher.MatchResult>();
        }

        public void Initialize(string nativeBinDir, string modelDir)
        {
            lock (_lock)
            {
                if (_model != IntPtr.Zero) return;
                SetDllDirectory(nativeBinDir);
                vosk_set_log_level(-1);
                _model = vosk_model_new(ToUtf8Z(modelDir));
                if (_model == IntPtr.Zero)
                    throw new InvalidOperationException("无法加载本地离线 Vosk 模型：" + modelDir);
                _mainRec = vosk_recognizer_new(_model, 16000.0f);
            }
        }

        public string ProcessRealtimeFrame(short[] pcm, int length, IList<WatchTask> tasks, out bool isFinal, out PinyinFuzzyMatcher.MatchResult match)
        {
            isFinal = false;
            match = null;
            lock (_lock)
            {
                if (_model == IntPtr.Zero || _mainRec == IntPtr.Zero || length <= 0) return null;
                UpdateBiasedGrammarLocked(tasks);

                IntPtr mainRec = _mainRec;
                IntPtr biasRec = _biasedRec;
                Task<string> biasTask = null;
                if (biasRec != IntPtr.Zero)
                {
                    biasTask = Task.Run(() =>
                    {
                        int bf = vosk_recognizer_accept_waveform_s(biasRec, pcm, length);
                        string bJson = PtrToUtf8(bf != 0 ? vosk_recognizer_result(biasRec) : vosk_recognizer_partial_result(biasRec));
                        return ExtractJsonText(bJson, bf != 0 ? "text" : "partial");
                    });
                }

                int f = vosk_recognizer_accept_waveform_s(mainRec, pcm, length);
                isFinal = (f != 0);
                string mainJson = PtrToUtf8(isFinal ? vosk_recognizer_result(mainRec) : vosk_recognizer_partial_result(mainRec));
                string mainText = ExtractJsonText(mainJson, isFinal ? "text" : "partial");
                PrimaryText = mainText;

                string biasedText = biasTask != null ? biasTask.GetAwaiter().GetResult() : "";

                string display = !string.IsNullOrEmpty(mainText) ? mainText : biasedText;
                if (string.IsNullOrEmpty(display)) {
                    if (isFinal) _lastPartial = "";
                    LastMatches = new List<PinyinFuzzyMatcher.MatchResult>();
                    return null;
                }
                string signature=mainText+"|"+biasedText;
                if (!isFinal && signature == _lastPartial) { LastMatches = new List<PinyinFuzzyMatcher.MatchResult>(); return null; }
                _lastPartial = isFinal ? "" : signature;

                LastMatches = PickAllMatches(mainText, biasedText, tasks);
                match = LastMatches.Count > 0 ? LastMatches[0] : null;
                return display;
            }
        }

        /// <summary>
        /// 独立一次性离线 WAV 解码（新建局部临时 Recognizer，与真麦流式会话完全物理隔离）。
        /// </summary>
        public string TranscribeOfflinePcm(short[] pcm16k, IList<WatchTask> tasks, out PinyinFuzzyMatcher.MatchResult match)
        {
            match = null;
            if (pcm16k == null || pcm16k.Length == 0) return "";

            IntPtr tempMain = IntPtr.Zero;
            IntPtr tempBias = IntPtr.Zero;
            try
            {
                lock (_lock)
                {
                    if (_model == IntPtr.Zero) return "";
                    tempMain = vosk_recognizer_new(_model, 16000.0f);
                    string gJson = BuildCharTokenGrammarJson(tasks);
                    tempBias = vosk_recognizer_new_grm(_model, 16000.0f, ToUtf8Z(gJson));
                }
                if (tempMain == IntPtr.Zero) return "";

                short[] slice = new short[1600];
                int idx = 0;
                while (idx < pcm16k.Length)
                {
                    int len = Math.Min(1600, pcm16k.Length - idx);
                    Array.Copy(pcm16k, idx, slice, 0, len);
                    vosk_recognizer_accept_waveform_s(tempMain, slice, len);
                    if (tempBias != IntPtr.Zero) vosk_recognizer_accept_waveform_s(tempBias, slice, len);
                    idx += len;
                }

                string mainText = ExtractJsonText(PtrToUtf8(vosk_recognizer_final_result(tempMain)), "text");
                string biasText = tempBias != IntPtr.Zero
                    ? ExtractJsonText(PtrToUtf8(vosk_recognizer_final_result(tempBias)), "text")
                    : "";

                LastMatches = PickAllMatches(mainText, biasText, tasks);
                match = LastMatches.Count > 0 ? LastMatches[0] : null;
                return !string.IsNullOrEmpty(mainText) ? mainText : biasText;
            }
            finally
            {
                if (tempMain != IntPtr.Zero) vosk_recognizer_free(tempMain);
                if (tempBias != IntPtr.Zero) vosk_recognizer_free(tempBias);
            }
        }

        public string TranscribePrimaryPcm(short[] pcm)
        {
            IntPtr rec;
            lock(_lock) { if(_model==IntPtr.Zero)return "";rec=vosk_recognizer_new(_model,16000f); }
            if(rec==IntPtr.Zero)throw new InvalidOperationException("无法创建独立复核识别器");
            try {
                var parts=new List<string>();var frame=new short[1600];
                for(int offset=0;offset<pcm.Length;offset+=1600) {
                    int count=Math.Min(1600,pcm.Length-offset);Array.Copy(pcm,offset,frame,0,count);
                    if(vosk_recognizer_accept_waveform_s(rec,frame,count)!=0) {
                        string text=ExtractJsonText(PtrToUtf8(vosk_recognizer_result(rec)),"text");
                        if(text.Length>0)parts.Add(text);
                    }
                }
                Array.Clear(frame,0,frame.Length);
                string last=ExtractJsonText(PtrToUtf8(vosk_recognizer_final_result(rec)),"text");
                if(last.Length>0)parts.Add(last);
                return string.Join("",parts.ToArray());
            } finally { vosk_recognizer_free(rec); }
        }

        // Separate full-vocabulary recognizer: alternatives never inherit the task grammar.
        public IList<string> TranscribePrimaryAlternatives(short[] pcm)
        {
            IntPtr rec;
            lock(_lock) { if(_model==IntPtr.Zero)return new List<string>();rec=vosk_recognizer_new(_model,16000f); }
            if(rec==IntPtr.Zero)throw new InvalidOperationException("无法创建独立候选复核识别器");
            var frame=new short[1600];
            try {
                vosk_recognizer_set_max_alternatives(rec,3);
                var texts=new List<string>();var seen=new HashSet<string>();
                Action<string> collect=delegate(string json) {
                    var obj=new System.Web.Script.Serialization.JavaScriptSerializer().DeserializeObject(json) as Dictionary<string,object>;
                    object value;
                    if(obj==null || !obj.TryGetValue("alternatives",out value))return;
                    var entries=value as object[];if(entries==null)return;
                    foreach(var entry in entries) {
                        var fields=entry as Dictionary<string,object>;object text;
                        if(fields==null || !fields.TryGetValue("text",out text))continue;
                        string normalized=Convert.ToString(text).Replace(" ","").Trim();
                        if(normalized.Length>0 && texts.Count<24 && seen.Add(normalized))texts.Add(normalized);
                    }
                };
                for(int offset=0;offset<pcm.Length;offset+=1600) {
                    int count=Math.Min(1600,pcm.Length-offset);Array.Copy(pcm,offset,frame,0,count);
                    if(vosk_recognizer_accept_waveform_s(rec,frame,count)!=0)collect(PtrToUtf8(vosk_recognizer_result(rec)));
                }
                collect(PtrToUtf8(vosk_recognizer_final_result(rec)));
                return texts; // Keep segments separate; never splice alternatives into a new identifier.
            } finally {Array.Clear(frame,0,frame.Length);vosk_recognizer_free(rec);}
        }

        private void UpdateBiasedGrammarLocked(IList<WatchTask> tasks)
        {
            StringBuilder sbSig = new StringBuilder();
            if (tasks != null)
            {
                foreach (WatchTask t in tasks)
                {
                    if (t.IsActive) sbSig.Append(t.Keyword).Append('|');
                }
            }
            string sig = sbSig.ToString();
            if (sig == _grammarSig) return;
            _grammarSig = sig;

            if (_biasedRec != IntPtr.Zero)
            {
                vosk_recognizer_free(_biasedRec);
                _biasedRec = IntPtr.Zero;
            }
            if (sig.Length == 0) return;
            string gJson = BuildCharTokenGrammarJson(tasks);
            _biasedRec = vosk_recognizer_new_grm(_model, 16000.0f, ToUtf8Z(gJson));
        }

        /// <summary>
        /// 构建动态词元 Grammar；模型不支持的词元可能被忽略，不能视为独立命中证据。
        /// </summary>
        private static string BuildCharTokenGrammarJson(IList<WatchTask> tasks)
        {
            HashSet<string> tokens = new HashSet<string>();
            string baseChars = "请号顾客取餐到前台窗口诊室就诊检票登机即将站准备下车变更至改道一二三四五六七八九零十百千幺";
            foreach (char c in baseChars) tokens.Add(c.ToString());
            string[] baseWords = {
                "顾客", "前台", "检票", "检票口", "登机口", "即将", "准备", "下车", "列车", "旅客", "变更", "同学",
                "诶", "爱", "艾", "啊", "比", "币", "必", "西", "希", "弟", "帝", "的", "伊", "艾弗", "吉", "及",
                "杰", "凯", "艾尔", "艾姆", "恩", "欧", "屁", "丘", "阿尔", "艾斯", "踢", "优", "维", "达不溜", "艾克斯", "歪", "贼"
            };
            foreach (string w in baseWords) tokens.Add(w);

            if (tasks != null)
            {
                Regex digitRx = new Regex(@"\d{1,4}");
                foreach (WatchTask t in tasks)
                {
                    if (!t.IsActive || string.IsNullOrEmpty(t.Keyword)) continue;
                    foreach (char ch in t.Keyword)
                    {
                        if (ch >= 0x4E00 && ch <= 0x9FA5) tokens.Add(ch.ToString());
                    }
                    foreach (Match m in digitRx.Matches(t.Keyword))
                    {
                        foreach (string numWord in PinyinFuzzyMatcher.NumberToChineseWords(m.Value))
                        {
                            tokens.Add(numWord);
                            tokens.Add(numWord + "号");
                            foreach (char nc in numWord) tokens.Add(nc.ToString());
                        }
                    }
                }
            }
            tokens.Add("[unk]");

            StringBuilder sb = new StringBuilder("[");
            bool first = true;
            foreach (string tk in tokens)
            {
                if (!first) sb.Append(',');
                first = false;
                sb.Append('"').Append(tk).Append('"');
            }
            sb.Append(']');
            return sb.ToString();
        }

        internal static PinyinFuzzyMatcher.MatchResult PickOneMatch(PinyinFuzzyMatcher.MatchResult main, PinyinFuzzyMatcher.MatchResult bias, string mainText)
        {
            if (main != null && main.Level == MatchLevel.HIGH_CONFIDENCE) return main;
            if (bias == null) return main;
            if (QueueNumberMatcher.CanHandle(bias.Task)) {
                if (QueueNumberMatcher.HasConflictingNumber(mainText, bias.Task) || main == null || main.Task.Id != bias.Task.Id) return main;
                float score = Math.Min(.89f, Math.Min(bias.Confidence, bias.Task.HighThreshold - .01f));
                return score > main.Confidence && score >= bias.Task.FuzzyThreshold ?
                    new PinyinFuzzyMatcher.MatchResult { Task = main.Task, Confidence = score, Level = MatchLevel.FUZZY_SUSPECT, MatchedSnippet = main.MatchedSnippet } : main;
            }
            int cleanKwLen = PinyinFuzzyMatcher.CleanLength(bias.Task.Keyword);
            float bounded = Math.Min(.89f, Math.Min(bias.Confidence, bias.Task.HighThreshold - .01f));
            if (main == null) {
                if (!string.IsNullOrWhiteSpace(mainText) && cleanKwLen <= 3) return null;
                return bounded >= bias.Task.FuzzyThreshold ?
                    new PinyinFuzzyMatcher.MatchResult { Task = bias.Task, Confidence = bounded, Level = MatchLevel.FUZZY_SUSPECT, MatchedSnippet = bias.MatchedSnippet } : null;
            }
            if (bias.Task.Id != main.Task.Id) return main;
            float merged = Math.Max(main.Confidence, bounded);
            return merged >= bias.Task.FuzzyThreshold ?
                new PinyinFuzzyMatcher.MatchResult { Task = main.Task, Confidence = merged, Level = MatchLevel.FUZZY_SUSPECT, MatchedSnippet = main.MatchedSnippet } : main;
        }

        internal static List<PinyinFuzzyMatcher.MatchResult> PickAllMatches(string mainText, string biasText, IList<WatchTask> tasks)
        {
            var mainMatches = !string.IsNullOrEmpty(mainText) ? PinyinFuzzyMatcher.MatchAll(mainText, tasks) : new List<PinyinFuzzyMatcher.MatchResult>();
            var biasMatches = !string.IsNullOrEmpty(biasText) ? PinyinFuzzyMatcher.MatchAll(biasText, tasks) : new List<PinyinFuzzyMatcher.MatchResult>();
            if (mainMatches.Count == 0 && biasMatches.Count == 0) return new List<PinyinFuzzyMatcher.MatchResult>();
            var mainMap = new Dictionary<string, PinyinFuzzyMatcher.MatchResult>();
            var biasMap = new Dictionary<string, PinyinFuzzyMatcher.MatchResult>();
            var ids = new List<string>();
            var seenIds = new HashSet<string>();
            foreach (var m in mainMatches) { mainMap[m.Task.Id] = m; if (seenIds.Add(m.Task.Id)) ids.Add(m.Task.Id); }
            foreach (var b in biasMatches) { biasMap[b.Task.Id] = b; if (seenIds.Add(b.Task.Id)) ids.Add(b.Task.Id); }

            var combined = new List<PinyinFuzzyMatcher.MatchResult>();
            foreach (string id in ids) {
                PinyinFuzzyMatcher.MatchResult m; mainMap.TryGetValue(id, out m);
                PinyinFuzzyMatcher.MatchResult b; biasMap.TryGetValue(id, out b);
                var chosen = PickOneMatch(m, b, mainText);
                if (chosen != null) combined.Add(chosen);
            }
            combined.Sort(delegate(PinyinFuzzyMatcher.MatchResult a, PinyinFuzzyMatcher.MatchResult b) {
                int ra = a.Level == MatchLevel.HIGH_CONFIDENCE ? 2 : 1;
                int rb = b.Level == MatchLevel.HIGH_CONFIDENCE ? 2 : 1;
                if (rb != ra) return rb.CompareTo(ra);
                int cmpConf = b.Confidence.CompareTo(a.Confidence);
                if (cmpConf != 0) return cmpConf;
                string ka = (a.Task.Keyword ?? "").Trim().ToUpperInvariant();
                string kb = (b.Task.Keyword ?? "").Trim().ToUpperInvariant();
                int cmpKw = string.CompareOrdinal(ka, kb);
                if (cmpKw != 0) return cmpKw;
                return string.CompareOrdinal(a.Task.Id ?? "", b.Task.Id ?? "");
            });
            return combined;
        }

        private static PinyinFuzzyMatcher.MatchResult PickBestMatch(string mainText, string biasText, IList<WatchTask> tasks)
        {
            var all = PickAllMatches(mainText, biasText, tasks);
            return all.Count > 0 ? all[0] : null;
        }

        private static string ExtractJsonText(string json, string key)
        {
            if (string.IsNullOrEmpty(json)) return "";
            string needle = "\"" + key + "\"";
            int keyIdx = json.IndexOf(needle, StringComparison.Ordinal);
            if (keyIdx < 0) return "";
            int colon = json.IndexOf(':', keyIdx + needle.Length);
            if (colon < 0) return "";
            int q1 = colon + 1;
            while (q1 < json.Length && char.IsWhiteSpace(json[q1])) q1++;
            if (q1 >= json.Length || json[q1] != '"') return "";
            int contentStart = q1 + 1;
            int q2 = json.IndexOf('"', contentStart);
            if (q2 < contentStart) return "";
            string raw = json.Substring(contentStart, q2 - contentStart);
            return raw.IndexOf('\\') >= 0
                ? Regex.Unescape(raw).Replace("[unk]", "").Replace(" ", "").Trim()
                : raw.Replace("[unk]", "").Replace(" ", "").Trim();
        }

        private static byte[] ToUtf8Z(string s)
        {
            byte[] b = Encoding.UTF8.GetBytes(s ?? "");
            byte[] z = new byte[b.Length + 1];
            Buffer.BlockCopy(b, 0, z, 0, b.Length);
            return z;
        }

        private static string PtrToUtf8(IntPtr p)
        {
            if (p == IntPtr.Zero) return "";
            int len = 0;
            while (Marshal.ReadByte(p, len) != 0) len++;
            if (len == 0) return "";
            byte[] buf = new byte[len];
            Marshal.Copy(p, buf, 0, len);
            return Encoding.UTF8.GetString(buf);
        }

        public string FlushRealtimeSession(IList<WatchTask> tasks, out PinyinFuzzyMatcher.MatchResult match)
        {
            match = null;
            lock (_lock)
            {
                if (_model == IntPtr.Zero || _mainRec == IntPtr.Zero) return null;
                string mainText = ExtractJsonText(PtrToUtf8(vosk_recognizer_final_result(_mainRec)), "text");
                PrimaryText = mainText;
                string biasedText = _biasedRec != IntPtr.Zero
                    ? ExtractJsonText(PtrToUtf8(vosk_recognizer_final_result(_biasedRec)), "text")
                    : "";
                vosk_recognizer_reset(_mainRec);
                if (_biasedRec != IntPtr.Zero) vosk_recognizer_reset(_biasedRec);
                _lastPartial = "";
                string display = !string.IsNullOrEmpty(mainText) ? mainText : biasedText;
                if (string.IsNullOrEmpty(display)) { LastMatches = new List<PinyinFuzzyMatcher.MatchResult>(); return null; }
                LastMatches = PickAllMatches(mainText, biasedText, tasks);
                match = LastMatches.Count > 0 ? LastMatches[0] : null;
                return display;
            }
        }

        public void ResetRealtimeSession()
        {
            lock (_lock)
            {
                if (_mainRec != IntPtr.Zero) vosk_recognizer_reset(_mainRec);
                if (_biasedRec != IntPtr.Zero) vosk_recognizer_reset(_biasedRec);
                _lastPartial = "";
            }
        }

        public void Dispose()
        {
            lock (_lock)
            {
                if (_mainRec != IntPtr.Zero) { vosk_recognizer_free(_mainRec); _mainRec = IntPtr.Zero; }
                if (_biasedRec != IntPtr.Zero) { vosk_recognizer_free(_biasedRec); _biasedRec = IntPtr.Zero; }
                if (_model != IntPtr.Zero) { vosk_model_free(_model); _model = IntPtr.Zero; }
            }
        }
    }

    /// <summary>
    /// Windows 原生 WinMM 16kHz 16-bit PCM 物理麦克风实时流采集器（零外部库依赖）。
    /// </summary>
    public sealed class CrossDeviceSyncBus : IDisposable
    {
        const int PhonePort=45820, WearPort=45821;
        readonly Action<string> _onRemoteReplay, _onHeartbeat;
        readonly Action<string,string> _onRemoteEventReplay;
        volatile bool _enabled;
        System.Net.Sockets.UdpClient _listener;
        Thread _listenThread;
        AuthenticatedSyncCodec _codec;
        string _connected;
        long _seenAt;
        public bool IsEnabled { get { return _enabled; } }
        public string ConnectedWearIp { get { return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()-_seenAt < 15000 ? _connected : null; } }
        public CrossDeviceSyncBus(Action<string> onRemoteReplay,Action<string> onHeartbeat,Action<string,string> onRemoteEventReplay=null) {
            _onRemoteReplay=onRemoteReplay; _onHeartbeat=onHeartbeat; _onRemoteEventReplay=onRemoteEventReplay;
        }
        public void ConfigurePairingCode(string code) { _codec=new AuthenticatedSyncCodec(code); _connected=null; _seenAt=0; }
        public void SetEnabled(bool enabled)
        {
            if (_enabled==enabled) return;
            if (!enabled) { _enabled=false; StopListen(); return; }
            if (_codec==null) throw new InvalidOperationException("请先设置连接码");
            try {
                _listener=new System.Net.Sockets.UdpClient(PhonePort);
                _listener.Client.ReceiveTimeout=1000;
                _enabled=true;
                var socket=_listener;
                _listenThread=new Thread(delegate(){ ListenLoop(socket); }){IsBackground=true};
                _listenThread.Start();
            } catch { _enabled=false; StopListen(); throw; }
        }
        public void BroadcastAlert(AlertEvent ev)
        {
            if(!_enabled || _codec==null) return;
            string body=new System.Web.Script.Serialization.JavaScriptSerializer().Serialize(new { type="ALERT",id=ev.Id,title=ev.Title,transcript=ev.Transcript,level=ev.Level.ToString(),
                confidence=ev.Confidence,timestampMs=ev.TimestampMs,provenance=ev.Provenance,processingLabel=ev.ProcessingLabel });
            string packet=_codec.Encode(body,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            string peer=ConnectedWearIp;
            var targets=peer==null?DiscoverSubnetBroadcasts():new List<string>{peer};
            foreach(string host in targets) try { Send(packet,host); } catch {}
        }
        void Send(string message,string host)
        {
            var address=IPAddress.Parse(host);
            if(host!="255.255.255.255" && !IsPrivateLanAddress(address)) return;
            byte[] data=Encoding.UTF8.GetBytes(message);
            using(var client=new System.Net.Sockets.UdpClient()) { client.EnableBroadcast=true; client.Send(data,data.Length,new IPEndPoint(address,WearPort)); }
        }
        void ListenLoop(System.Net.Sockets.UdpClient listener)
        {
            while(_enabled && ReferenceEquals(listener,_listener)) try {
                var sender=new IPEndPoint(IPAddress.Any,0);
                byte[] bytes;
                try { bytes=listener.Receive(ref sender); }
                catch(System.Net.Sockets.SocketException ex) { if(ex.SocketErrorCode==System.Net.Sockets.SocketError.TimedOut) continue; throw; }
                if(!IsPrivateLanAddress(sender.Address)) continue;
                string plain=_codec.Decode(Encoding.UTF8.GetString(bytes),DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                if(plain==null) continue;
                var fields=new System.Web.Script.Serialization.JavaScriptSerializer().Deserialize<Dictionary<string,object>>(plain);
                if(fields==null || !fields.ContainsKey("type")) continue;
                string type=Convert.ToString(fields["type"]);
                if(type!="CMD_HEARTBEAT" && type!="CMD_REPLAY_5S") continue;
                string peer=sender.Address.ToString(); _connected=peer; _seenAt=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                if(_onHeartbeat!=null) _onHeartbeat(peer);
                if(type=="CMD_REPLAY_5S") {
                    string eventId=fields.ContainsKey("eventId") ? Convert.ToString(fields["eventId"]) : "";
                    if(!String.IsNullOrWhiteSpace(eventId) && _onRemoteEventReplay!=null) _onRemoteEventReplay(peer,eventId);
                    else if(_onRemoteReplay!=null) _onRemoteReplay(peer);
                }
                else {
                    string ack=_onRemoteEventReplay==null ? "{\"type\":\"HEARTBEAT_ACK\"}" : "{\"type\":\"HEARTBEAT_ACK\",\"eventReplay\":true}";
                    Send(_codec.Encode(ack,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()),peer);
                }
            } catch { if(!_enabled) break; }
        }
        void StopListen() { _connected=null; _seenAt=0; var socket=_listener; _listener=null; try{if(socket!=null)socket.Close();}catch{} }

        public static bool IsPrivateLanAddress(IPAddress addr)
        {
            if (addr == null) return false;
            if (IPAddress.IsLoopback(addr)) return true;
            byte[] b = addr.GetAddressBytes();
            if (b.Length == 4)
            {
                if (b[0] == 10 || b[0] == 127) return true;
                if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return true;
                if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return true;
                if (b[0] == 192 && b[1] == 168) return true;
                if (b[0] == 169 && b[1] == 254) return true;
            }
            return false;
        }

        static bool IsVirtualAdapter(NetworkInterface ni)
        {
            string label = ((ni.Name ?? "") + " " + (ni.Description ?? "")).ToLowerInvariant();
            foreach (string kw in new[] { "virtual", "vmware", "vbox", "wsl", "hyper-v", "vethernet", "docker", "tap", "tun", "loopback", "bridge" })
                if (label.Contains(kw)) return true;
            return false;
        }

        private static readonly object LanIpCacheLock = new object();
        private static string _cachedLanIp;
        private static long _cachedLanIpAtMs;

        public static string FindLocalLanIp(bool forceRefresh = false)
        {
            long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            lock (LanIpCacheLock)
            {
                if (!forceRefresh && _cachedLanIp != null && now - _cachedLanIpAtMs < 5000L)
                {
                    return _cachedLanIp;
                }
            }
            string resolved;
            try
            {
                var physical = new List<string>();
                var virtualList = new List<string>();
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                        continue;
                    var bucket = IsVirtualAdapter(ni) ? virtualList : physical;
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && IsPrivateLanAddress(ua.Address))
                        {
                            string ip = ua.Address.ToString();
                            if (!ip.StartsWith("169.254.")) bucket.Add(ip);
                        }
                    }
                }
                var candidates = physical.Count > 0 ? physical : virtualList;
                resolved = candidates.Count > 0 ? candidates[0] : "127.0.0.1";
                foreach (string ip in candidates) { if (ip.StartsWith("192.168.")) { resolved = ip; break; } }
                if (!resolved.StartsWith("192.168."))
                {
                    foreach (string ip in candidates) { if (ip.StartsWith("10.") || ip.StartsWith("172.") || ip.StartsWith("100.")) { resolved = ip; break; } }
                }
            }
            catch { resolved = "127.0.0.1"; }
            lock (LanIpCacheLock)
            {
                _cachedLanIp = resolved;
                _cachedLanIpAtMs = now;
            }
            return resolved;
        }

        public static List<string> DiscoverSubnetBroadcasts()
        {
            List<string> list = new List<string>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                        continue;
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && ua.IPv4Mask != null)
                        {
                            byte[] ip = ua.Address.GetAddressBytes();
                            byte[] mask = ua.IPv4Mask.GetAddressBytes();
                            byte[] bcast = new byte[4];
                            for (int i = 0; i < 4; i++) bcast[i] = (byte)(ip[i] | (mask[i] ^ 255));
                            IPAddress ba = new IPAddress(bcast);
                            if (IsPrivateLanAddress(ba)) list.Add(ba.ToString());
                        }
                    }
                }
            }
            catch { }
            if (!list.Contains("255.255.255.255")) list.Add("255.255.255.255");
            return list;
        }

        public void Dispose() { SetEnabled(false); }
    }
}
