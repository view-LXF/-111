using System;
using System.IO;
using System.Runtime.InteropServices;
using SherpaOnnx;

namespace EchoGuardDesktop
{
    /// <summary>
    /// 桌面端离线方言辅助识别引擎（基于 sherpa-onnx Dolphin CTC INT8 模型，纯内存句尾推理）。
    /// </summary>
    public sealed class DialectSpeechEngine : IDisposable
    {
        private const int SampleRate = 16000;
        private const int FrameSamples = 320;       // 20ms
        private const int PadSamples = 4000;        // 250ms 首尾保护垫
        private const int MaxWindowSamples = 160000; // 最长 10s
        private const int SilencePeakThreshold = 160;

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool SetDllDirectory(string lpPathName);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr LoadLibrary(string lpFileName);

        private readonly object _sync = new object();
        private OfflineRecognizer _recognizer;
        private volatile bool _isReady;

        public bool IsReady { get { return _isReady; } }

        /// <summary>在完成本地原生 DLL 释放与路径设置后初始化 Dolphin 离线识别器。</summary>
        public void Initialize(string binDirectory, string modelDirectory)
        {
            lock (_sync)
            {
                if (_recognizer != null) return;
                if (string.IsNullOrWhiteSpace(modelDirectory))
                    throw new ArgumentException("方言模型目录无效", "modelDirectory");

                string modelPath = Path.Combine(modelDirectory, "model.int8.onnx");
                string tokensPath = Path.Combine(modelDirectory, "tokens.txt");
                if (!File.Exists(modelPath) || !File.Exists(tokensPath))
                    throw new FileNotFoundException("未找到 Dolphin 离线方言模型文件", modelPath);

                if (!string.IsNullOrWhiteSpace(binDirectory) && Directory.Exists(binDirectory))
                {
                    SetDllDirectory(binDirectory);
                    string ort = Path.Combine(binDirectory, "onnxruntime.dll");
                    string capi = Path.Combine(binDirectory, "sherpa-onnx-c-api.dll");
                    if (File.Exists(ort)) LoadLibrary(ort);
                    if (File.Exists(capi)) LoadLibrary(capi);
                }

                int threads = Math.Max(2, Math.Min(4, Environment.ProcessorCount));
                var config = new OfflineRecognizerConfig();
                config.ModelConfig.Dolphin.Model = modelPath;
                config.ModelConfig.Tokens = tokensPath;
                config.ModelConfig.NumThreads = threads;
                config.ModelConfig.Debug = 0;
                config.ModelConfig.Provider = "cpu";

                _recognizer = new OfflineRecognizer(config);
                _isReady = true;
            }
        }

        /// <summary>对完整 16kHz PCM 句段进行静音裁剪与离线方言解码，推理后立即清零浮点缓冲区。</summary>
        public string Transcribe(short[] pcm16k)
        {
            lock (_sync)
            {
                if (_recognizer == null || pcm16k == null || pcm16k.Length == 0) return "";
                short[] trimmed = TrimSilenceAndCapWindow(pcm16k);
                if (trimmed.Length == 0) return "";
                float[] samples = new float[trimmed.Length];
                for (int i = 0; i < trimmed.Length; i++) samples[i] = trimmed[i] / 32768f;
                try
                {
                    using (OfflineStream stream = _recognizer.CreateStream())
                    {
                        stream.AcceptWaveform(SampleRate, samples);
                        _recognizer.Decode(stream);
                        string text = stream.Result != null ? stream.Result.Text : "";
                        return (text ?? "").Trim();
                    }
                }
                finally
                {
                    Array.Clear(samples, 0, samples.Length);
                    if (!ReferenceEquals(trimmed, pcm16k)) Array.Clear(trimmed, 0, trimmed.Length);
                }
            }
        }

        /// <summary>按 20ms 能量帧裁剪句段首尾静音，保留 250ms 保护边界并限制最长 10 秒。</summary>
        public static short[] TrimSilenceAndCapWindow(short[] pcm16k)
        {
            if (pcm16k == null || pcm16k.Length == 0) return new short[0];
            int firstActive = -1, lastActive = -1;
            for (int i = 0; i < pcm16k.Length; i += FrameSamples)
            {
                int end = Math.Min(pcm16k.Length, i + FrameSamples);
                int peak = 0;
                for (int j = i; j < end; j++)
                {
                    int v = Math.Abs((int)pcm16k[j]);
                    if (v > peak) peak = v;
                }
                if (peak >= SilencePeakThreshold)
                {
                    if (firstActive < 0) firstActive = i;
                    lastActive = end;
                }
            }
            if (firstActive < 0 || lastActive <= firstActive) return new short[0];
            int start = Math.Max(0, firstActive - PadSamples);
            int sliceEnd = Math.Min(pcm16k.Length, lastActive + PadSamples);
            if (sliceEnd - start > MaxWindowSamples) sliceEnd = start + MaxWindowSamples;
            if (start == 0 && sliceEnd == pcm16k.Length) return pcm16k;
            short[] outPcm = new short[sliceEnd - start];
            Array.Copy(pcm16k, start, outPcm, 0, outPcm.Length);
            return outPcm;
        }

        public void Dispose()
        {
            lock (_sync)
            {
                _isReady = false;
                if (_recognizer != null)
                {
                    _recognizer.Dispose();
                    _recognizer = null;
                }
            }
        }
    }
}
