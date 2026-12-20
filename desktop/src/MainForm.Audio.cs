using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Threading;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        void ToggleMonitoring()
        {
            if(_isMonitoring) {
                _isMonitoring=false; Interlocked.Increment(ref _monitorToken); Interlocked.Increment(ref _session); _mic.Stop(); _vosk.ResetRealtimeSession(); _tracker.Reset(); _farFieldBooster.Reset(); ClearAudio();
            } else {
                if(!_ready){ShowError("识别模型尚未就绪，请等待加载完成");return;}
                ClearAudio(); _farFieldBooster.Reset(); _isMonitoring=true; Interlocked.Increment(ref _session);
                string error;
                long monitorToken=Interlocked.Increment(ref _monitorToken);
                if(!_mic.Start(delegate(short[] pcm,int count){OnMicPcmCaptured(pcm,count,monitorToken);},out error)) {_isMonitoring=false;ShowError(error);}
            }
            PushFullState(false);
        }
        void OnMicPcmCaptured(short[] pcm,int count,long monitorToken)
        {
            if(!_isMonitoring || count<=0 || _closing || monitorToken!=Interlocked.Read(ref _monitorToken)) return;
            lock(_audioBuffer) {
            if(!_isMonitoring || monitorToken!=Interlocked.Read(ref _monitorToken))return;
            var samples=new short[count]; Array.Copy(pcm,samples,count);
            long session=Interlocked.Read(ref _session);
            _audioBuffer.Write(samples,count);
            var frame=new CaptureFrame{Samples=samples,End=_audioBuffer.SamplePosition,Session=session};
            if(!_frames.TryAdd(frame)) {
                CaptureFrame discarded; _frames.TryTake(out discarded); Interlocked.Increment(ref _dropped); _frames.TryAdd(frame);
            }
            }
        }
        void ProcessCapturedFrames()
        {
            long session=-1,lastEnd=0,utteranceStart=0; bool awake=false,utteranceHasVoice=false;string primary="";
            foreach(var frame in _frames.GetConsumingEnumerable()) {
                if(_closing) break;
                if(!_isMonitoring || frame.Session!=Interlocked.Read(ref _session)) continue;
                try {
                    if(session!=frame.Session || lastEnd!=0 && frame.End-frame.Samples.Length!=lastEnd) {
                        _vosk.ResetRealtimeSession(); _tracker.Reset(); _vadGate.Reset(); _farFieldBooster.Reset(); awake=false; session=frame.Session;
                        utteranceStart=0;primary="";utteranceHasVoice=false;
                    }
                    lastEnd=frame.End;
                    var samples=(short[])frame.Samples.Clone();
                    if(_isPocketMode)_highPass.ProcessInPlace(samples,samples.Length);
                    float farGain = _farFieldBoostEnabled ? _farFieldBooster.ProcessInPlace(samples, samples.Length) : 1.0f;
                    bool spike; bool wake=_vadGate.Evaluate(samples,samples.Length,frame.End*1000/16000,out spike);
                    bool final=false;
                    var tasks=SnapshotActiveTasks();
                    _tracker.NoteVoiceActivity(frame.End, _vadGate.IsEnergetic);
                    if(wake) {
                        if(!awake){utteranceStart=Math.Max(0,frame.End-4800);primary="";utteranceHasVoice=false;}
                        if(_vadGate.IsEnergetic)utteranceHasVoice=true;
                        var input = awake ? samples : (_farFieldBoostEnabled
                            ? FarFieldAudioBooster.BoostWindow(_audioBuffer.ReadRange(frame.End-4800,frame.End), farGain)
                            : _audioBuffer.ReadRange(frame.End-4800,frame.End));
                        PinyinFuzzyMatcher.MatchResult match;
                        string text=_vosk.ProcessRealtimeFrame(input,input.Length,tasks,out final,out match);
                        if(!string.IsNullOrEmpty(_vosk.PrimaryText) || final)primary=_vosk.PrimaryText;
                        if (frame.Session != Interlocked.Read(ref _session)) continue;
                        if (final || !string.IsNullOrEmpty(text)) _tracker.ReconcilePrimaryText(_vosk.PrimaryText, final);
                        if (final) _livePartial = "";
                        if(!string.IsNullOrEmpty(text)) {
                            if(_vosk.LastMatches!=null && _vosk.LastMatches.Count>0){foreach(var m in _vosk.LastMatches)_tracker.Offer(m,frame.End);}
                            var instantWakes=_tracker.PollInstantWake(frame.End);
                            foreach(var wakeMatch in instantWakes) {
                                var wm=wakeMatch; long wakeSession=frame.Session;
                                Ui(delegate{
                                    if(!_isMonitoring || wakeSession!=Interlocked.Read(ref _session)) return;
                                    lock(_tasks){
                                        var current=DesktopTasks.FindActive(_tasks,wm.Task.Id,wm.Task.Keyword,NowMs(),wm.Task.Category);
                                        if(current==null || current.ManualReviewOnly)return;
                                    }
                                    TriggerInstantWake(wm);
                                });
                            }
                            string pendingKw = final ? "" : _tracker.PeekPendingKeyword();
                            _livePartial = final ? "" : (string.IsNullOrEmpty(pendingKw) ? text : ("⚡ 已捕捉【" + pendingKw + "】· " + text));
                            if(final) { var caption=text; long captionSession=frame.Session; Ui(delegate{
                                if(captionSession==Interlocked.Read(ref _session)){AddSubtitle(caption,LiveSource);PushFullState(false);}
                            }); } else if(!string.IsNullOrEmpty(pendingKw)) {
                                Ui(delegate{PushTelemetry();});
                            }
                        }
                    } else if(awake) {
                        PinyinFuzzyMatcher.MatchResult tailMatch;
                        string tailText=_vosk.FlushRealtimeSession(tasks,out tailMatch);
                        if (frame.Session != Interlocked.Read(ref _session)) continue;
                        primary = _vosk.PrimaryText;
                        _tracker.ReconcilePrimaryText(primary, true);
                        if(!string.IsNullOrEmpty(tailText)) {
                            if(_vosk.LastMatches!=null && _vosk.LastMatches.Count>0){foreach(var m in _vosk.LastMatches)_tracker.Offer(m,frame.End);}
                            utteranceHasVoice=true;
                            var caption=tailText; long captionSession=frame.Session;
                            Ui(delegate{if(captionSession==Interlocked.Read(ref _session)){AddSubtitle(caption,LiveSource);PushFullState(false);}});
                        }
                        _livePartial=""; final=true;
                    }
                    awake=wake;
                    var completions=_tracker.Advance(frame.End,_vadGate.IsEnergetic,final);
                    foreach(var completed in completions) {
                        var result=completed; var clip=_audioBuffer.ReadRange(result.StartSample,result.EndSample);
                        float preGain=0f; short[] preEnhanced=clip.Length>0?SpectralVoiceEnhancer.Enhance(clip,out preGain):new short[0];
                        long eventSession=frame.Session;
                        Ui(delegate{if(_isMonitoring && eventSession==Interlocked.Read(ref _session))DispatchAlert(result.Match,clip,LiveSource,"",preEnhanced,preGain);else{Array.Clear(clip,0,clip.Length);Array.Clear(preEnhanced,0,preEnhanced.Length);}});
                    }
                    if(final){
                        var notified=_tracker.TakeUtteranceNotificationTaskIds();
                        if(utteranceHasVoice && (_dialectReviewEnabled || (_noiseReviewEnabled && tasks.Exists(t=>!notified.Contains(t.Id) && QueueNumberMatcher.CanHandle(t)))))
                            ScheduleSupplementaryReview(frame,utteranceStart,primary,tasks,notified);
                        utteranceStart=frame.End;primary="";utteranceHasVoice=false;
                    }
                } catch(Exception error) {
                    ShowError("声音处理失败："+error.Message);
                    _vosk.ResetRealtimeSession(); _tracker.Reset(); awake=false; lastEnd=0;
                     primary=""; utteranceHasVoice=false;
                }
            }
        }
        void StartDemo(string[] names,string keyword)
        {
            StartDemo(names, new[]{new WatchTask{Id="demo",Keyword=keyword,Category=keyword=="A38"?TaskCategory.QUEUE_NUMBER:TaskCategory.STATION_GATE}});
        }
        void StartDemo(string[] names,WatchTask[] demoTasks)
        {
            if(!_ready){ShowError("识别模型未就绪");return;}
            if(_demoBusy)return;
            _demoBusy=true; PushFullState(false);
            ThreadPool.QueueUserWorkItem(delegate{ try{RunDemoSequence(names,new List<WatchTask>(demoTasks));}catch(Exception error){ShowError("音频测试失败："+error.Message);}
                finally{_demoBusy=false;Ui(delegate{PushFullState(false);});} });
        }
        void RunDemoSequence(string[] names,string keyword)
        {
            RunDemoSequence(names, new List<WatchTask>{new WatchTask{Id="demo",Keyword=keyword,Category=keyword=="A38"?TaskCategory.QUEUE_NUMBER:TaskCategory.STATION_GATE}});
        }
        void RunDemoSequence(string[] names,IList<WatchTask> demoTasks)
        {
            long demoGeneration=Interlocked.Read(ref _demoGeneration);
            lock(_demoLock) using(var engine=new NativeVoskEngine()) {
                engine.Initialize(Path.Combine(Program.RuntimeRootDir,"bin"),Path.Combine(Program.RuntimeRootDir,"vosk-model-cn"));
                var tasks=new List<WatchTask>(demoTasks);
                foreach(string name in names) {
                    if(demoGeneration!=Interlocked.Read(ref _demoGeneration))break;
                    engine.ResetRealtimeSession();
                    short[] pcm=LoadWav(Path.Combine(Program.RuntimeRootDir,"demo_clips",name));
                    if(pcm==null || pcm.Length==0) { AppendLog(name+"：音频读取失败");continue; }
                    var ring=new CircularAudioBuffer(); var tracker=new SpeechEventTracker(strictQueue:true); var gate=new TwoStageVadGate();
                    string recognized=""; int count=0;
                    for(int offset=0;offset<pcm.Length+32000 && demoGeneration==Interlocked.Read(ref _demoGeneration);offset+=1600) {
                        var frame=new short[1600];
                        int n=Math.Min(1600,Math.Max(0,pcm.Length-offset)); if(n>0)Array.Copy(pcm,offset,frame,0,n);
                        ring.Write(frame,frame.Length); long end=ring.SamplePosition;
                        bool spike; gate.Evaluate(frame,frame.Length,end*1000/16000,out spike);
                        bool final; PinyinFuzzyMatcher.MatchResult match;
                        string text=engine.ProcessRealtimeFrame(frame,frame.Length,tasks,out final,out match);
                        if(!string.IsNullOrEmpty(text))recognized=text;
                        tracker.ReconcilePrimaryText(engine.PrimaryText,final);
                        if(engine.LastMatches!=null)foreach(var m in engine.LastMatches)tracker.Offer(m,end);
                        foreach(var complete in tracker.Advance(end,gate.IsEnergetic,final)) {
                            var result=complete; var clip=ring.ReadRange(result.StartSample,result.EndSample); count++;
                            float preGain=0f; short[] preEnhanced=clip.Length>0?SpectralVoiceEnhancer.Enhance(clip,out preGain):new short[0];
                            Ui(delegate{ if(demoGeneration==Interlocked.Read(ref _demoGeneration))DispatchAlert(result.Match,clip,"内置音频","",preEnhanced,preGain);else{Array.Clear(clip,0,clip.Length);Array.Clear(preEnhanced,0,preEnhanced.Length);} });
                        }
                    }
                    if(_dialectReviewEnabled && _dialectReady && demoGeneration==Interlocked.Read(ref _demoGeneration)) {
                        string dialectText="";
                        try { dialectText=_dialect.Transcribe(pcm); } catch(Exception dex) { AppendLog(name+"：方言引擎异常 "+dex.Message); }
                        string dLine=name+"：方言辅助识别「"+(dialectText.Length==0?"无文本输出":dialectText)+"」";
                        Console.WriteLine(dLine); AppendLog(dLine);
                        if(count==0 && !string.IsNullOrWhiteSpace(dialectText) && demoGeneration==Interlocked.Read(ref _demoGeneration)) {
                            string primary=engine.TranscribePrimaryPcm(pcm);
                            var dMatch=DialectReviewPolicy.Choose(primary,dialectText,tasks,NowMs());
                            if(dMatch!=null) {
                                count++; var clip=(short[])pcm.Clone();
                                float preGain=0f; short[] preEnhanced=clip.Length>0?SpectralVoiceEnhancer.Enhance(clip,out preGain):new short[0];
                                Ui(delegate{if(demoGeneration==Interlocked.Read(ref _demoGeneration))DispatchAlert(dMatch,clip,"内置音频","方言辅助识别，仅供核对",preEnhanced,preGain);else{Array.Clear(clip,0,clip.Length);Array.Clear(preEnhanced,0,preEnhanced.Length);}});
                            }
                        }
                    }
                    if(count==0 && _noiseReviewEnabled && demoGeneration==Interlocked.Read(ref _demoGeneration)) {
                            string primary=engine.TranscribePrimaryPcm(pcm);
                            var review=NoiseReviewPipeline.Run(primary,pcm,tasks,NowMs(),engine.TranscribePrimaryPcm,engine.TranscribePrimaryAlternatives);
                            string reviewed=review.ReviewedText;var match=review.Match;
                            string reviewLine=name+"：降噪复核「"+(reviewed.Length==0?"无文本输出":reviewed)+"」";
                            Console.WriteLine(reviewLine);AppendLog(reviewLine);
                            if(match!=null) {
                                count++;var clip=(short[])pcm.Clone();
                                float preGain=0f; short[] preEnhanced=clip.Length>0?SpectralVoiceEnhancer.Enhance(clip,out preGain):new short[0];
                                Ui(delegate{if(demoGeneration==Interlocked.Read(ref _demoGeneration))DispatchAlert(match,clip,"内置音频",review.Path=="consensus"?"候选结果复核，仅供核对":"降噪复核，仅供核对",preEnhanced,preGain);else{Array.Clear(clip,0,clip.Length);Array.Clear(preEnhanced,0,preEnhanced.Length);}});
                            }
                    }
                    string line=name+"：实际识别「"+(recognized.Length==0?"无文本输出":recognized)+"」，提醒 "+count+" 次";
                    Console.WriteLine(line); AppendLog(line);
                    string subtitle=recognized;
                    if(subtitle.Length>0)Ui(delegate{AddSubtitle(subtitle,"内置音频");PushFullState(false);});
                    ring.Clear();
                }
            }
        }
        void DispatchAlert(PinyinFuzzyMatcher.MatchResult match,short[] raw,string provenance,string processing="",short[] preEnhanced=null,float preGain=0f)
        {
            if(provenance==LiveSource) lock(_tasks) {
                var current=DesktopTasks.FindActive(_tasks,match.Task.Id,match.Task.Keyword,NowMs(),match.Task.Category);
                if(current==null){Array.Clear(raw,0,raw.Length);if(preEnhanced!=null)Array.Clear(preEnhanced,0,preEnhanced.Length);return;}
                if(current.ManualReviewOnly)match=new PinyinFuzzyMatcher.MatchResult{Task=match.Task,MatchedSnippet=match.MatchedSnippet,Confidence=Math.Min(.89f,match.Confidence),Level=MatchLevel.FUZZY_SUSPECT};
            }
            float noiseChange = preEnhanced!=null ? preGain : 0f;
            short[] enhanced = preEnhanced ?? SpectralVoiceEnhancer.Enhance(raw,out noiseChange);
            BroadcastChangeDetector.ChangeSuggestion changeSuggestion=null;
            WatchTask[] taskSnapshot;
            lock(_tasks) { taskSnapshot = _tasks.ToArray(); }
            changeSuggestion=BroadcastChangeDetector.Detect(match.MatchedSnippet,match.Task,taskSnapshot,NowMs());
            var alert=new AlertEvent{Id=Guid.NewGuid().ToString("N"),Title=match.Task.Keyword+" · "+(processing.Length>0?"声音复核，请核对":match.Level==MatchLevel.HIGH_CONFIDENCE?"目标词命中":"请核对近似声音"),
                MatchedTaskId=match.Task.Id,Keyword=match.Task.Keyword,Transcript=match.MatchedSnippet,Confidence=match.Confidence,
                Level=match.Level,Provenance=provenance,ProcessingLabel=processing,TimestampMs=NowMs(),RawPcm=raw,EnhancedPcm=enhanced,SnrGainDb=noiseChange,
                SuggestedNextKeyword=changeSuggestion!=null?changeSuggestion.Keyword:"",
                SuggestedNextCategory=changeSuggestion!=null?changeSuggestion.Category:TaskCategory.STATION_GATE};
            _events.Insert(0,alert);
            for(int index=5;index<_events.Count;index++)Erase(_events[index]);
            while(_events.Count>12){Erase(_events[_events.Count-1]);_events.RemoveAt(_events.Count-1);}
            _hideBanner=false;
            ThreadPool.QueueUserWorkItem(delegate { try { _syncBus.BroadcastAlert(alert); } catch {} });
            PushFullState(true);
            if(match.Level==MatchLevel.HIGH_CONFIDENCE && enhanced.Length>0){
                var loud=ApplyPlaybackAgc(enhanced);
                try { _playingEventId=alert.Id; PlayPcm(loud,true,0f); }
                finally { Array.Clear(loud,0,loud.Length); }
            }
        }
        void TriggerInstantWake(PinyinFuzzyMatcher.MatchResult match) {
            if(!_uiReady || match==null) return;
            _ducker.Duck(.2f);
            _audioTimeout.Stop();
            _audioTimeout.Interval=1600;
            _audioTimeout.Start();
            PostJson(new{type="WAKE_CHIME",keyword=match.Task.Keyword,transcript=match.MatchedSnippet??""});
        }
        static short[] ApplyPlaybackAgc(short[] pcm) {
            if(pcm==null || pcm.Length==0) return new short[0];
            int peak=1;
            for(int i=0;i<pcm.Length;i++){int a=Math.Abs((int)pcm[i]);if(a>peak)peak=a;}
            double gain=Math.Max(1.0,Math.Min(7.5,21500.0/peak));
            int fade=Math.Min(pcm.Length/4,640);
            var outPcm=new short[pcm.Length];
            for(int i=0;i<pcm.Length;i++){
                double v=Math.Tanh((pcm[i]*gain*1.15)/32768.0)*30000.0;
                if(i<fade) v*=((double)i/fade);
                else if(i>=pcm.Length-fade) v*=((double)(pcm.Length-1-i)/Math.Max(1,fade));
                int c=(int)Math.Round(v);
                outPcm[i]=(short)(c>short.MaxValue?short.MaxValue:c<short.MinValue?short.MinValue:c);
            }
            return outPcm;
        }
        static void Erase(AlertEvent alert) {
            if(alert.RawPcm!=null)Array.Clear(alert.RawPcm,0,alert.RawPcm.Length);
            if(alert.EnhancedPcm!=null)Array.Clear(alert.EnhancedPcm,0,alert.EnhancedPcm.Length);
            alert.RawPcm=new short[0];alert.EnhancedPcm=new short[0];
        }
        void ReplayLast5Seconds() {
            var clip=_audioBuffer.ReadLastMillis(5000); if(clip.Length==0){ShowError("还没有可重听的声音，请先开启监听");return;}
            long playSession = Interlocked.Read(ref _session);
            ThreadPool.QueueUserWorkItem(delegate {
                short[] enhanced=null;
                try {
                    float ignored; enhanced=SpectralVoiceEnhancer.Enhance(clip,out ignored);
                    Ui(delegate {
                        if(!_closing && playSession==Interlocked.Read(ref _session)) {
                            try { _playingEventId=""; PlayPcm(enhanced,true,0); } finally { Array.Clear(enhanced,0,enhanced.Length); }
                        } else {
                            Array.Clear(enhanced,0,enhanced.Length);
                        }
                    });
                } finally { Array.Clear(clip,0,clip.Length); }
            });
        }
        void ReplayEvent(string id,bool enhanced) {
            var alert=_events.Find(x=>x.Id==id);
            if(alert==null || NowMs()-alert.TimestampMs>15000 || alert.RawPcm==null || alert.RawPcm.Length==0){ShowError("这条提醒的音频已过期");return;}
            var copy = enhanced ? ApplyPlaybackAgc(alert.EnhancedPcm) : (short[])alert.RawPcm.Clone();
            try { _playingEventId=alert.Id; PlayPcm(copy,true,0); }
            finally { Array.Clear(copy,0,copy.Length); }
        }
        void ClearAudio() {
            Interlocked.Increment(ref _demoGeneration);
            Interlocked.Increment(ref _noiseReviewGeneration);Interlocked.Exchange(ref _lastNoiseReviewMs,0);
            _reviewQueue.ClearWaiting();
            lock(_audioBuffer){Interlocked.Increment(ref _session); _audioBuffer.Clear();}
            _tracker.Reset(); _subtitles.Clear(); _livePartial="";
            foreach(var alert in _events)Erase(alert); _events.Clear(); StopAudio(); PushFullState(false);
        }
        void PlayPcm(short[] pcm,bool duck,float pan) {
            if(!_uiReady || pcm.Length==0)return;
            StopAudio(); _playbackId=Guid.NewGuid().ToString("N");
            int count=duck?_ducker.Duck(.2f):0;
            _duckStatus=_ducker.Error!=null?"其他应用音量控制不可用："+_ducker.Error:count>0?"已降低 "+count+" 个应用的音量":"当前没有其他应用正在播放声音";
            _audioTimeout.Interval=(int)Math.Min(20000L,(long)pcm.Length*1000L/16000L+2500L);_audioTimeout.Start();
            PostJson(new{type="PLAY_AUDIO",id=_playbackId,wavB64=Convert.ToBase64String(EncodeWav(pcm)),duck=duck,pan=pan});
            PushFullState(false);
        }
        void FinishAudio(string error) { _audioTimeout.Stop(); _ducker.Restore(); _playbackId=""; _playingEventId=""; if(error.Length>0)ShowError("播放失败："+error); }
        void StopAudio() { _audioTimeout.Stop(); _ducker.Restore(); _playbackId=""; _playingEventId=""; PostJson(new{type="STOP_AUDIO"}); }
        void ManualSound(string direction) {
            var pcm=new short[10400];
            for(int i=0;i<pcm.Length;i++)pcm[i]=(short)(Math.Sin(2*Math.PI*880*i/16000.0)*Math.Sin(Math.PI*i/pcm.Length)*12000);
            AppendLog("手动声道演示，不代表识别到真实警报或来车方位");
            _playingEventId="";
            PlayPcm(pcm,true,direction=="LEFT"?-.9f:direction=="RIGHT"?.9f:0);
        }
        /// <summary>提取固定分箱数的时间包络振幅，用于界面展示音频快照形态。</summary>
        static float[] ComputeEnvelope(short[] pcm,int bins=20) {
            if(pcm==null || pcm.Length==0 || bins<=0)return new float[0];
            var env=new float[bins];
            int step=Math.Max(1,pcm.Length/bins);
            for(int b=0;b<bins;b++){
                int start=b*step, end=b==bins-1?pcm.Length:Math.Min(pcm.Length,start+step), peak=0;
                for(int i=start;i<end;i++){int a=Math.Abs((int)pcm[i]);if(a>peak)peak=a;}
                env[b]=(float)Math.Round(Math.Max(0.10f,Math.Min(1.0f,peak/12000f)),2);
            }
            return env;
        }
        internal static short[] LoadWav(string path) {
            if(!File.Exists(path))return null;
            using(var reader=new BinaryReader(File.OpenRead(path))) {
                if(reader.BaseStream.Length<12 || Encoding.ASCII.GetString(reader.ReadBytes(4))!="RIFF")return null;
                reader.ReadInt32();if(Encoding.ASCII.GetString(reader.ReadBytes(4))!="WAVE")return null;
                bool format=false;
                while(reader.BaseStream.Position+8<=reader.BaseStream.Length) {
                    string id=Encoding.ASCII.GetString(reader.ReadBytes(4));int size=reader.ReadInt32();
                    if(size<0 || size>reader.BaseStream.Length-reader.BaseStream.Position)return null;
                    long next=reader.BaseStream.Position+size+(size&1);
                    if(id=="fmt " && size>=16){int encoding=reader.ReadInt16(),channels=reader.ReadInt16(),rate=reader.ReadInt32();reader.ReadInt32();reader.ReadInt16();int bits=reader.ReadInt16();format=encoding==1&&channels==1&&rate==16000&&bits==16;}
                    if(id=="data" && format){byte[] bytes=reader.ReadBytes(size);var pcm=new short[bytes.Length/2];Buffer.BlockCopy(bytes,0,pcm,0,pcm.Length*2);return pcm;}
                    reader.BaseStream.Position=next;
                }
            }return null;
        }
        static byte[] EncodeWav(short[] pcm) {
            int dataBytes = pcm.Length * 2;
            byte[] wav = new byte[44 + dataBytes];
            using(var stream = new MemoryStream(wav, true)) using(var writer = new BinaryWriter(stream)) {
                writer.Write(Encoding.ASCII.GetBytes("RIFF")); writer.Write(36 + dataBytes); writer.Write(Encoding.ASCII.GetBytes("WAVEfmt "));
                writer.Write(16); writer.Write((short)1); writer.Write((short)1); writer.Write(16000); writer.Write(32000); writer.Write((short)2); writer.Write((short)16);
                writer.Write(Encoding.ASCII.GetBytes("data")); writer.Write(dataBytes);
            }
            if(dataBytes > 0) Buffer.BlockCopy(pcm, 0, wav, 44, dataBytes);
            return wav;
        }
    }
}
