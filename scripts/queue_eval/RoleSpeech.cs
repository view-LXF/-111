using System;
using System.IO;
using System.Text;
using System.Globalization;
using SherpaOnnx;

// Offline Chinese TTS only. The input contains just (case name, voice preset, text), no test labels.
class RoleSpeech
{
    public static void Main(string[] args)
    {
        var cfg = new OfflineTtsConfig();
        var root = Path.GetFullPath(args[0]);
        cfg.Model.Vits.Model = Path.Combine(root, "model.onnx");
        cfg.Model.Vits.Tokens = Path.Combine(root, "tokens.txt");
        cfg.Model.Vits.Lexicon = Path.Combine(root, "lexicon.txt");
        cfg.Model.Vits.NoiseScale = 0.0f;
        cfg.Model.Vits.NoiseScaleW = 0.0f;
        cfg.Model.Vits.LengthScale = 1.0f;
        cfg.Model.NumThreads = 1;
        cfg.Model.Provider = "cpu";
        cfg.Model.Debug = 0;
        using (var tts = new OfflineTts(cfg))
        {
            Console.WriteLine("Presets: {0}, rate: {1}", tts.NumSpeakers, tts.SampleRate);
            foreach (var line in File.ReadLines(args[1], Encoding.UTF8))
            {
                var pieces = line.Split('\t');
                if (pieces.Length != 3 || !System.Text.RegularExpressions.Regex.IsMatch(pieces[0], "^[a-z0-9_-]+$"))
                    throw new ArgumentException("Invalid sample");
                var id = int.Parse(pieces[1], CultureInfo.InvariantCulture);
                if (id < 0 || id >= tts.NumSpeakers) throw new ArgumentException("Invalid voice index");
                var output = Path.Combine(args[2], pieces[0] + ".wav");
                if (File.Exists(output)) throw new IOException("Expected an empty folder");
                var data = tts.Generate(pieces[2], 1.0f, id);
                try
                {
                    if (data.NumSamples == 0 || !data.SaveToWaveFile(output))
                        throw new IOException("Cannot synthesize " + pieces[0]);
                }
                finally { data.Dispose(); }
            }
        }
    }
}
