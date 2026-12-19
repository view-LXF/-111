using System;
using System.IO;
using System.Text;
using EchoGuardDesktop;
class DolphinBatch {
    public static void Main(string[] args) {
        Console.InputEncoding = new UTF8Encoding(false);
        Console.OutputEncoding = new UTF8Encoding(false);
        using (var engine = new DialectSpeechEngine()) {
            engine.Initialize(AppDomain.CurrentDomain.BaseDirectory, Path.GetFullPath(args[0]));
            string line;
            while ((line = Console.ReadLine()) != null) {
                byte[] bytes = Convert.FromBase64String(line);
                short[] pcm = new short[bytes.Length/2];
                Buffer.BlockCopy(bytes, 0, pcm, 0, bytes.Length);
                Console.WriteLine(engine.Transcribe(pcm).Replace("\r","").Replace("\n",""));
            }
        }
    }
}
