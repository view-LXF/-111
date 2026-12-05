using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Web.Script.Serialization;
using EchoGuardDesktop;

public static class MatchingPerformanceProbe
{
    public static int Main(string[] args)
    {
        PinyinFuzzyMatcher.LoadPinyinDictionary(Path.Combine(args[0],"desktop/assets/pinyin_map.txt"));
        var cases=new Dictionary<string,List<WatchTask>> {
            {"numeric",new List<WatchTask>{new WatchTask{Id="n",Keyword="A38",Category=TaskCategory.QUEUE_NUMBER}}},
            {"short_name",new List<WatchTask>{new WatchTask{Id="s",Keyword="王建国",Category=TaskCategory.PERSONAL_NAME}}}
        };
        var report=new Dictionary<string,object>();
        foreach(var pair in cases) {
            string text=pair.Key=="numeric"?"请A38号顾客到二号窗口取餐":"刚才见过他，请王见国到前台";
            for(int i=0;i<200;i++)PinyinFuzzyMatcher.MatchBest(text,pair.Value);
            var durations=new List<double>();
            for(int i=0;i<2000;i++) {
                long begin=Stopwatch.GetTimestamp();
                PinyinFuzzyMatcher.MatchBest(text,pair.Value);
                durations.Add((Stopwatch.GetTimestamp()-begin)*1000.0/Stopwatch.Frequency);
            }
            durations.Sort();
            var result=new {iterations=durations.Count,p50_ms=durations[durations.Count/2],p95_ms=durations[(int)(durations.Count*.95)],max_ms=durations[durations.Count-1]};
            report[pair.Key]=result;
            Console.WriteLine("PERF_MATCH "+pair.Key+" "+new JavaScriptSerializer().Serialize(result));
        }

        // STFT 3s (48000 samples) & zero-copy waveform peaks benchmark
        var pcm3s = new short[48000];
        var rng = new Random(42);
        for (int i = 0; i < pcm3s.Length; i++) pcm3s[i] = (short)(8000 * Math.Sin(2 * Math.PI * 800 * i / 16000.0) + rng.Next(-500, 501));
        float ignoredGain;
        for (int i = 0; i < 3; i++) SpectralVoiceEnhancer.Enhance(pcm3s, out ignoredGain);
        var stftTimes = new List<double>();
        for (int i = 0; i < 20; i++) {
            long begin = Stopwatch.GetTimestamp();
            SpectralVoiceEnhancer.Enhance(pcm3s, out ignoredGain);
            stftTimes.Add((Stopwatch.GetTimestamp() - begin) * 1000.0 / Stopwatch.Frequency);
        }
        stftTimes.Sort();
        var stftStat = new { iterations = stftTimes.Count, p50_ms = stftTimes[stftTimes.Count / 2], p95_ms = stftTimes[(int)(stftTimes.Count * 0.95)], max_ms = stftTimes[stftTimes.Count - 1] };
        report["stft_3s"] = stftStat;
        Console.WriteLine("PERF_STFT_3S " + new JavaScriptSerializer().Serialize(stftStat));

        var ring = new CircularAudioBuffer();
        ring.Write(pcm3s, pcm3s.Length);
        for (int i = 0; i < 50; i++) ring.RecentWaveformPeaks(36);
        var peakTimes = new List<double>();
        for (int i = 0; i < 500; i++) {
            long begin = Stopwatch.GetTimestamp();
            ring.RecentWaveformPeaks(36);
            peakTimes.Add((Stopwatch.GetTimestamp() - begin) * 1000.0 / Stopwatch.Frequency);
        }
        peakTimes.Sort();
        var peakStat = new { iterations = peakTimes.Count, p50_ms = peakTimes[peakTimes.Count / 2], p95_ms = peakTimes[(int)(peakTimes.Count * 0.95)], max_ms = peakTimes[peakTimes.Count - 1] };
        report["waveform_peaks"] = peakStat;
        Console.WriteLine("PERF_WAVEFORM_PEAKS " + new JavaScriptSerializer().Serialize(peakStat));

        report["scope"]="In-process matching and DSP on this Windows host; excludes ASR, microphone, UI, network and earphone latency";
        File.WriteAllText(args[1],new JavaScriptSerializer().Serialize(report),new System.Text.UTF8Encoding(false));
        return 0;
    }
}
