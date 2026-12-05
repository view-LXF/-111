using System;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        [DllImport("user32.dll")] static extern bool ReleaseCapture();
        [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr hWnd, int msg, int wParam, int lParam);
        [DllImport("gdi32.dll")] static extern IntPtr CreateRoundRectRgn(int left, int top, int right, int bottom, int widthEllipse, int heightEllipse);
        [DllImport("user32.dll")] static extern int SetWindowRgn(IntPtr hWnd, IntPtr hRgn, bool redraw);

        string SettingsPath { get { return Path.Combine(Program.RuntimeRootDir,"settings_v2.json"); } }
        void LoadSettings()
        {
            _pairingCode=AuthenticatedSyncCodec.GenerateCode();
            if(!File.Exists(SettingsPath)) return;
            try {
                var config=_json.Deserialize<Dictionary<string,object>>(File.ReadAllText(SettingsPath,Encoding.UTF8));
                if(config.ContainsKey("pairingCode")) _pairingCode=AuthenticatedSyncCodec.NormalizeCode(Convert.ToString(config["pairingCode"]));
                if(config.ContainsKey("vad")) _vadGate.BaseThresholdDb=Math.Max(-62,Math.Min(-25,Convert.ToSingle(config["vad"])));
                if(config.ContainsKey("noiseReview")) _noiseReviewEnabled=Convert.ToBoolean(config["noiseReview"]);
                if(config.ContainsKey("dialectReview")) _dialectReviewEnabled=Convert.ToBoolean(config["dialectReview"]);
                if(config.ContainsKey("farFieldBoost")) _farFieldBoostEnabled=Convert.ToBoolean(config["farFieldBoost"]);
                if(config.ContainsKey("darkTheme")) _darkTheme=Convert.ToBoolean(config["darkTheme"]);
                if(config.ContainsKey("tasks")) {
                    var saved=_json.Deserialize<List<WatchTask>>(_json.Serialize(config["tasks"]));
                    if(saved!=null) foreach(var task in saved)
                        if(!string.IsNullOrWhiteSpace(task.Id) && !string.IsNullOrWhiteSpace(task.Keyword) && task.Keyword.Length<=40 && !task.IsExpired(NowMs())) _tasks.Add(task);
                }
            } catch(Exception error) { _lastError="配置读取失败，已使用空任务列表："+error.Message; }
        }
        void SaveSettings()
        {
            try {
                string raw; lock(_tasks) raw=_json.Serialize(new {pairingCode=_pairingCode,vad=_vadGate.BaseThresholdDb,noiseReview=_noiseReviewEnabled,dialectReview=_dialectReviewEnabled,farFieldBoost=_farFieldBoostEnabled,darkTheme=_darkTheme,tasks=_tasks});
                string temp=SettingsPath+".tmp";
                File.WriteAllText(temp,raw,new UTF8Encoding(false));
                if(File.Exists(SettingsPath)) File.Replace(temp,SettingsPath,null);
                else File.Move(temp,SettingsPath);
            } catch(Exception error) { ShowError("配置保存失败："+error.Message); }
        }
        void OpenTicket() {
            using(var dialog=new OpenFileDialog{Title="选择票据图片",Filter="票据图片|*.png;*.jpg;*.jpeg;*.bmp;*.tif;*.tiff;*.gif",CheckFileExists=true})
                if(dialog.ShowDialog(this)==DialogResult.OK)RecognizeTicket(dialog.FileName,false);
        }
        void RunSampleOcr(string type) {
            if(_ocrBusy)return;
            string path=Path.Combine(Program.RuntimeRootDir,"ticket_cache",Guid.NewGuid().ToString("N")+".png");
            WindowsTicketOcr.CreateSample(path,type);RecognizeTicket(path,true);
        }
        void RecognizeTicket(string path,bool deleteAfter) {
            if(_ocrBusy)return;
            _ocrBusy=true; long request=++_ocrRequest; PushFullState(false);
            ThreadPool.QueueUserWorkItem(delegate {
                try { var result=WindowsTicketOcr.Recognize(path);
                    Ui(delegate {if(request!=_ocrRequest)return;ParseText(result.Text);if(result.Text.Trim().Length==0)ShowError("图片中没有可识别的文字，请靠近重拍");}); }
                catch(Exception error){ShowError("识票失败："+error.Message);}
                finally{if(deleteAfter)try{File.Delete(path);}catch{} _ocrBusy=false;Ui(delegate{PushFullState(false);});}
            });
        }
        void ParseText(string text) {
            string trimmed=(text??"").Trim();
            _ocrText=trimmed.Substring(0,Math.Min(trimmed.Length,8000));
            _ocrCandidates=HotwordSemanticParser.Parse(_ocrText);PushFullState(false);
        }
        void AddTask(string keyword,string category,int ttl,string id) {
            keyword=(keyword??"").Trim();if(keyword.Length==0 || keyword.Length>40)throw new ArgumentException("监听词应为1到40个字符");
            TaskCategory cat;if(!Enum.TryParse(category,true,out cat))cat=TaskCategory.QUEUE_NUMBER;
            if(cat!=TaskCategory.PERSONAL_NAME && (ttl<1 || ttl>1440))throw new ArgumentException("结束时间应为1到1440分钟");
            lock(_tasks) {
                var task=_tasks.Find(x=>(id.Length>0 && x.Id==id)||string.Equals(x.Keyword,keyword,StringComparison.OrdinalIgnoreCase));
                if(task==null){task=new WatchTask{Id=Guid.NewGuid().ToString("N"),CreatedAtMs=NowMs()};_tasks.Insert(0,task);}
                task.Keyword=keyword;task.Category=cat;task.IsActive=true;
                task.ExpiresAtMs=cat==TaskCategory.PERSONAL_NAME?(long?)null:NowMs()+ttl*60000L;
            }
            SaveSettings();PushFullState(false);
        }
        void Feedback(string id,bool accurate) {
            var alert=_events.Find(x=>x.Id==id);if(alert==null)return;
            alert.FeedbackGiven=accurate?"已确认":"已标记误报";
            if(!accurate)lock(_tasks){var task=_tasks.Find(x=>x.Id==alert.MatchedTaskId);if(task!=null){task.HighThreshold=Math.Min(.98f,task.HighThreshold+.05f);task.ManualReviewOnly=true;}}
            SaveSettings();PushFullState(false);
        }
        void ApplySuggestedChange(string id) {
            var alert=_events.Find(x=>x.Id==id);
            if(alert==null || !string.IsNullOrEmpty(alert.FeedbackGiven) || string.IsNullOrWhiteSpace(alert.SuggestedNextKeyword))return;
            string nextKw=alert.SuggestedNextKeyword.Trim();
            TaskCategory nextCat=alert.SuggestedNextCategory;
            AddTask(nextKw,nextCat.ToString(),WatchTask.DefaultTtlMinutes(nextCat)??180,"");
            lock(_tasks) {
                bool samePlace=(alert.Keyword.EndsWith("检票口") && nextKw.EndsWith("检票口")) || (alert.Keyword.EndsWith("登机口") && nextKw.EndsWith("登机口"));
                if(samePlace && !string.IsNullOrEmpty(alert.MatchedTaskId)) {
                    var oldTask=_tasks.Find(x=>x.Id==alert.MatchedTaskId);
                    if(oldTask!=null) oldTask.IsActive=false;
                }
            }
            alert.FeedbackGiven="已切换监听【"+nextKw+"】";
            SaveSettings();PushFullState(false);
        }
        void ToggleMini() {
            _mini=!_mini;
            if(_mini){
                _normalBounds=Bounds;
                FormBorderStyle=FormBorderStyle.None;
                TopMost=true;
                MinimumSize=new System.Drawing.Size((int)(460*_dpiScale),(int)(84*_dpiScale));
                Size=new System.Drawing.Size((int)(560*_dpiScale),(int)(92*_dpiScale));
                try{
                    int radius=Math.Max(16,(int)(24*_dpiScale));
                    SetWindowRgn(Handle,CreateRoundRectRgn(0,0,Width+1,Height+1,radius,radius),true);
                }catch{}
            } else {
                try{ SetWindowRgn(Handle,IntPtr.Zero,true); }catch{}
                TopMost=false;
                FormBorderStyle=FormBorderStyle.Sizable;
                var area=Screen.PrimaryScreen.WorkingArea;
                MinimumSize=new System.Drawing.Size(Math.Min((int)(780*_dpiScale),area.Width-40),Math.Min((int)(600*_dpiScale),area.Height-40));
                Bounds=_normalBounds;
            }
            PostJson(new{type="MINI_MODE",mini=_mini});
        }
        void Maintenance() {
            long now=NowMs();if(now-_lastMaintenance<1000)return;_lastMaintenance=now;
            bool changed=false;
            lock(_tasks){changed=_tasks.RemoveAll(x=>x.IsExpired(now))>0;}
            if(changed)SaveSettings();
            int subRemoved=_subtitles.RemoveAll(x=>now-x.Timestamp>15000);
            bool erasedAny=false;
            foreach(var alert in _events) if(now-alert.TimestampMs>15000 && alert.RawPcm!=null && alert.RawPcm.Length>0){Erase(alert);erasedAny=true;}
            string curWearIp=_syncBus.ConnectedWearIp;
            bool wearChanged=curWearIp!=_lastSyncedWearIp;
            _lastSyncedWearIp=curWearIp;
            if(changed || subRemoved>0 || erasedAny || wearChanged) PushFullState(false);
        }
        void PushTelemetry() {
            if(_trayToggleItem!=null) _trayToggleItem.Text=_isMonitoring?"暂停监听":"开始监听";
            if(_trayIcon!=null) _trayIcon.Text=_isMonitoring?"听界 EchoGuard · 正在监听":"听界 EchoGuard 2.5";
            if(!_uiReady)return;
            PostJson(new{type="TELEMETRY",isMonitoring=_isMonitoring,bars=_audioBuffer.RecentWaveformPeaks(36),
                bufSec=_audioBuffer.BufferedSeconds(),rmsDb=_isMonitoring?(float?)_vadGate.CurrentRmsDb:null,sleepPct=_vadGate.SleepRatioPercent,
                modelMsg=_modelStatus,ready=_ready,dialectReady=_dialectReady,partial=_livePartial,dropped=Interlocked.Read(ref _dropped),
                serverNow=NowMs(),playingEventId=_playbackId.Length>0?_playingEventId:""});
        }
        void PushFullState(bool showBanner) {
            if(!_uiReady)return;
            long nowMs=NowMs();
            var taskViews=new List<object>();lock(_tasks)foreach(var task in _tasks)
                taskViews.Add(new{id=task.Id,keyword=task.Keyword,category=task.Category.ToString(),catLabel=WatchTask.CategoryLabel(task.Category),
                    active=task.IsActive,minutes=task.RemainingMinutes(nowMs),highTh=task.HighThreshold,manualReview=task.ManualReviewOnly});
            var eventViews=new List<object>();foreach(var alert in _events) {
                var snap=(alert.EnhancedPcm!=null&&alert.EnhancedPcm.Length>0)?alert.EnhancedPcm:alert.RawPcm;
                double dur=alert.RawPcm!=null&&alert.RawPcm.Length>0?Math.Round(alert.RawPcm.Length/16000.0,1):0.0;
                eventViews.Add(new{id=alert.Id,title=alert.Title,transcript=alert.Transcript,
                    level=alert.Level.ToString(),prov=alert.Provenance,feedback=alert.FeedbackGiven,cached=alert.RawPcm!=null&&alert.RawPcm.Length>0,
                    timestamp=alert.TimestampMs,processing=alert.ProcessingLabel,suggestedKw=alert.SuggestedNextKeyword??"",
                    durSec=dur,env=ComputeEnvelope(snap,20)});
            }
            var subViews=new List<object>();foreach(var sub in _subtitles)subViews.Add(new{text=sub.Text,prov=sub.Prov,timestamp=sub.Timestamp});
            var candViews=new List<object>();foreach(var candidate in _ocrCandidates)candViews.Add(new{kw=candidate.Keyword,cat=candidate.Category.ToString(),ttl=candidate.SuggestedTtl??60});
            PostJson(new{type="STATE",serverNow=nowMs,tasks=taskViews,events=eventViews,subtitles=subViews,ocrText=_ocrText,ocrCands=candViews,
                logs=_logs.ToArray(),error=_lastError,ocrBusy=_ocrBusy,demoBusy=_demoBusy,lanEnabled=_syncBus.IsEnabled,wearIp=_syncBus.ConnectedWearIp,
                pairingCode=AuthenticatedSyncCodec.DisplayCode(_pairingCode),lanIp=CrossDeviceSyncBus.FindLocalLanIp(),isPocket=_isPocketMode,
                hideBanner=_hideBanner,duckStatus=_duckStatus,vad=_vadGate.BaseThresholdDb,farFieldBoost=_farFieldBoostEnabled,noiseReviewEnabled=_noiseReviewEnabled,darkTheme=_darkTheme,
                dialectReady=_dialectReady,dialectReviewEnabled=_dialectReviewEnabled,dialectAttempts=Interlocked.Read(ref _dialectAttempts),dialectMatches=Interlocked.Read(ref _dialectMatches),
                noiseReviewBusy=Interlocked.CompareExchange(ref _noiseReviewBusy,0,0)!=0,noiseReviewAttempts=Interlocked.Read(ref _noiseReviewAttempts),noiseReviewMatches=Interlocked.Read(ref _noiseReviewMatches)});
        }
        void AddSubtitle(string text,string provenance) {
            _subtitles.Insert(0,new SubtitleItem{Text=text,Prov=provenance,Timestamp=NowMs()});
            if(_subtitles.Count>16)_subtitles.RemoveAt(_subtitles.Count-1);
        }
        void AppendLog(string text) {
            if(InvokeRequired){Ui(delegate{AppendLog(text);});return;}
            _logs.Insert(0,"["+DateTime.Now.ToString("HH:mm:ss")+"] "+text);
            if(_logs.Count>30)_logs.RemoveAt(_logs.Count-1);PushFullState(false);
        }
    }
}
