using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Text;
using System.Threading.Tasks;
using Microsoft.Web.WebView2.Core;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        async Task RunUiVerification()
        {
            var passed=new List<string>();
            string directory=Path.GetDirectoryName(_autoCapturePath);
            bool failed=false;
            try {
                await WaitJs("document.title==='听界' && !el('toggleMic').disabled && !el('heroAdd').hidden");
                await WaitJs("el('signal').clientWidth>0 && el('signal').clientHeight>0 && !el('quickEntry').hidden");
                passed.Add("loaded listening workspace and model state");
                await Screenshot(Path.Combine(directory,"desktop-first-launch.png"));
                await Js("el('heroAdd').click()");
                await WaitJs("el('addOptions').open && !el('openImage').disabled");
                await Screenshot(Path.Combine(directory,"desktop-add-options.png"));
                await Js("el('manualAdd').click();el('keyword').value='E42';el('ttl').value='15';el('taskForm').requestSubmit()");
                await WaitJs("st.tasks.some(t=>t.keyword==='E42') && el('monitorTitle').textContent==='E42' && el('toggleLabel').textContent==='开始监听'");
                passed.Add("add task through dialog");
                await Js("document.querySelector('#tasks .task-more').click()");
                await WaitJs("el('taskOptions').open && el('taskOptionsTitle').textContent==='E42'");
                await Js("el('editSelectedTask').click();el('keyword').value='F12';el('taskForm').requestSubmit()");
                await WaitJs("st.tasks.length===1 && st.tasks[0].keyword==='F12'");
                passed.Add("edit existing task");
                await Js("document.querySelector('#tasks .task-toggle').click()");
                await WaitJs("st.tasks[0].active===false");
                await Js("document.querySelector('#tasks .task-more').click();el('finishSelectedTask').click()");
                await WaitJs("st.tasks.length===0");
                passed.Add("pause and finish task");
                await Js("document.querySelector('[data-quick=showPaste]').click();el('sharedText').value='取茶号 A38';el('parseText').click()");
                await WaitJs("el('ocr').open && st.ocrCands.some(c=>c.kw==='A38')");
                await Js("document.querySelector('#candidates button').click();el('clearOcr').click()");
                await WaitJs("!el('ocr').open && !st.ocrText && st.tasks.some(t=>t.keyword==='A38')");
                passed.Add("parse text and confirm candidate");
                await Screenshot(_autoCapturePath);
                await Js("window.originalTelemetry=telemetry;telemetry=data=>originalTelemetry({...data,isMonitoring:true,bufSec:5,bars:Array.from({length:36},(_,i)=>.07+.76*Math.pow(Math.sin(i*.36),2)*Math.abs(Math.cos(i*1.1))) });telemetry(tel)");
                await WaitJs("!el('replay5').disabled && el('toggleLabel').textContent==='停止监听' && el('statusDot').classList.contains('live')");
                await Screenshot(Path.Combine(directory,"desktop-live-simulated.png"));
                await Js("telemetry=originalTelemetry;telemetry({...tel,isMonitoring:false,bufSec:0,bars:[]})");
                var defaultSize = Size;
                if (await Js("wideLayout.matches") == "true") {
                    await WaitJs("el('listenActivity').getBoundingClientRect().left>document.querySelector('.listen-primary').getBoundingClientRect().right && document.querySelector('nav').getBoundingClientRect().bottom<=el('content').getBoundingClientRect().top");
                    await WaitJs("!el('replay5').hidden && el('replay5').disabled && el('replay5').getBoundingClientRect().top===el('toggleMic').getBoundingClientRect().top");
                    Size = new Size(Math.Min(defaultSize.Width, (int)(456 * _dpiScale)), defaultSize.Height);
                    await WaitJs("!wideLayout.matches && el('listenActivity').getBoundingClientRect().top>=document.querySelector('.listen-primary').getBoundingClientRect().bottom && document.querySelector('nav').getBoundingClientRect().top>=el('content').getBoundingClientRect().bottom");
                    await Screenshot(Path.Combine(directory,"desktop-portrait.png"));
                    Size = defaultSize;
                    await WaitJs("wideLayout.matches");
                    passed.Add("wide listening and reminders columns collapse to a narrow layout");
                }
                await Js("el('addTask').click();el('showSamples').click();document.querySelector('[data-sample=TEA]').click()");
                await WaitJs("el('ocr').open && !st.ocrBusy && st.ocrText.includes('A38') && st.ocrCands.some(c=>c.kw==='A38')",20000);
                await Js("el('clearOcr').click()");
                await WaitJs("!el('ocr').open && !st.ocrText");
                passed.Add("sample image reaches real Windows OCR and task parser");
                AddTask("12B检票口","STATION_GATE",180,"");
                var changeMatch=PinyinFuzzyMatcher.MatchBest("12B检票口改到8A检票口",SnapshotActiveTasks());
                if(changeMatch==null)throw new Exception("change pipeline did not match the old gate");
                changeMatch.Level=MatchLevel.FUZZY_SUSPECT;
                DispatchAlert(changeMatch,new short[1600],"手动模拟（界面验证）");
                await WaitJs("st.events.some(e=>e.suggestedKw==='8A检票口') && !el('banner').hidden && !el('bannerReplay').disabled && document.querySelector('#events .event').hidden");
                await WaitJs("el('banner').parentElement===el(wideLayout.matches ? 'listenActivity' : 'notices')");
                await Screenshot(Path.Combine(directory,"desktop-change-confirmation.png"));
                await Js("el('bannerDetails').click()");
                await WaitJs("el('eventDetails').open && el('eventDetailsTitle').textContent.includes('12B检票口')");
                await Js("[...el('eventDetails').querySelectorAll('button')].find(b=>b.textContent==='改为监听 8A检票口').click()");
                await WaitJs("st.tasks.some(t=>t.keyword==='8A检票口' && t.active) && st.tasks.some(t=>t.keyword==='12B检票口' && !t.active) && st.events.some(e=>e.feedback && e.suggestedKw==='8A检票口')");
                ApplySuggestedChange(_events[0].Id);
                await WaitJs("st.tasks.filter(t=>t.keyword==='8A检票口').length===1");
                passed.Add("confirmed broadcast change creates one task and pauses the old gate");
                await Js("el('eventDetails').close();el('dismiss').click()");
                await WaitJs("el('banner').hidden && !document.querySelector('#events .event').hidden");
                passed.Add("single reminder with direct replay and details");
                await Screenshot(Path.Combine(directory,"desktop-reminder-history.png"));
                await Js("document.querySelector('[data-tab=devices]').click()");
                await WaitJs("el('devices').classList.contains('active') && el('pairing').textContent.length===19 && el('banner').parentElement===el('notices')");
                string previous=_pairingCode;
                await Js("document.getElementById('rotateCode').click()");
                await WaitNative(delegate{return _pairingCode!=previous;});
                passed.Add("rotate and persist device connection code");
                await WaitJs("(()=>{const c=document.getElementById('pairQr');if(!c||c.width<60)return false;const d=c.getContext('2d').getImageData(0,0,c.width,c.height).data;let dark=0,light=0;for(let i=0;i<d.length;i+=16){if(d[i]<60)dark++;else if(d[i]>200)light++;}return dark>20&&light>20;})()");
                passed.Add("offline pairing qr canvas rendered");
                await Screenshot(Path.Combine(directory,"desktop-devices.png"));
                await Js("document.querySelector('[data-tab=settings]').click()");
                await WaitJs("document.getElementById('dialectReview') !== null");
                bool oldDialect = _dialectReviewEnabled;
                await Js("document.getElementById('dialectReview').click()");
                await WaitJs("st.dialectReviewEnabled === " + (!oldDialect ? "true" : "false"));
                await Js("document.getElementById('dialectReview').click()");
                await WaitJs("st.dialectReviewEnabled === " + (oldDialect ? "true" : "false"));
                passed.Add("dialect review toggle persists state");
                await Js("document.querySelector('[data-vad-preset=\"-55\"]').click()");
                await WaitJs("Math.round(st.vad) === -55 && document.querySelector('[data-vad-preset=\"-55\"]').classList.contains('active')");
                await Js("document.querySelector('[data-vad-preset=\"-48\"]').click()");
                await WaitJs("Math.round(st.vad) === -48");
                passed.Add("vad preset chips update threshold");
                await Screenshot(Path.Combine(directory,"desktop-settings.png"));
                await Js("document.querySelector('[data-tab=lab]').click()");
                await Js("document.querySelector('[data-sound=LEFT]').click()");
                await WaitNative(delegate{return _playbackId.Length>0;});
                await WaitNative(delegate{return _playbackId.Length==0;},6000);
                if(_ducker.Error!=null) throw new Exception("Core Audio: "+_ducker.Error);
                passed.Add("manual playback completion restores audio focus session");
                await Screenshot(Path.Combine(directory,"desktop-lab.png"));
                await Js("document.querySelector('[data-tab=listen]').click()");
                const string fitsWindow = "el('content').scrollWidth<=el('content').clientWidth+1 && document.querySelector('nav').getBoundingClientRect().bottom<=innerHeight+1";
                await WaitJs(fitsWindow);
                await Js("document.getElementById('themeButton').click()");
                await WaitJs("document.body.classList.contains('dark') && st.darkTheme === true");
                await Screenshot(Path.Combine(directory,"desktop-home-dark.png"));
                await Js("document.getElementById('themeButton').click()");
                await WaitJs("!document.body.classList.contains('dark') && st.darkTheme === false");
                passed.Add("dark theme toggle and persistence");
                await WaitJs("!wideLayout.matches || document.querySelector('nav').getBoundingClientRect().right<=el('themeButton').getBoundingClientRect().left");
                var normal=Size;Size=MinimumSize;await Task.Delay(300);
                await WaitJs(fitsWindow);
                await Screenshot(Path.Combine(directory,"desktop-small.png"));
                await Js("el('addTask').click()");
                await WaitJs("el('addOptions').open && el('addOptions').getBoundingClientRect().bottom<=innerHeight");
                await Js("el('addOptions').close()");
                Size=normal;
                passed.Add("navigation and add sheet fit normal and minimum window widths");
                await Js("document.querySelector('[data-tab=settings]').click();el('clearBuffer').click()");
                await WaitJs("st.events.length===0 && document.getElementById('replay5').disabled");
                passed.Add("clear audio empty state");
                Size = new Size(Math.Min(normal.Width, (int)(456 * _dpiScale)), normal.Height);
                var narrowSize = Size;
                await Js("el('miniButton').click()");
                await WaitJs("document.body.classList.contains('mini') && el('mini').clientHeight>0 && !el('content').clientHeight && !document.querySelector('.app-header').clientHeight && !document.querySelector('nav').clientHeight");
                await WaitNative(delegate{return _mini && FormBorderStyle==System.Windows.Forms.FormBorderStyle.None;});
                await WaitJs("!el('miniToggleMic').disabled && el('mini').scrollWidth<=innerWidth+1");
                await Screenshot(Path.Combine(directory,"desktop-mini-island.png"));
                await Js("el('miniExit').click()");
                await WaitNative(delegate{return !_mini && FormBorderStyle==System.Windows.Forms.FormBorderStyle.Sizable && MinimumSize==_normalMinimumSize && Size==narrowSize;});
                await WaitJs("!document.body.classList.contains('mini') && el('settings').classList.contains('active') && el('content').clientHeight>0");
                passed.Add("small window replaces the navigation and restores the current page");
                if(_lastError.Length>0) throw new Exception(_lastError);
                File.WriteAllText(Path.Combine(directory,"desktop-ui-results.json"),
                    _json.Serialize(new{passed=passed,failures=new string[0]}),new UTF8Encoding(false));
                foreach(string item in passed)Console.WriteLine("UI_PASS "+item);
            } catch(Exception error) {
                failed=true;
                Environment.ExitCode=1;
                File.WriteAllText(Path.Combine(directory,"desktop-ui-results.json"),
                    _json.Serialize(new{passed=passed,failures=new[]{error.ToString()}}),new UTF8Encoding(false));
                Console.Error.WriteLine(error.ToString());
            }
            if(failed) { try { await Screenshot(Path.Combine(directory,"desktop-ui-failure.png")); } catch {} }
            Close();
        }
        Task<string> Js(string script) { return _webView.CoreWebView2.ExecuteScriptAsync(script); }
        async Task WaitJs(string expression,int timeout=5000) {
            var until=DateTime.UtcNow.AddMilliseconds(timeout);
            do { if(await Js("Boolean("+expression+")")=="true")return; await Task.Delay(50); } while(DateTime.UtcNow<until);
            throw new Exception("UI condition timed out: "+expression);
        }
        async Task WaitNative(Func<bool> condition,int timeout=5000) {
            var until=DateTime.UtcNow.AddMilliseconds(timeout);
            do { if(condition())return;await Task.Delay(30); } while(DateTime.UtcNow<until);
            throw new Exception("Native UI state timed out");
        }
        async Task Screenshot(string path) {
            await Task.Delay(180);
            using(var stream=File.Create(path))await _webView.CoreWebView2.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,stream);
        }
    }
}
