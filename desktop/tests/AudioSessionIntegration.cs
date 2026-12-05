using System;
using System.Diagnostics;
using System.IO;
using System.Media;
using System.Text;
using System.Threading;

namespace EchoGuardDesktop
{
    public static class AudioSessionIntegration
    {
        public static int Main(string[] args)
        {
            Console.OutputEncoding=new UTF8Encoding(false);
            if(args.Length>0 && args[0]=="host") {
                using(var stream=new MemoryStream())
                using(var writer=new BinaryWriter(stream)) {
                    writer.Write(Encoding.ASCII.GetBytes("RIFF"));writer.Write(36+16000);
                    writer.Write(Encoding.ASCII.GetBytes("WAVEfmt "));writer.Write(16);writer.Write((short)1);writer.Write((short)1);
                    writer.Write(8000);writer.Write(16000);writer.Write((short)2);writer.Write((short)16);
                    writer.Write(Encoding.ASCII.GetBytes("data"));writer.Write(16000);
                    for(int i=0;i<8000;i++)writer.Write((short)(i%2==0?1:-1));
                    stream.Position=0;
                    using(var player=new SoundPlayer(stream)) {
                        player.PlayLooping();Console.WriteLine("READY");Thread.Sleep(10000);player.Stop();
                    }
                }
                return 0;
            }
            Process host=null;
            try {
                host=Process.Start(new ProcessStartInfo {
                    FileName=System.Reflection.Assembly.GetExecutingAssembly().Location,Arguments="host",
                    UseShellExecute=false,CreateNoWindow=true,WindowStyle=ProcessWindowStyle.Hidden,
                    RedirectStandardOutput=true,RedirectStandardError=true
                });
                if(!host.StandardOutput.ReadLine().Contains("READY"))throw new Exception("audio host did not start");
                float? original=null;
                for(int i=0;i<40 && !original.HasValue;i++){Thread.Sleep(50);original=SystemAudioDucker.ReadProcessVolume(host.Id);}
                if(!original.HasValue || original.Value<.001f)throw new Exception("controlled audio session unavailable");
                using(var ducker=new SystemAudioDucker()) {
                    int count=ducker.Duck(.2f,host.Id);
                    if(count<1)throw new Exception("controlled session not ducked, count="+count+": "+ducker.Error);
                    float? lowered=SystemAudioDucker.ReadProcessVolume(host.Id);
                    if(!lowered.HasValue || Math.Abs(lowered.Value-original.Value*.2f)>.001f)throw new Exception("attenuation not applied");
                    ducker.Restore();
                    float? restored=SystemAudioDucker.ReadProcessVolume(host.Id);
                    if(!restored.HasValue || Math.Abs(restored.Value-original.Value)>.001f)throw new Exception("volume not restored");
                    Console.WriteLine("AUDIO_SESSION_PASS original="+original.Value+" ducked="+lowered.Value+" restored="+restored.Value);
                }
                return 0;
            } catch(Exception error){Console.Error.WriteLine(error.ToString());return 1;}
            finally{if(host!=null){try{if(!host.HasExited)host.Kill();}catch{}host.Dispose();}}
        }
    }
}
