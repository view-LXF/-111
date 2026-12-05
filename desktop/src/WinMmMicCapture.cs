using System;
using System.Runtime.InteropServices;
using System.Threading;

namespace EchoGuardDesktop
{
    /// <summary>Event-driven capture: no model work or wave calls run inside a native callback.</summary>
    public sealed class WinMmMicCapture : IDisposable
    {
        [StructLayout(LayoutKind.Sequential,Pack=2)]
        struct WAVEFORMATEX { public ushort Tag,Channels;public uint Rate,BytesPerSecond;public ushort BlockAlign,Bits,Extra; }
        [StructLayout(LayoutKind.Sequential)]
        struct WAVEHDR {
            public IntPtr Data;public uint Length,Recorded;public IntPtr User;
            public uint Flags,Loops;public IntPtr Next,Reserved;
        }
        [DllImport("winmm.dll")] static extern int waveInGetNumDevs();
        [DllImport("winmm.dll")] static extern int waveInOpen(out IntPtr handle,int device,ref WAVEFORMATEX format,IntPtr callback,IntPtr instance,int flags);
        [DllImport("winmm.dll")] static extern int waveInPrepareHeader(IntPtr handle,IntPtr header,int size);
        [DllImport("winmm.dll")] static extern int waveInUnprepareHeader(IntPtr handle,IntPtr header,int size);
        [DllImport("winmm.dll")] static extern int waveInAddBuffer(IntPtr handle,IntPtr header,int size);
        [DllImport("winmm.dll")] static extern int waveInStart(IntPtr handle);
        [DllImport("winmm.dll")] static extern int waveInReset(IntPtr handle);
        [DllImport("winmm.dll")] static extern int waveInClose(IntPtr handle);
        const int Samples=800,Count=8,CallbackEvent=0x00050000;
        readonly object _gate=new object();
        readonly IntPtr[] _headers=new IntPtr[Count],_buffers=new IntPtr[Count];
        readonly bool[] _prepared=new bool[Count];
        IntPtr _handle;
        AutoResetEvent _signal;
        Thread _worker;
        Action<short[],int> _onSamples;
        volatile bool _running;
        long _generation;
        public Action<string> OnError;
        public static bool HasMicrophone(){try{return waveInGetNumDevs()>0;}catch{return false;}}

        public bool Start(Action<short[],int> onSamples,out string error)
        {
            error="";
            if(_running)return true;
            Stop();
            if(!HasMicrophone()){error="没有可用的麦克风，可以先使用内置音频测试";return false;}
            try {
                lock(_gate) {
                    _onSamples=onSamples;
                    _signal=new AutoResetEvent(false);
                    var format=new WAVEFORMATEX{Tag=1,Channels=1,Rate=16000,BytesPerSecond=32000,BlockAlign=2,Bits=16};
                    Check(waveInOpen(out _handle,-1,ref format,_signal.SafeWaitHandle.DangerousGetHandle(),IntPtr.Zero,CallbackEvent),"打开麦克风");
                    int size=Marshal.SizeOf(typeof(WAVEHDR));
                    for(int i=0;i<Count;i++) {
                        _buffers[i]=Marshal.AllocHGlobal(Samples*2);_headers[i]=Marshal.AllocHGlobal(size);
                        Marshal.StructureToPtr(new WAVEHDR{Data=_buffers[i],Length=Samples*2},_headers[i],false);
                        Check(waveInPrepareHeader(_handle,_headers[i],size),"准备输入缓存");
                        _prepared[i]=true;
                        Check(waveInAddBuffer(_handle,_headers[i],size),"提交输入缓存");
                    }
                    _running=true;long generation=Interlocked.Increment(ref _generation);
                    var signal=_signal;
                    _worker=new Thread(delegate(){CaptureLoop(signal,generation);}){IsBackground=true,Name="EchoGuard microphone"};
                    _worker.Start();Check(waveInStart(_handle),"启动麦克风");
                }
                return true;
            } catch(Exception failure){error=failure.Message+"，请检查 Windows 麦克风隐私设置";Stop();return false;}
        }
        void CaptureLoop(AutoResetEvent signal,long generation)
        {
            long lastFrame=Environment.TickCount;
            try {
                while(_running && generation==Interlocked.Read(ref _generation)) {
                    signal.WaitOne(1000);
                    for(int i=0;i<Count;i++) {
                        short[] samples=null;
                        lock(_gate) {
                            if(!_running || generation!=Interlocked.Read(ref _generation))return;
                            var header=(WAVEHDR)Marshal.PtrToStructure(_headers[i],typeof(WAVEHDR));
                            if((header.Flags&1)==0)continue;
                            int count=Math.Min(Samples,(int)(header.Recorded/2));
                            if(count>0){samples=new short[count];Marshal.Copy(header.Data,samples,0,count);lastFrame=Environment.TickCount;}
                            Check(waveInAddBuffer(_handle,_headers[i],Marshal.SizeOf(typeof(WAVEHDR))),"读取麦克风");
                        }
                        if(samples!=null && _running && generation==Interlocked.Read(ref _generation))
                            _onSamples(samples,samples.Length);
                    }
                    if(unchecked(Environment.TickCount-(int)lastFrame)>5000)throw new InvalidOperationException("麦克风没有返回数据");
                }
            } catch(Exception error) {
                if(_running){_running=false;var handler=OnError;if(handler!=null)handler(error.Message);}
            }
        }
        public void Stop()
        {
            Thread worker;
            lock(_gate) {
                _running=false;Interlocked.Increment(ref _generation);worker=_worker;
                if(_signal!=null)try{_signal.Set();}catch{}
                if(_handle!=IntPtr.Zero)waveInReset(_handle);
            }
            bool joined = worker==null || worker==Thread.CurrentThread || worker.Join(2000);
            lock(_gate) {
                if(!joined) return;
                int size=Marshal.SizeOf(typeof(WAVEHDR));
                for(int i=0;i<Count;i++) {
                    if(_headers[i]!=IntPtr.Zero) {
                        int result=0;
                        if(_handle!=IntPtr.Zero && _prepared[i])result=waveInUnprepareHeader(_handle,_headers[i],size);
                        if(result==0 || !_prepared[i]) {
                            _prepared[i]=false;
                            Marshal.FreeHGlobal(_headers[i]);_headers[i]=IntPtr.Zero;
                            if(_buffers[i]!=IntPtr.Zero){Marshal.Copy(new short[Samples],0,_buffers[i],Samples);Marshal.FreeHGlobal(_buffers[i]);_buffers[i]=IntPtr.Zero;}
                        }
                    } else if(_buffers[i]!=IntPtr.Zero) {
                        Marshal.Copy(new short[Samples],0,_buffers[i],Samples);Marshal.FreeHGlobal(_buffers[i]);_buffers[i]=IntPtr.Zero;
                    }
                }
                if(_handle!=IntPtr.Zero){waveInClose(_handle);_handle=IntPtr.Zero;}
                if(_signal!=null){_signal.Dispose();_signal=null;}_worker=null;
            }
        }
        static void Check(int result,string operation){if(result!=0)throw new InvalidOperationException(operation+"失败，错误码 "+result);}
        public void Dispose(){Stop();}
    }
}
