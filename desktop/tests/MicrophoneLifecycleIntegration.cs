using System;
using System.Text;
using System.Threading;
namespace EchoGuardDesktop
{
    public static class MicrophoneLifecycleIntegration
    {
        public static int Main()
        {
            Console.OutputEncoding=new UTF8Encoding(false);
            if(!WinMmMicCapture.HasMicrophone()){Console.WriteLine("MICROPHONE_SKIPPED no input device");return 2;}
            using(var microphone=new WinMmMicCapture()) {
                string failure="";microphone.OnError=delegate(string error){failure=error;};
                for(int round=0;round<3;round++) {
                    int total=0;string error;
                    if(!microphone.Start(delegate(short[] pcm,int count){
                        Interlocked.Add(ref total,count);
                        // No transcription or file output; immediately discard the test samples.
                        Array.Clear(pcm,0,pcm.Length);
                    },out error)){Console.Error.WriteLine("MICROPHONE_UNAVAILABLE "+error);return 2;}
                    Thread.Sleep(500);
                    microphone.Stop();int stopped=total;Thread.Sleep(120);
                    if(stopped==0 || total!=stopped || failure.Length>0){Console.Error.WriteLine("MICROPHONE_FAIL "+failure+" samples="+stopped);return 1;}
                    Console.WriteLine("MICROPHONE_PASS round="+round+" samples="+stopped+" stopped=true");
                }
            }
            return 0;
        }
    }
}
