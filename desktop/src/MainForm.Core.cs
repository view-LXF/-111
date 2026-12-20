using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace EchoGuardDesktop
{
    internal sealed class SubtitleItem { public long Timestamp; public string Text, Prov; }
    internal sealed partial class MainForm : Form
    {
        readonly WebView2 _webView;
        readonly JavaScriptSerializer _json = new JavaScriptSerializer { MaxJsonLength = 32 * 1024 * 1024 };
        readonly CircularAudioBuffer _audioBuffer = new CircularAudioBuffer();
        readonly BiquadHighPassFilter _highPass = new BiquadHighPassFilter();
        readonly TwoStageVadGate _vadGate = new TwoStageVadGate();
        readonly FarFieldAudioBooster _farFieldBooster = new FarFieldAudioBooster();
        readonly NativeVoskEngine _vosk = new NativeVoskEngine();
        readonly DialectSpeechEngine _dialect = new DialectSpeechEngine();
        readonly WinMmMicCapture _mic = new WinMmMicCapture();
        readonly SpeechEventTracker _tracker = new SpeechEventTracker(strictQueue: true);
        readonly SystemAudioDucker _ducker = new SystemAudioDucker();
        readonly CrossDeviceSyncBus _syncBus;
        readonly System.Windows.Forms.Timer _telemetryTimer, _audioTimeout;
        readonly System.Collections.Concurrent.BlockingCollection<CaptureFrame> _frames =
            new System.Collections.Concurrent.BlockingCollection<CaptureFrame>(16);
        readonly List<WatchTask> _tasks = new List<WatchTask>();
        readonly List<SubtitleItem> _subtitles = new List<SubtitleItem>();
        readonly List<AlertEvent> _events = new List<AlertEvent>();
        readonly List<string> _logs = new List<string>();
        List<HotwordSemanticParser.Candidate> _ocrCandidates = new List<HotwordSemanticParser.Candidate>();
        string _ocrText="", _pairingCode="", _livePartial="", _lastError="", _playbackId="", _playingEventId="", _duckStatus="";
        string _lastSyncedWearIp = null;
        volatile string _modelStatus="正在加载本地识别模型";
        volatile bool _isMonitoring, _ready, _dialectReady, _uiReady, _isPocketMode, _closing, _demoBusy, _ocrBusy;
        long _session, _monitorToken, _demoGeneration, _dropped, _lastMaintenance, _ocrRequest;
        bool _mini, _hideBanner, _darkTheme;
        NotifyIcon _trayIcon;
        ToolStripMenuItem _trayToggleItem;
        volatile bool _noiseReviewEnabled = true;
        volatile bool _dialectReviewEnabled = true;
        volatile bool _farFieldBoostEnabled = true;
        int _noiseReviewBusy;
        long _noiseReviewGeneration, _lastNoiseReviewMs, _noiseReviewAttempts, _noiseReviewMatches, _dialectAttempts, _dialectMatches;
        string LiveSource { get { return _autoUiCheck ? "验证音频（注入采集队列）" : "实时麦克风"; } }
        Rectangle _normalBounds;
        readonly string _autoCapturePath;
        readonly bool _autoUiCheck;
        readonly float _dpiScale;
        bool _htmlNavigationStarted;
        readonly object _demoLock = new object();
        sealed class CaptureFrame { public short[] Samples; public long End, Session; }

        public MainForm(string capturePath, bool autoUiCheck = false)
        {
            _autoCapturePath=capturePath;
            _autoUiCheck=autoUiCheck;
            Text="听界 EchoGuard 2.6 · 方言声学座舱";
            using(var graphics=Graphics.FromHwnd(IntPtr.Zero)) _dpiScale=graphics.DpiX/96f;
            var area=Screen.PrimaryScreen.WorkingArea;
            Size=new Size(Math.Min((int)(1220*_dpiScale),area.Width-40),Math.Min((int)(840*_dpiScale),area.Height-40));
            MinimumSize=new Size(Math.Min((int)(780*_dpiScale),area.Width-40),Math.Min((int)(600*_dpiScale),area.Height-40));
            StartPosition=FormStartPosition.CenterScreen;
            LoadSettings();
            BackColor=_darkTheme?Color.FromArgb(7,12,20):Color.FromArgb(241,245,249);
            try { Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch {}
            InitTrayIcon();
            _mic.OnError=delegate(string error){Ui(delegate{_isMonitoring=false;Interlocked.Increment(ref _monitorToken);_mic.Stop();ClearAudio();ShowError(error);});};
            _syncBus=new CrossDeviceSyncBus(
                delegate(string ip){ Ui(delegate { ReplayLast5Seconds(); }); },
                delegate(string ip){ Ui(delegate { PushFullState(false); }); },
                delegate(string ip,string eventId){ Ui(delegate { ReplayEvent(eventId,false); }); });
            _syncBus.ConfigurePairingCode(_pairingCode);
            _webView=new WebView2 { Dock=DockStyle.Fill, DefaultBackgroundColor=BackColor };
            Controls.Add(_webView);
            _telemetryTimer=new System.Windows.Forms.Timer{ Interval=250 };
            _telemetryTimer.Tick+=delegate { Maintenance(); PushTelemetry(); };
            _audioTimeout=new System.Windows.Forms.Timer();
            _audioTimeout.Tick+=delegate { StopAudio(); };
            new Thread(ProcessCapturedFrames){IsBackground=true,Name="EchoGuard inference"}.Start();
            Load+=OnFormLoad;
            FormClosing+=OnFormClosing;
            if(!File.Exists(SettingsPath)) SaveSettings();
        }
        async void OnFormLoad(object sender,EventArgs e)
        {
            try {
                CoreWebView2Environment.SetLoaderDllFolderPath(Path.Combine(Program.RuntimeRootDir,"bin"));
                var environment=await CoreWebView2Environment.CreateAsync(null,Path.Combine(Program.RuntimeRootDir,"WebView2Cache"),
                    new CoreWebView2EnvironmentOptions("--autoplay-policy=no-user-gesture-required"));
                await _webView.EnsureCoreWebView2Async(environment);
                _webView.CoreWebView2.Settings.AreDefaultContextMenusEnabled=false;
                _webView.CoreWebView2.Settings.IsStatusBarEnabled=false;
                _webView.CoreWebView2.Settings.AreDevToolsEnabled=false;
                _webView.CoreWebView2.NavigationStarting+=delegate(object owner,CoreWebView2NavigationStartingEventArgs args) {
                    if(!_htmlNavigationStarted && args.Uri.StartsWith("data:text/html;charset=utf-8;base64,",StringComparison.Ordinal)) {
                        _htmlNavigationStarted=true;
                    } else if(args.Uri!="about:blank" || _htmlNavigationStarted) args.Cancel=true;
                };
                _webView.CoreWebView2.NewWindowRequested+=delegate(object owner,CoreWebView2NewWindowRequestedEventArgs args){args.Handled=true;};
                _webView.CoreWebView2.WebMessageReceived+=OnWebMessageReceived;
                _webView.NavigateToString(EchoGuardUiHtml.HtmlContent);
                _telemetryTimer.Start();
                ThreadPool.QueueUserWorkItem(delegate{ Bootstrap(); });
            } catch(Exception error) {
                Console.Error.WriteLine(error.ToString());
                ShowError("界面启动失败："+error.Message);
                if(_autoCapturePath!=null) { File.WriteAllText(_autoCapturePath+".error.txt",error.ToString()); Close(); }
            }
        }
        void Bootstrap()
        {
            try {
                WindowsTicketOcr.WarmupAsync();
                string model=Path.Combine(Program.RuntimeRootDir,"vosk-model-cn");
                if(!File.Exists(Path.Combine(model,"am","final.mdl")) || !File.Exists(Path.Combine(Program.RuntimeRootDir,"bin","libvosk.dll")) ||
                    !File.Exists(Path.Combine(Program.RuntimeRootDir,"demo_clips","control_a38.wav")) ||
                    !File.Exists(Path.Combine(Program.RuntimeRootDir,"demo_clips","dialect_f12_tea.wav"))) {
                    _modelStatus="首次启动：正在准备离线模型";
                    string zip=Path.Combine(Program.RuntimeRootDir,"runtime_bundle.zip");
                    Program.EnsureEmbeddedFileExtracted("runtime_bundle.zip",zip);
                    using(var archive=ZipFile.OpenRead(zip)) foreach(var entry in archive.Entries) {
                        if(string.IsNullOrEmpty(entry.Name)) continue;
                        string target=Path.GetFullPath(Path.Combine(Program.RuntimeRootDir,entry.FullName.Replace('/',Path.DirectorySeparatorChar)));
                        if(!target.StartsWith(Path.GetFullPath(Program.RuntimeRootDir)+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase))
                            throw new InvalidDataException("无效的模型文件路径");
                        Directory.CreateDirectory(Path.GetDirectoryName(target));
                        if(File.Exists(target) && new FileInfo(target).Length==entry.Length) continue;
                        entry.ExtractToFile(target,true);
                    }
                    File.Delete(zip);
                }
                PinyinFuzzyMatcher.LoadPinyinDictionary(Path.Combine(Program.RuntimeRootDir,"data","pinyin_map.txt"));
                _vosk.Initialize(Path.Combine(Program.RuntimeRootDir,"bin"),model);
                _ready=true; _modelStatus="离线识别已就绪";
                string dialectDir=Path.Combine(Program.RuntimeRootDir,"dolphin-dialect");
                if(!File.Exists(Path.Combine(dialectDir,"model.int8.onnx")) || !File.Exists(Path.Combine(dialectDir,"tokens.txt")) ||
                    !File.Exists(Path.Combine(Program.RuntimeRootDir,"bin","sherpa-onnx-c-api.dll")) ||
                    !File.Exists(Path.Combine(Program.RuntimeRootDir,"bin","onnxruntime.dll"))) {
                    _modelStatus="正在准备离线方言模型";
                    Ui(delegate{ PushFullState(false); });
                    string dzip=Path.Combine(Program.RuntimeRootDir,"dialect_bundle.zip");
                    Program.EnsureEmbeddedFileExtracted("dialect_bundle.zip",dzip);
                    if(File.Exists(dzip)) {
                        using(var archive=ZipFile.OpenRead(dzip)) foreach(var entry in archive.Entries) {
                            if(string.IsNullOrEmpty(entry.Name)) continue;
                            string target=Path.GetFullPath(Path.Combine(Program.RuntimeRootDir,entry.FullName.Replace('/',Path.DirectorySeparatorChar)));
                            if(!target.StartsWith(Path.GetFullPath(Program.RuntimeRootDir)+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase))
                                throw new InvalidDataException("无效的方言模型路径");
                            Directory.CreateDirectory(Path.GetDirectoryName(target));
                            if(File.Exists(target) && new FileInfo(target).Length==entry.Length) continue;
                            entry.ExtractToFile(target,true);
                        }
                        File.Delete(dzip);
                    }
                }
                try {
                    if(File.Exists(Path.Combine(dialectDir,"model.int8.onnx"))) {
                        _dialect.Initialize(Path.Combine(Program.RuntimeRootDir,"bin"),dialectDir);
                        _dialectReady=_dialect.IsReady;
                    }
                } catch(Exception dialectError) {
                    _dialectReady=false;
                    AppendLog("方言引擎降级跳过："+dialectError.Message);
                }
                _modelStatus=_dialectReady?"双引擎离线就绪（含方言）":"离线识别已就绪";
                Ui(delegate{ PushFullState(false); });
                if(_autoCapturePath!=null) {
                    int ticks=0; while(!_uiReady && ticks++<100) Thread.Sleep(50);
                    if(!_uiReady) throw new InvalidOperationException("界面未完成初始化");
                    if(_autoUiCheck) { Ui(async delegate { await RunUiVerification(); }); return; }
                    RunDemoSequence(new[]{"control_a38.wav","control_a380.wav","control_b38.wav","control_38.wav","b24_noisy.wav","b25_noisy.wav","a38_noisy.wav"},"A38");
                    Ui(async delegate {
                        try {
                            Directory.CreateDirectory(Path.GetDirectoryName(_autoCapturePath));
                            using(var stream=File.Create(_autoCapturePath)) await _webView.CoreWebView2.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,stream);
                            File.WriteAllLines(Path.Combine(Path.GetDirectoryName(_autoCapturePath),"desktop-demo-log.txt"),_logs,new UTF8Encoding(false));
                        } finally { Close(); }
                    });
                }
            } catch(Exception error) {
                Console.Error.WriteLine(error.ToString());
                _modelStatus="识别模型加载失败"; ShowError(error.Message);
                if(_autoCapturePath!=null) { Environment.ExitCode=1; File.WriteAllText(_autoCapturePath+".error.txt",error.ToString()); Ui(delegate{Close();}); }
            }
        }
        void Ui(Action action) { if(_closing || IsDisposed)return; try{if(InvokeRequired)BeginInvoke(action);else action();}catch(InvalidOperationException){} }
        void ShowError(string message) { Ui(delegate{_lastError=message;PushFullState(false);}); }
        void PostJson(object value) { if(_webView!=null && _webView.CoreWebView2!=null)try{_webView.CoreWebView2.PostWebMessageAsJson(_json.Serialize(value));}catch{} }
        static long NowMs(){return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();}
        void InitTrayIcon()
        {
            if(_autoCapturePath!=null) return;
            try {
                var menu=new ContextMenuStrip();
                menu.Items.Add("打开主界面",null,delegate{ RestoreMainWindow(); });
                _trayToggleItem=new ToolStripMenuItem("开始监听",null,delegate{ Ui(delegate{ ToggleMonitoring(); }); });
                menu.Items.Add(_trayToggleItem);
                menu.Items.Add("重听刚才 5 秒",null,delegate{ Ui(delegate{ ReplayLast5Seconds(); }); });
                menu.Items.Add("切换灵动小窗",null,delegate{ Ui(delegate{ ToggleMini(); }); });
                menu.Items.Add("切换深浅主题",null,delegate{ Ui(delegate{ _darkTheme=!_darkTheme; SaveSettings(); PushFullState(false); }); });
                menu.Items.Add(new ToolStripSeparator());
                menu.Items.Add("退出听界",null,delegate{ Close(); });
                _trayIcon=new NotifyIcon{
                    Icon=Icon??SystemIcons.Application,
                    Text="听界 EchoGuard 2.5",
                    ContextMenuStrip=menu,
                    Visible=true
                };
                _trayIcon.DoubleClick+=delegate{ RestoreMainWindow(); };
            } catch {}
        }
        void RestoreMainWindow()
        {
            Ui(delegate {
                if(WindowState==FormWindowState.Minimized) WindowState=FormWindowState.Normal;
                if(_mini) ToggleMini();
                Show(); Activate();
            });
        }
        void OnFormClosing(object sender,FormClosingEventArgs e) {
            _closing=true;_isMonitoring=false;Interlocked.Increment(ref _monitorToken);Interlocked.Increment(ref _demoGeneration);Interlocked.Increment(ref _session);
            if(_trayIcon!=null){try{_trayIcon.Visible=false;_trayIcon.Dispose();}catch{} _trayIcon=null;}
            _telemetryTimer.Stop();_audioTimeout.Stop();_ducker.Dispose();_mic.Dispose();
            WindowsTicketOcr.Shutdown();
            _reviewQueue.ClearWaiting();
            _frames.CompleteAdding();_syncBus.Dispose();_vosk.Dispose();_dialect.Dispose();
            foreach(var alert in _events)Erase(alert);_audioBuffer.Clear();
        }
    }
}
