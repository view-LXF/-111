using System;
using System.Collections.Generic;
using System.Globalization;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        void OnWebMessageReceived(object sender,CoreWebView2WebMessageReceivedEventArgs e)
        {
            if(e.Source!="about:blank") { if(_autoCapturePath!=null)Console.Error.WriteLine("MESSAGE_SOURCE "+e.Source); return; }
            try {
                var data=_json.Deserialize<Dictionary<string,object>>(e.TryGetWebMessageAsString());
                if(data==null || !data.ContainsKey("cmd")) return;
                string cmd=Convert.ToString(data["cmd"]);
                switch(cmd) {
                    case "ui_ready": _uiReady=true; PushFullState(false); PushTelemetry(); break;
                    case "ui_error": ShowError("界面运行错误："+Value(data,"message")); break;
                    case "toggle_mic": ToggleMonitoring(); break;
                    case "replay_5s": ReplayLast5Seconds(); break;
                    case "replay_event": ReplayEvent(Value(data,"id"),!data.ContainsKey("enhanced") || Convert.ToBoolean(data["enhanced"])); break;
                    case "clear_error": _lastError=""; PushFullState(false); break;
                    case "dismiss": _hideBanner=true; PushFullState(false); break;
                    case "clear_buffer": ClearAudio(); break;
                    case "toggle_mini_capsule": ToggleMini(); break;
                    case "add_task": AddTask(Value(data,"keyword"),Value(data,"category"),data.ContainsKey("ttl")?Convert.ToInt32(data["ttl"]):60,Value(data,"id")); break;
                    case "toggle_task":
                        lock(_tasks){var task=_tasks.Find(x=>x.Id==Value(data,"id")); if(task!=null)task.IsActive=!task.IsActive;}
                        SaveSettings(); PushFullState(false); break;
                    case "remove_task": lock(_tasks)_tasks.RemoveAll(x=>x.Id==Value(data,"id")); SaveSettings(); PushFullState(false); break;
                    case "reset_task_review":
                        lock(_tasks){var task=_tasks.Find(x=>x.Id==Value(data,"id"));if(task!=null){task.ManualReviewOnly=false;task.HighThreshold=.9f;}}
                        SaveSettings();PushFullState(false);break;
                    case "confirm_cand": AddTask(Value(data,"kw"),Value(data,"cat"),data.ContainsKey("ttl")?Convert.ToInt32(data["ttl"]):60,""); _ocrCandidates.RemoveAll(x=>x.Keyword==Value(data,"kw")); PushFullState(false); break;
                    case "clear_ocr": _ocrText=""; _ocrCandidates.Clear(); PushFullState(false); break;
                    case "parse_text": ParseText(Value(data,"text")); break;
                    case "open_ticket_image": OpenTicket(); break;
                    case "sample_ocr": RunSampleOcr(Value(data,"type")); break;
                    case "run_pitch_1": StartDemo(new[]{"control_a38.wav","control_a380.wav","control_b38.wav","control_38.wav","b24_noisy.wav","b25_noisy.wav","a38_noisy.wav"},"A38"); break;
                    case "run_pitch_2": StartDemo(new[]{"a30_fuzzy.wav"},"A38"); break;
                    case "run_pitch_station": StartDemo(new[]{"nanjing_station.wav"},"南京南站"); break;
                    case "run_pitch_dialect": StartDemo(new[]{"dialect_f12_tea.wav","dialect_208_clinic.wav","control_a38.wav"},new[]{
                        new WatchTask{Id="demo_f12",Keyword="F12",Category=TaskCategory.QUEUE_NUMBER},
                        new WatchTask{Id="demo_208",Keyword="208",Category=TaskCategory.QUEUE_NUMBER},
                        new WatchTask{Id="demo_a38",Keyword="A38",Category=TaskCategory.QUEUE_NUMBER}}); break;
                    case "run_hazard": ManualSound(Value(data,"direction")); break;
                    case "toggle_lan": _syncBus.SetEnabled(!_syncBus.IsEnabled); PushFullState(false); break;
                    case "rotate_pairing": _syncBus.SetEnabled(false); _pairingCode=AuthenticatedSyncCodec.GenerateCode(); _syncBus.ConfigurePairingCode(_pairingCode); SaveSettings(); PushFullState(false); break;
                    case "copy_pairing": Clipboard.SetText(AuthenticatedSyncCodec.DisplayCode(_pairingCode)); break;
                    case "copy_full_endpoint": Clipboard.SetText("地址：" + CrossDeviceSyncBus.FindLocalLanIp() + "  连接码：" + AuthenticatedSyncCodec.DisplayCode(_pairingCode)); break;
                    case "drag_window": if(_mini){ ReleaseCapture(); SendMessage(Handle, 0xA1, 0x2, 0); } break;
                    case "toggle_pocket": _isPocketMode=!_isPocketMode; PushFullState(false); break;
                    case "toggle_far_field": _farFieldBoostEnabled=!_farFieldBoostEnabled; _farFieldBooster.Reset(); SaveSettings(); PushFullState(false); break;
                    case "toggle_noise_review": _noiseReviewEnabled=!_noiseReviewEnabled;Interlocked.Increment(ref _noiseReviewGeneration);SaveSettings();PushFullState(false);break;
                    case "toggle_dialect_review": _dialectReviewEnabled=!_dialectReviewEnabled;Interlocked.Increment(ref _noiseReviewGeneration);SaveSettings();PushFullState(false);break;
                    case "toggle_theme": _darkTheme=!_darkTheme;SaveSettings();PushFullState(false);break;
                    case "set_vad": _vadGate.BaseThresholdDb=Math.Max(-62f,Math.Min(-25f,Convert.ToSingle(data["db"],CultureInfo.InvariantCulture))); SaveSettings(); PushFullState(false); break;
                    case "audio_finished": if(Value(data,"id")==_playbackId) FinishAudio(Value(data,"error")); break;
                    case "feedback": Feedback(Value(data,"id"),data.ContainsKey("accurate")&&Convert.ToBoolean(data["accurate"])); break;
                    case "apply_change": ApplySuggestedChange(Value(data,"id")); break;
                }
            } catch(Exception error) { ShowError("操作未完成："+error.Message); }
        }
        static string Value(Dictionary<string,object> data,string key) { return data.ContainsKey(key)?Convert.ToString(data[key]):""; }
    }
}
