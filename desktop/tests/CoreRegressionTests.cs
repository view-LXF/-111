using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace EchoGuardDesktop
{
    public static class CoreRegressionTests
    {
        static int _tests;
        static readonly List<string> Failures=new List<string>();
        static WatchTask Target { get { return new WatchTask{Id="a38",Keyword="A38",Category=TaskCategory.QUEUE_NUMBER}; } }
        static PinyinFuzzyMatcher.MatchResult Match(string text) { return PinyinFuzzyMatcher.MatchBest(text,new List<WatchTask>{Target}); }
        static void Test(string name,Action action) {
            _tests++; try { action(); Console.WriteLine("PASS "+name); }
            catch(Exception error){Failures.Add(name+": "+error.Message);Console.WriteLine("FAIL "+name+": "+error.Message);}
        }
        static void Check(bool condition,string message) { if(!condition)throw new Exception(message); }
        static void ExpectTaskConflict(Action edit) {
            try { edit(); }
            catch (InvalidOperationException) { return; }
            throw new Exception("stale or conflicting edit accepted");
        }
        public static int Main(string[] args)
        {
            Console.OutputEncoding=new UTF8Encoding(false);
            string root=args[0];
            PinyinFuzzyMatcher.LoadPinyinDictionary(Path.Combine(root,"desktop","assets","pinyin_map.txt"));
            foreach(var line in File.ReadAllLines(Path.Combine(root,"shared","testdata","broadcast-changes.tsv"),Encoding.UTF8)) {
                if(string.IsNullOrWhiteSpace(line) || line.StartsWith("#"))continue;
                var fields=line.Split('\t');
                Test("broadcast context: "+fields[0],delegate {
                    var task=new WatchTask{Id=fields[0],Keyword=fields[2],Category=(TaskCategory)Enum.Parse(typeof(TaskCategory),fields[1])};
                    var tasks=new List<WatchTask>{task};
                    var match=PinyinFuzzyMatcher.MatchBest(fields[3],tasks);
                    Check((match==null?"NONE":match.Level.ToString())==fields[4],"match level mismatch");
                    var suggestion=BroadcastChangeDetector.Detect(fields[3],task,tasks,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    Check((suggestion==null?"NONE":suggestion.Keyword)==fields[5],"suggestion="+(suggestion==null?"NONE":suggestion.Keyword)+" expected="+fields[5]);
                });
            }
            Test("missing or expired editor cannot recreate or reactivate a target",delegate {
                var paused=Target;
                paused.IsActive=false;
                var source=new WatchTask{Id="old",Keyword="B24",ExpiresAtMs=1000};
                var tasks=new List<WatchTask>{source,paused};
                ExpectTaskConflict(delegate { DesktopTasks.Save(tasks,"gone","A38",TaskCategory.CUSTOM,5,1000); });
                ExpectTaskConflict(delegate { DesktopTasks.Save(tasks,"old","B24",TaskCategory.QUEUE_NUMBER,5,1000); });
                Check(tasks.Count==2 && source.IsExpired(1000) && !paused.IsActive && paused.ExpiresAtMs==null,"tasks changed");
            });
            Test("rename collisions preserve both tasks in either list order",delegate {
                var a=Target;
                var b=new WatchTask{Id="b",Keyword="B24",IsActive=false};
                var tasks=new List<WatchTask>{a,b};
                for (int i=0;i<2;i++) {
                    ExpectTaskConflict(delegate { DesktopTasks.Save(tasks,a.Id," b24 ",TaskCategory.CUSTOM,5,1000); });
                    Check(tasks.Count==2 && a.Keyword=="A38" && b.Keyword=="B24" && !b.IsActive,"collision modified a task");
                    tasks.Reverse();
                }
            });
            Test("renewing a paused target preserves calibration and renaming isolates old alerts",delegate {
                var a=Target;
                a.IsActive=false;
                a.ManualReviewOnly=true;
                a.HighThreshold=.97f;
                var tasks=new List<WatchTask>{a};
                DesktopTasks.Save(tasks,a.Id,"a38",TaskCategory.QUEUE_NUMBER,5,1000);
                Check(tasks[0].Id=="a38" && !tasks[0].IsActive && tasks[0].ManualReviewOnly &&
                    tasks[0].HighThreshold==.97f && tasks[0].ExpiresAtMs==301000,"renewal lost settings");
                DesktopTasks.Save(tasks,a.Id,"B24",TaskCategory.QUEUE_NUMBER,5,1001);
                var renamed=tasks[0];
                Check(renamed.Id!="a38" && renamed.Keyword=="B24" && !renamed.IsActive &&
                    !renamed.ManualReviewOnly && renamed.HighThreshold==.9f,"rename retained stale state");
                renamed.IsActive=true;
                DesktopTasks.Save(tasks,renamed.Id,"A38",TaskCategory.QUEUE_NUMBER,5,1002);
                Check(DesktopTasks.FindActive(tasks,"a38","A38",1003)==null,"old feedback targeted a reused keyword");
            });
            Test("live alerts and feedback require a current matching task",delegate {
                var a=Target;
                var tasks=new List<WatchTask>{a};
                Check(DesktopTasks.FindActive(tasks,a.Id,"a38",1000,a.Category)==a,"active target missing");
                Check(DesktopTasks.FindActive(tasks,a.Id,"B24",1000)==null,"old keyword accepted");
                Check(DesktopTasks.FindActive(tasks,a.Id,a.Keyword,1000,TaskCategory.CUSTOM)==null,"old category accepted");
                a.IsActive=false;
                Check(DesktopTasks.FindActive(tasks,a.Id,a.Keyword,1000)==null,"paused target accepted");
                a.IsActive=true;
                a.ExpiresAtMs=1000;
                Check(DesktopTasks.FindActive(tasks,a.Id,a.Keyword,1000)==null,"expired target accepted");
                DesktopTasks.Save(tasks,"","A38",TaskCategory.QUEUE_NUMBER,10,1001);
                Check(tasks.Count==1 && tasks[0].Id!="a38" && tasks[0].IsActive,"expired task reused");
                var renewed=tasks[0];
                renewed.IsActive=false;
                DesktopTasks.Save(tasks,"","a38",TaskCategory.QUEUE_NUMBER,10,1002);
                Check(tasks.Count==1 && tasks[0].IsActive && tasks[0].Id==renewed.Id,"explicit add did not resume target");
                DesktopTasks.Save(tasks,renewed.Id,"A38",TaskCategory.STATION_GATE,10,1003);
                Check(tasks[0].Id!=renewed.Id,"category change reused a previous alert identity");
            });
            Test("identifier boundaries",delegate{
                foreach(string text in new[]{"请A380号取餐","请A381号取餐","请BA38号取餐","请爱三百八十号取餐","请B38号取餐"})
                    Check(Match(text)==null,text);
            });
            Test("short names preserve every syllable",delegate {
                var name=new WatchTask{Id="name",Keyword="王建国",Category=TaskCategory.PERSONAL_NAME};
                foreach(string text in new[]{"刚才见过他","才见过","我们去吃饭","见过","黄建国到前台"})
                    Check(PinyinFuzzyMatcher.MatchBest(text,new List<WatchTask>{name})==null,text);
                foreach(string text in new[]{"请王见国到前台","请王健果到前台","王建国"})
                    Check(PinyinFuzzyMatcher.MatchBest(text,new List<WatchTask>{name})!=null,text);
                name.Keyword="张三";
                Check(PinyinFuzzyMatcher.MatchBest("今天上山",new List<WatchTask>{name})==null,"missing surname");
                Check(PinyinFuzzyMatcher.MatchBest("请张山到前台",new List<WatchTask>{name})!=null,"normalized accent");
            });
            Test("change suggestions respect expiry and existing tasks",delegate {
                var task=new WatchTask{Id="gate",Keyword="12B检票口",Category=TaskCategory.STATION_GATE};
                const string text="12B检票口改到8A检票口";
                var tasks=new List<WatchTask>{task,new WatchTask{Id="next",Keyword="8A检票口",Category=TaskCategory.STATION_GATE}};
                long now=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                Check(BroadcastChangeDetector.Detect(text,task,tasks,now)==null,"duplicate active task");
                tasks[1].IsActive=false;
                Check(BroadcastChangeDetector.Detect(text,task,tasks,now)!=null,"inactive destination should allow confirmation");
                task.ExpiresAtMs=now-1;
                Check(BroadcastChangeDetector.Detect(text,task,tasks,now)==null,"expired source");
            });
            Test("oral number normalization",delegate{
                foreach(string text in new[]{"三百八","三一十","一百三千","一百零"})Check(QueueNumberMatcher.ParseChineseNumber(text)==null,"ambiguous or malformed unit: "+text);
                Check(QueueNumberMatcher.ParseChineseNumber("三百零八")=="308","explicit zero");
                Check(QueueNumberMatcher.ParseChineseNumber("三百八十十")=="380","stuttered unit normalization");
                Check(QueueNumberMatcher.ParseChineseNumber("零五十六")=="056","leading zero with unit");
                Check(Match("请诶三十八号取餐").Level==MatchLevel.HIGH_CONFIDENCE,"A38");
                Check(Match("三十八号取餐").Level==MatchLevel.FUZZY_SUSPECT,"missing letter");
                Check(Match("请诶三十号取餐").Level==MatchLevel.FUZZY_SUSPECT,"A30");
                var a056=new WatchTask{Id="z1",Keyword="A056",Category=TaskCategory.QUEUE_NUMBER};
                Check(PinyinFuzzyMatcher.MatchBest("请爱五十六号到前台",new List<WatchTask>{a056}).Level==MatchLevel.HIGH_CONFIDENCE,"A056 spoken 56");
                Check(PinyinFuzzyMatcher.MatchBest("请A零五十六号办理",new List<WatchTask>{a056}).Level==MatchLevel.HIGH_CONFIDENCE,"A056 spoken 056");
                Check(PinyinFuzzyMatcher.MatchBest("请A五百六十号办理",new List<WatchTask>{a056})==null,"A056 rejected 560");
                var a380=new WatchTask{Id="z2",Keyword="A380",Category=TaskCategory.QUEUE_NUMBER};
                Check(PinyinFuzzyMatcher.MatchBest("请爱三百八十十号取餐",new List<WatchTask>{a380}).Level==MatchLevel.HIGH_CONFIDENCE,"A380 stuttered unit");
                Check(Match("请爱三百八十十号取餐")==null,"A38 still rejected stuttered 380");
                Check(QueueNumberMatcher.MatchNumber("请A99号顾客到二号窗口",new WatchTask{Id="z3",Keyword="2",Category=TaskCategory.QUEUE_NUMBER})==null,"destination context leaked");
                Check(PinyinFuzzyMatcher.MatchBest("请艾姆优五幺零幺次航班登机",new List<WatchTask>{new WatchTask{Id="z4",Keyword="MU5101",Category=TaskCategory.STATION_GATE}}).Level==MatchLevel.HIGH_CONFIDENCE,"two-letter flight");
                var wang = new WatchTask{Id="z5",Keyword="王建国",Category=TaskCategory.PERSONAL_NAME};
                Check(PinyinFuzzyMatcher.MatchBest("刚才见过他",new List<WatchTask>{wang})==null,"short name false alert 1");
                Check(PinyinFuzzyMatcher.MatchBest("我们去吃饭",new List<WatchTask>{wang})==null,"short name false alert 2");
                Check(PinyinFuzzyMatcher.MatchBest("请王见国到前台",new List<WatchTask>{wang})!=null,"near-homophone name missed");
            });
            Test("STFT honesty and dynamic broadcast change detection",delegate{
                float silentGain;
                var silentEnh=SpectralVoiceEnhancer.Enhance(new short[16000],out silentGain);
                Check(silentGain==0f && Array.TrueForAll(silentEnh,x=>x==0),"silence reported non-zero fake SNR gain");
                var oddLen=new short[1000];
                for(int i=0;i<oddLen.Length;i++)oddLen[i]=(short)(8000*Math.Sin(2*Math.PI*1000*i/16000.0));
                float sineGain;
                var oddEnh=SpectralVoiceEnhancer.Enhance(oddLen,out sineGain);
                int tailEnergy=0;
                for(int i=800;i<oddEnh.Length;i++)tailEnergy+=Math.Abs((int)oddEnh[i]);
                Check(tailEnergy>0,"STFT tail zeroed for non-hop-aligned length");
                var g7012=new WatchTask{Id="g1",Keyword="G7012",Category=TaskCategory.STATION_GATE};
                var sug=BroadcastChangeDetector.Detect("乘坐G7012次列车的旅客请注意检票口变更至8A检票口",g7012,new List<WatchTask>{g7012},DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                Check(sug!=null && sug.Keyword=="8A检票口","failed to detect gate change");
                var sugSpoken=BroadcastChangeDetector.Detect("G7012次列车检票口改到十二比检票口",g7012,new List<WatchTask>{g7012},DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                Check(sugSpoken!=null && sugSpoken.Keyword=="12B检票口","failed to normalize spoken gate change");
            });
            Test("false-positive review mode",delegate{
                var task=Target;task.ManualReviewOnly=true;
                Check(PinyinFuzzyMatcher.MatchBest("请A38号取餐",new List<WatchTask>{task}).Level==MatchLevel.FUZZY_SUSPECT,"review mode ignored");
                task.ManualReviewOnly=false;
                Check(PinyinFuzzyMatcher.MatchBest("请A38号取餐",new List<WatchTask>{task}).Level==MatchLevel.HIGH_CONFIDENCE,"reset review mode");
            });
            Test("revised partial retracts or downgrades number",delegate{
                var tracker=new SpeechEventTracker();tracker.Offer(Match("请A38"),16000);
                tracker.ReconcilePrimaryText("请A380号",true);
                Check(tracker.Advance(24000,false,true).Count==0,"longer final number left stale A38");
                tracker.Offer(Match("请A38"),32000);tracker.ReconcilePrimaryText("请B38号",true);
                Check(tracker.Advance(40000,false,true).Count==0,"changed prefix left stale A38");
                tracker.Offer(Match("请A38"),48000);tracker.ReconcilePrimaryText("请三十八号",true);
                Check(tracker.Advance(56000,false,true)[0].Match.Level==MatchLevel.FUZZY_SUSPECT,"missing prefix should downgrade");
                tracker.Offer(Match("请A38"),64000);tracker.ReconcilePrimaryText("请A38到二号窗口",true);
                Check(tracker.Advance(72000,false,true)[0].Match.Level==MatchLevel.HIGH_CONFIDENCE,"destination number erased valid identifier");
            });
            Test("final text without a target cancels pending alerts only", delegate {
                foreach (var finalText in new[] { "请稍候", " ", "请" }) {
                    var tracker = new SpeechEventTracker();
                    var name = new WatchTask { Id = "wang", Keyword = "王建国", Category = TaskCategory.PERSONAL_NAME };
                    tracker.Offer(Match("请A38"), 16000);
                    tracker.Offer(PinyinFuzzyMatcher.MatchBest("请王建国", new List<WatchTask> { name }), 16000);
                    tracker.ReconcilePrimaryText("请", false);
                    Check(tracker.PeekPendingKeyword() != "", "short partial lost the pending match");
                    tracker.ReconcilePrimaryText(finalText, true);
                    Check(tracker.Advance(20000, false, true).Count == 0, "stale alert: " + finalText);
                    Check(!tracker.TakeUtteranceNotificationState(), "retraction counted as an alert");
                    Check(tracker.ClaimSupplementary(Target.Id, 20000), "retraction blocked review");
                }
                var sent = new SpeechEventTracker();
                sent.Offer(Match("请A38号取餐"), 16000);
                Check(sent.PollInstantWake(16000).Count == 1, "missing cue");
                sent.ReconcilePrimaryText("", true);
                Check(sent.Advance(20000, false, true).Count == 0, "stale replay");
                Check(sent.TakeUtteranceNotificationTaskIds().Contains(Target.Id), "lost sent cue");
            });
            Test("stream upgrade and post-roll",delegate{
                var tracker=new SpeechEventTracker();tracker.Offer(Match("请诶三十号"),25600);tracker.Advance(25600,true,false);
                tracker.Offer(Match("请诶三十八号到二号窗口"),30400);tracker.Advance(40000,true,false);
                Check(tracker.Advance(48000,false,false).Count==0,"premature cut");
                var result=tracker.Advance(52800,false,false)[0];
                Check(result.Match.Level==MatchLevel.HIGH_CONFIDENCE && result.EndSample>30400,"upgrade or sentence tail lost");
            });
            Test("cooldown permits confidence upgrade",delegate{
                var tracker=new SpeechEventTracker();tracker.Offer(Match("请诶三十号"),16000);tracker.Advance(16000,false,true);
                tracker.Offer(Match("请诶三十八号"),20000);Check(tracker.Advance(20000,false,true).Count==1,"upgrade suppressed");
                tracker.Offer(Match("请诶三十八号"),24000);Check(tracker.Advance(24000,false,true).Count==0,"duplicate alert");
            });
            Test("ring sample ranges",delegate{
                var buffer=new CircularAudioBuffer();var samples=new short[32000];for(int i=0;i<samples.Length;i++)samples[i]=(short)i;
                buffer.Write(samples,samples.Length);var result=buffer.ReadRange(16000,16010);
                Check(result.Length==10 && result[0]==16000 && result[9]==16009,"wrong source interval");
                buffer.Clear();Check(buffer.SamplePosition==0 && buffer.ReadRange(0,100).Length==0,"clear");
            });
            Test("steady noise adaptation",delegate{
                var gate=new TwoStageVadGate();var random=new Random(7);
                for(int f=1;f<=300;f++){var pcm=new short[1600];for(int i=0;i<pcm.Length;i++)pcm[i]=(short)random.Next(-1200,1201);bool spike;gate.Evaluate(pcm,pcm.Length,f*100,out spike);}
                Check(gate.SleepRatioPercent>70,"recognizer permanently awake");
            });
            Test("encrypted authenticated protocol",delegate{
                const string code="ABCD-EFGH-JKLM-NPQR";
                var sender=new AuthenticatedSyncCodec(code);var receiver=new AuthenticatedSyncCodec(code);
                string packet=sender.Encode("请A38号取餐",1000000);
                Check(!packet.Contains("A38") && receiver.Decode(packet,1000001)=="请A38号取餐","round trip");
                Check(receiver.Decode(packet,1000002)==null,"replay");
                Check(new AuthenticatedSyncCodec("RSTU-VWXY-Z234-5678").Decode(packet,1000001)==null,"wrong key");
                Check(new AuthenticatedSyncCodec(code).Decode(packet+"x",1000001)==null,"tamper");
                Check(new AuthenticatedSyncCodec(code).Decode(packet,1200001)==null,"expired");
                string interoperability=sender.Encode("{\"type\":\"ALERT\",\"transcript\":\"跨端A38\"}",1000000);
                Console.WriteLine("INTEROP_PACKET="+interoperability);
            });
            Test("ticket counters do not become customer tasks",delegate{
                foreach (var text in new[]{"取餐号 A38、窗口 B32", "取餐号 A38\n窗口：\nB32", "取餐号 Ａ３８ 柜台 Ｂ３２",
                    "取餐号 窗口\nA38 B32", "窗口 取餐号\nB32 A38", "取餐号 A38\n去 B32号取餐窗口", "取餐号 A38\n窗口 D27"}) {
                    var items=HotwordSemanticParser.Parse(text);
                    Check(items.Count==1 && items[0].Keyword=="A38" && items[0].Category==TaskCategory.QUEUE_NUMBER,text);
                }
                Check(HotwordSemanticParser.Parse("取餐号 B32，窗口 B32").Count==1,"same number across roles");
                Check(HotwordSemanticParser.Parse("取餐号 A38，取餐号 B32").Count==2,"two customer tickets");
                var gate=HotwordSemanticParser.Parse("登机口 B32");
                Check(gate.Count==1 && gate[0].Keyword=="B32登机口" && gate[0].Category==TaskCategory.STATION_GATE,"gate");
                var d=HotwordSemanticParser.Parse("取餐号 D27");
                Check(d.Count==1 && d[0].Category==TaskCategory.QUEUE_NUMBER,"D ticket became train number");
                Check(HotwordSemanticParser.Parse("取餐号 A123456").Count==0,"truncated a long identifier");
            });
            Test("ticket text parser",delegate{
                var candidates=HotwordSemanticParser.Parse("取茶号: A38\n请留意叫号");
                Check(candidates.Exists(x=>x.Keyword=="A38"),"A38 not extracted");
            });
            Test("cross-app travel and appointment text parser",delegate{
                var rail=HotwordSemanticParser.Parse("G7012 南京南站 12B检票口");
                Check(rail.Exists(x=>x.Keyword=="G7012" && x.Category==TaskCategory.STATION_GATE),"G7012 not extracted");
                Check(rail.Exists(x=>x.Keyword=="南京南站" && x.Category==TaskCategory.STATION_GATE),"station not extracted");
                Check(rail.Exists(x=>x.Keyword=="12B检票口" && x.Category==TaskCategory.STATION_GATE),"12B检票口 not extracted");
                var flight=HotwordSemanticParser.Parse("航班 MU5101 登机口变更至 B08登机口");
                Check(flight.Exists(x=>x.Keyword=="MU5101" && x.Category==TaskCategory.STATION_GATE),"MU5101 not extracted");
                Check(flight.Exists(x=>x.Keyword=="B08登机口" && x.Category==TaskCategory.STATION_GATE),"B08登机口 not extracted");
                var app=HotwordSemanticParser.Parse("政务中心预约提醒：您的办理号 A056，请留意大厅广播");
                Check(app.Exists(x=>x.Keyword=="A056" && x.Category==TaskCategory.QUEUE_NUMBER),"A056 not extracted");
            });
            Test("noise review remains conservative",delegate {
                var tasks=new List<WatchTask>{Target};
                Check(NoiseReviewPolicy.Choose("声音不清楚","请爱三十八号",tasks,0).Level==MatchLevel.FUZZY_SUSPECT,"recovery authorized playback");
                foreach(string text in new[]{"请A380号","请B38号","请A381号","二十四号"})
                    Check(NoiseReviewPolicy.Choose(text,"请A38号",tasks,0)==null,"overrode conflicting primary number");
                Check(NoiseReviewPolicy.Choose("声音不清楚","A30号",tasks,0)==null,"recovery accepted one-digit substitution");
                tasks.Add(new WatchTask{Id="b",Keyword="B38",Category=TaskCategory.QUEUE_NUMBER});
                Check(NoiseReviewPolicy.Choose("声音不清楚","三十八号",tasks,0)==null,"ambiguous prefix assigned arbitrarily");
            });
            Test("consensus recovery requires two complete closed identifiers and stays manual",delegate {
                var tasks=new List<WatchTask>{Target};
                var raw=new List<string>{"请A380号取餐","请A38号取餐"};
                var filtered=new List<string>{"请A30号取餐","请A38号到前台"};
                var match=NoiseReviewPolicy.ChooseConsensus(raw,filtered,tasks,0);
                Check(match!=null && match.Level==MatchLevel.FUZZY_SUSPECT && match.Confidence<Target.HighThreshold,"consensus authorized playback or lost exact candidate");
                foreach(string text in new[]{"请A380号取餐","请B38号取餐","请三十八号取餐","A38","温度A38度","请到38号窗口"}) {
                    var invalid=new List<string>{text};
                    Check(NoiseReviewPolicy.ChooseConsensus(raw,invalid,tasks,0)==null,"filtered accepted "+text);
                    Check(NoiseReviewPolicy.ChooseConsensus(invalid,filtered,tasks,0)==null,"raw accepted "+text);
                }
            });
            Test("consensus recovery rejects inactive expired and multiple targets",delegate {
                var text=new List<string>{"请A38号取餐","请B38号取餐"};
                Check(NoiseReviewPolicy.ChooseConsensus(text,text,new List<WatchTask>{Target,new WatchTask{Id="b",Keyword="B38",Category=TaskCategory.QUEUE_NUMBER}},0)==null,"ambiguous tasks assigned");
                var task=Target;task.IsActive=false;
                Check(!NoiseReviewPolicy.HasConsensusCandidate(text,new List<WatchTask>{task},0),"inactive task decoded again");
                task.IsActive=true;task.ExpiresAtMs=1;
                Check(NoiseReviewPolicy.ChooseConsensus(text,text,new List<WatchTask>{task},2)==null,"expired task assigned");
            });
            Test("review pipeline skips alternatives after ordinary recovery and clears scratch",delegate {
                var raw=new short[]{120,-240,360};short[] scratch=null;
                var review=NoiseReviewPipeline.Run("听不清",raw,new List<WatchTask>{Target},0,
                    delegate(short[] pcm){scratch=pcm;return "请A38号取餐";},
                    delegate(short[] pcm){throw new Exception("unnecessary alternatives decode");});
                Check(review.Path=="denoise" && review.Match!=null,"ordinary recovery missing");
                Check(Array.TrueForAll(scratch,x=>x==0) && raw[0]==120,"scratch not cleared or raw mutated");
            });
            Test("review pipeline short circuits absent raw candidates and clears failures",delegate {
                int calls=0;short[] scratch=null;var raw=new short[]{120,-240};
                var review=NoiseReviewPipeline.Run("听不清",raw,new List<WatchTask>{Target},0,
                    delegate(short[] pcm){scratch=pcm;return "听不清";},
                    delegate(short[] pcm){calls++;return new List<string>{"请A380号取餐"};});
                Check(review.Match==null && calls==1 && Array.TrueForAll(scratch,x=>x==0),"unnecessary second decode or scratch retained");
                bool failed=false;
                try {NoiseReviewPipeline.Run("听不清",raw,new List<WatchTask>{Target},0,
                    delegate(short[] pcm){scratch=pcm;throw new InvalidOperationException("decode failure");},
                    delegate(short[] pcm){return new List<string>();});}catch(InvalidOperationException){failed=true;}
                Check(failed && Array.TrueForAll(scratch,x=>x==0) && raw[0]==120,"exception cleanup lost");
            });
            Test("legacy replay recovers consensus without trusting path likelihood",delegate {
                int calls=0;var raw=new short[]{120,-240};
                var review=NoiseReviewPipeline.Run("请A380号取餐",raw,new List<WatchTask>{Target},0,
                    delegate(short[] pcm){return "听不清";},
                    delegate(short[] pcm){calls++;return new List<string>{"请A38号取餐"};},strictQueue:false);
                Check(calls==2 && review.Path=="consensus" && review.Match.Level==MatchLevel.FUZZY_SUSPECT,"consensus path not used");
                Check(review.RawAlternatives.Count==1 && review.FilteredAlternatives.Count==1,"audit alternatives missing");
                Check(NoiseReviewPolicy.Choose("请A380号取餐","请A38号取餐",new List<WatchTask>{Target},0)==null,"legacy conflicting-primary veto weakened");
            });
            Test("destination window and casual numbers do not block recovery",delegate {
                var tasks=new List<WatchTask>{Target};
                foreach(string primary in new[]{"请到二号窗口取餐","请到2号窗口取餐","请到一楼前台","请一位顾客一会儿到前台"})
                    Check(NoiseReviewPolicy.Choose(primary,"请爱三十八号到二号窗口取餐",tasks,0).Level==MatchLevel.FUZZY_SUSPECT,primary);
                foreach(string conflict in new[]{"请B38号到二号窗口","请二十四号到二号窗口"})
                    Check(NoiseReviewPolicy.Choose(conflict,"请A38号到二号窗口",tasks,0)==null,conflict);
                Check(!QueueNumberMatcher.HasConflictingNumber("请三十八号到二号窗口",Target),"window number blocked biased speech check");
            });
            Test("noise filter preserves silence and reduces known noise",delegate {
                var silent=NoiseReviewFilter.Process(new short[16000]);Check(Array.TrueForAll(silent,x=>x==0),"silence changed");
                var random=new Random(83);var clean=new double[32000];var noisy=new short[32000];
                for(int i=0;i<clean.Length;i++){clean[i]=i>=6400 && i<25600?6500*Math.Sin(2*Math.PI*1000*i/16000)*Math.Sin(Math.PI*(i-6400)/19200):0;
                    noisy[i]=(short)Math.Round(clean[i]+random.Next(-2300,2301));}
                var filtered=NoiseReviewFilter.Process(noisy);double before=0,after=0;
                for(int i=0;i<clean.Length;i++){before+=Math.Pow(noisy[i]-clean[i],2);after+=Math.Pow(filtered[i]-clean[i],2);}
                Check(10*Math.Log10(before/after)>1.5,"known noise not reduced");
            });
            Test("authenticated UDP handshake and replay command",delegate{
                int replayCount=0;
                string requestedEvent=null;
                const string code="ABCD-EFGH-JKLM-NPQR";
                using(var receiver=new System.Net.Sockets.UdpClient(45821))
                using(var bus=new CrossDeviceSyncBus(delegate(string ip){System.Threading.Interlocked.Increment(ref replayCount);},delegate(string ip){},
                    delegate(string ip,string eventId){requestedEvent=eventId;})) {
                    receiver.Client.ReceiveTimeout=2000;
                    bus.ConfigurePairingCode(code);bus.SetEnabled(true);
                    var address=new System.Net.IPEndPoint(System.Net.IPAddress.Loopback,45820);
                    byte[] plain=Encoding.UTF8.GetBytes("{\"type\":\"CMD_REPLAY_5S\"}");
                    receiver.Send(plain,plain.Length,address);System.Threading.Thread.Sleep(80);
                    Check(bus.ConnectedWearIp==null && replayCount==0,"unpaired plaintext accepted");
                    var sender=new AuthenticatedSyncCodec(code);
                    string heartbeat=sender.Encode("{\"type\":\"CMD_HEARTBEAT\"}",DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    byte[] bytes=Encoding.UTF8.GetBytes(heartbeat);receiver.Send(bytes,bytes.Length,address);
                    var endpoint=new System.Net.IPEndPoint(System.Net.IPAddress.Any,0);
                    string response=Encoding.UTF8.GetString(receiver.Receive(ref endpoint));
                    string ack=new AuthenticatedSyncCodec(code).Decode(response,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    Check(ack.Contains("HEARTBEAT_ACK") && ack.Contains("eventReplay"),"no event replay capability in authenticated acknowledgement");
                    Check(bus.ConnectedWearIp=="127.0.0.1","peer not connected");
                    string command=sender.Encode("{\"type\":\"CMD_REPLAY_5S\"}",DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    bytes=Encoding.UTF8.GetBytes(command);receiver.Send(bytes,bytes.Length,address);receiver.Send(bytes,bytes.Length,address);
                    for(int i=0;i<30 && replayCount==0;i++)System.Threading.Thread.Sleep(20);
                    System.Threading.Thread.Sleep(80);
                    Check(replayCount==1,"remote replay should execute once");
                    string eventCommand=sender.Encode("{\"type\":\"CMD_REPLAY_5S\",\"eventId\":\"event-123\"}",DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    bytes=Encoding.UTF8.GetBytes(eventCommand);receiver.Send(bytes,bytes.Length,address);
                    for(int i=0;i<30 && requestedEvent==null;i++)System.Threading.Thread.Sleep(20);
                    Check(requestedEvent=="event-123" && replayCount==1,"event replay must use the requested event");
                }
            });
            int decodeIndex=Array.IndexOf(args,"--decode-token");
            if(Array.IndexOf(args,"--speech")>=0)Test("actual Vosk streaming controls and unbiased noise review",delegate {
                string runtime=Path.Combine(Path.GetDirectoryName(typeof(CoreRegressionTests).Assembly.Location),"speech-runtime");
                Directory.CreateDirectory(runtime);
                using(var archive=System.IO.Compression.ZipFile.OpenRead(Path.Combine(root,"desktop/assets/runtime_bundle.zip")))
                    foreach(var entry in archive.Entries) {
                        if(!entry.FullName.StartsWith("bin/",StringComparison.Ordinal) || string.IsNullOrEmpty(entry.Name))continue;
                        string target=Path.GetFullPath(Path.Combine(runtime,entry.FullName));
                        Check(target.StartsWith(Path.GetFullPath(runtime)+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase),"invalid runtime path");
                        Directory.CreateDirectory(Path.GetDirectoryName(target));
                        if(!File.Exists(target))System.IO.Compression.ZipFileExtensions.ExtractToFile(entry,target);
                    }
                using(var engine=new NativeVoskEngine()) {
                    engine.Initialize(Path.Combine(runtime,"bin"),Path.Combine(root,"app/src/main/assets/vosk-model-cn"));
                    foreach(string name in new[]{"control_a38.wav","control_a380.wav","control_b38.wav","control_38.wav"}) {
                        engine.ResetRealtimeSession();var tracker=new SpeechEventTracker();var gate=new TwoStageVadGate();
                        var live=new SpeechEventTracker(strictQueue:true);
                        int liveHigh=0,liveReview=0,liveWake=0;
                        short[] pcm=MainForm.LoadWav(Path.Combine(root,"app/src/main/assets/demo_clips",name));
                        Check(pcm!=null && pcm.Length>0,"invalid control WAV");
                        var tasks=new List<WatchTask>{Target};int high=0,fuzzy=0;string transcript="";
                        var frameTimes=new List<double>();
                        for(int offset=0;offset<pcm.Length+32000;offset+=1600) {
                            var frame=new short[1600];int count=Math.Min(1600,Math.Max(0,pcm.Length-offset));
                            if(count>0)Array.Copy(pcm,offset,frame,0,count);
                            long end=offset+1600;bool spike;gate.Evaluate(frame,frame.Length,end*1000/16000,out spike);
                            long frameBegin=System.Diagnostics.Stopwatch.GetTimestamp();
                            bool final;PinyinFuzzyMatcher.MatchResult match;
                            string text=engine.ProcessRealtimeFrame(frame,frame.Length,tasks,out final,out match);
                            if(!string.IsNullOrEmpty(text))transcript=text;
                            live.ReconcilePrimaryText(engine.PrimaryText,final);
                            live.Offer(match,end);
                            liveWake+=live.PollInstantWake(end).Count;
                            foreach(var completed in live.Advance(end,gate.IsEnergetic,final))
                                if(completed.Match.Level==MatchLevel.HIGH_CONFIDENCE)liveHigh++;else liveReview++;
                            tracker.ReconcilePrimaryText(engine.PrimaryText,final);
                            if(match!=null)tracker.Offer(match,end);
                            foreach(var completed in tracker.Advance(end,gate.IsEnergetic,final))
                                if(completed.Match.Level==MatchLevel.HIGH_CONFIDENCE)high++;else fuzzy++;
                            frameTimes.Add((System.Diagnostics.Stopwatch.GetTimestamp()-frameBegin)*1000.0/System.Diagnostics.Stopwatch.Frequency);
                        }
                        frameTimes.Sort();
                        Console.WriteLine("PERF_VOSK sample="+name+" frames="+frameTimes.Count+" p50_ms="+frameTimes[frameTimes.Count/2].ToString("F3",System.Globalization.CultureInfo.InvariantCulture)+" p95_ms="+frameTimes[(int)(frameTimes.Count*.95)].ToString("F3",System.Globalization.CultureInfo.InvariantCulture)+" max_ms="+frameTimes[frameTimes.Count-1].ToString("F3",System.Globalization.CultureInfo.InvariantCulture));
                        Console.WriteLine("SPEECH_ACTUAL "+name+" high="+high+" fuzzy="+fuzzy+" transcript="+transcript);
                        if(name=="control_a38.wav")Check(high>0,"clear target was not detected");
                        else Check(high==0,"negative or incomplete identifier triggered automatic alert");
                        if(name=="control_38.wav")Check(fuzzy>0,"missing-letter control should request review in legacy replay");
                        Console.WriteLine("STRICT_ACTUAL "+name+" high="+liveHigh+" fuzzy="+liveReview+" instant="+liveWake);
                        if(name=="control_a38.wav")Check(liveHigh>0,"strict tracker lost the clear call");
                        else Check(liveHigh+liveReview+liveWake==0,"strict tracker accepted "+name);
                    }
                    foreach(string name in new[]{"a38_noisy.wav","a30_fuzzy.wav","b24_noisy.wav","b25_noisy.wav"}) {
                        var pcm=MainForm.LoadWav(Path.Combine(root,"app/src/main/assets/demo_clips",name));
                        var padded=new short[pcm.Length+16000];Array.Copy(pcm,padded,pcm.Length);
                        string primary=engine.TranscribePrimaryPcm(padded);
                        var filtered=NoiseReviewFilter.Process(padded);
                        string reviewed=engine.TranscribePrimaryPcm(filtered);
                        var watch=new List<WatchTask>{Target};
                        long now=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                        var result=NoiseReviewPolicy.Choose(primary,reviewed,watch,now,strictQueue:false);
                        var strict=NoiseReviewPolicy.Choose(primary,reviewed,watch,now);
                        Console.WriteLine("NOISE_ACTUAL "+name+" primary="+primary+" reviewed="+reviewed+" legacy="+
                            (result==null?"NONE":result.Level.ToString())+" strict="+(strict==null?"NONE":strict.Level.ToString()));
                        if(strict!=null)Check(name=="a38_noisy.wav" && strict.Level==MatchLevel.FUZZY_SUSPECT &&
                            QueueNumberMatcher.HasClosedTargetBoundary(reviewed,Target),"strict review without an exact call: "+reviewed);
                        if(name=="a38_noisy.wav")Check(result!=null && result.Level==MatchLevel.FUZZY_SUSPECT,"original noisy A38 was not recovered for review");
                        else Check(result==null,"noise recovery created a wrong-number alert");
                        Array.Clear(padded,0,padded.Length);Array.Clear(filtered,0,filtered.Length);
                    }
                    // 真实语音驱动的广播变更改绑端到端闭环（合成 WAV -> 真实 Vosk 流式识别 -> BroadcastChangeDetector -> 切换任务后继续命中）
                    Test("speech-driven gate change relay end-to-end", delegate {
                        string ttsScript = @"Add-Type -AssemblyName System.Speech; $s=New-Object System.Speech.Synthesis.SpeechSynthesizer; $s.SelectVoice('Microsoft Huihui Desktop'); $f=New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000,[System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,[System.Speech.AudioFormat.AudioChannel]::Mono); ";
                        string relayDir = Path.Combine(Path.GetTempPath(), "EchoGuardRelay_" + Guid.NewGuid().ToString("N"));
                        Directory.CreateDirectory(relayDir);
                        try {
                            string wChange = Path.Combine(relayDir, "g7012_change.wav");
                            string wNewGate = Path.Combine(relayDir, "gate_8a.wav");
                            string wOtherTrain = Path.Combine(relayDir, "g7099_change.wav");
                            string wRumor = Path.Combine(relayDir, "rumor_12b.wav");
                            string psCmd = ttsScript +
                                "$s.SetOutputToWaveFile('" + wChange.Replace("'", "''") + "',$f); $s.Speak('乘坐吉七零一二次列车的旅客请注意，检票口变更至八爱检票口。'); $s.SetOutputToNull();" +
                                "$s.SetOutputToWaveFile('" + wNewGate.Replace("'", "''") + "',$f); $s.Speak('请到八爱检票口开始检票。'); $s.SetOutputToNull();" +
                                "$s.SetOutputToWaveFile('" + wOtherTrain.Replace("'", "''") + "',$f); $s.Speak('乘坐吉七零九九次列车的旅客请注意，检票口变更至六比检票口。'); $s.SetOutputToNull();" +
                                "$s.SetOutputToWaveFile('" + wRumor.Replace("'", "''") + "',$f); $s.Speak('关于十二比检票口改到八爱检票口的消息不属实，请仍在原检票口候车。'); $s.SetOutputToNull(); $s.Dispose();";
                            var psi = new System.Diagnostics.ProcessStartInfo("powershell.exe", "-NoProfile -Command \"" + psCmd.Replace("\"", "\\\"") + "\"") { UseShellExecute = false, CreateNoWindow = true };
                            using (var proc = System.Diagnostics.Process.Start(psi)) { proc.WaitForExit(30000); Check(proc.ExitCode == 0, "relay TTS synthesis failed"); }

                            Func<string, List<WatchTask>, string> streamTranscribe = delegate(string wavPath, List<WatchTask> tList) {
                                engine.ResetRealtimeSession();
                                short[] pcm = MainForm.LoadWav(wavPath);
                                string outTxt = "";
                                for (int off = 0; off < pcm.Length + 24000; off += 1600) {
                                    var frame = new short[1600];
                                    int n = Math.Min(1600, Math.Max(0, pcm.Length - off));
                                    if (n > 0) Array.Copy(pcm, off, frame, 0, n);
                                    bool fin; PinyinFuzzyMatcher.MatchResult m;
                                    string txt = engine.ProcessRealtimeFrame(frame, frame.Length, tList, out fin, out m);
                                    if (!string.IsNullOrEmpty(engine.PrimaryText)) outTxt = engine.PrimaryText;
                                    else if (!string.IsNullOrEmpty(txt)) outTxt = txt;
                                }
                                return outTxt;
                            };

                            var g7012 = new WatchTask { Id = "g7012", Keyword = "G7012", Category = TaskCategory.STATION_GATE };
                            long nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                            string changeTranscript = streamTranscribe(wChange, new List<WatchTask> { g7012 });
                            var suggestion = BroadcastChangeDetector.Detect(changeTranscript, g7012, new List<WatchTask> { g7012 }, nowMs);
                            Console.WriteLine("SPEECH_RELAY_CHANGE transcript=" + changeTranscript + " suggested=" + (suggestion == null ? "NONE" : suggestion.Keyword));
                            Check(suggestion != null && suggestion.Keyword == "8A检票口", "speech-driven change did not suggest 8A检票口");

                            // 模拟用户确认切换后：暂停旧任务，监听新 8A检票口 并在后续语音中精准自动触发
                            g7012.IsActive = false;
                            var gate8A = new WatchTask { Id = "g8a", Keyword = suggestion.Keyword, Category = suggestion.Category };
                            string nextTranscript = streamTranscribe(wNewGate, new List<WatchTask> { g7012, gate8A });
                            var nextMatch = PinyinFuzzyMatcher.MatchBest(nextTranscript, new List<WatchTask> { gate8A });
                            Console.WriteLine("SPEECH_RELAY_FOLLOWUP transcript=" + nextTranscript + " match=" + (nextMatch == null ? "NONE" : nextMatch.Level.ToString()));
                            Check(nextMatch != null && nextMatch.Level == MatchLevel.HIGH_CONFIDENCE, "follow-up 8A检票口 speech missed");

                            // 负样本：其他车次变更与谣言辟谣语音均不得误建议改绑
                            string otherTxt = streamTranscribe(wOtherTrain, new List<WatchTask> { g7012 });
                            g7012.IsActive = true;
                            Check(BroadcastChangeDetector.Detect(otherTxt, g7012, new List<WatchTask> { g7012 }, nowMs) == null, "other train change leaked to G7012");
                            var g12b = new WatchTask { Id = "g12b", Keyword = "12B检票口", Category = TaskCategory.STATION_GATE };
                            string rumorTxt = streamTranscribe(wRumor, new List<WatchTask> { g12b });
                            Check(BroadcastChangeDetector.Detect(rumorTxt, g12b, new List<WatchTask> { g12b }, nowMs) == null, "rumor speech leaked change suggestion");
                        } finally {
                            try { Directory.Delete(relayDir, true); } catch {}
                        }
                    });
                    Test("far-field attenuated speech recovery and instant wake ahead of tail completion", delegate {
                        short[] clearPcm = MainForm.LoadWav(Path.Combine(root, "app/src/main/assets/demo_clips/control_a38.wav"));
                        var tasks = new List<WatchTask> { Target };
                        var booster = new FarFieldAudioBooster();
                        var gate = new TwoStageVadGate();
                        var tracker = new SpeechEventTracker();
                        engine.ResetRealtimeSession();
                        // 先灌入 25 帧安静微弱底噪使底噪基线收敛到室内真实水平
                        var rng = new Random(19);
                        for (int n = 0; n < 25; n++) {
                            var quiet = new short[800];
                            for (int i = 0; i < quiet.Length; i++) quiet[i] = (short)rng.Next(-50, 51);
                            booster.ProcessInPlace(quiet, quiet.Length);
                            bool sp; gate.Evaluate(quiet, quiet.Length, (n + 1) * 50L, out sp);
                        }
                        // 清晰 A38 语音衰减至 0.12x（约 -18.4 dB），只验证数字弱音，不等价于真实远场房间。
                        long wakeSample = -1, completeSample = -1;
                        bool awake = false, hitHigh = false;
                        long basePos = 25L * 800L;
                        var history = new List<short>();
                        for (int i = 0; i < 25 * 800; i++) history.Add(0);
                        for (int off = 0; off < clearPcm.Length + 16000; off += 800) {
                            var frame = new short[800];
                            int cnt = Math.Min(800, Math.Max(0, clearPcm.Length - off));
                            for (int i = 0; i < cnt; i++) frame[i] = (short)Math.Round(clearPcm[off + i] * 0.12);
                            history.AddRange(frame);
                            long endSample = basePos + off + 800;
                            float g = booster.ProcessInPlace(frame, frame.Length);
                            bool sp; bool wake = gate.Evaluate(frame, frame.Length, endSample * 1000 / 16000, out sp);
                            if (wake) {
                                short[] input = awake ? frame : FarFieldAudioBooster.BoostWindow(history.GetRange(Math.Max(0, history.Count - 4800), Math.Min(4800, history.Count)).ToArray(), g);
                                bool fin; PinyinFuzzyMatcher.MatchResult m;
                                string txt = engine.ProcessRealtimeFrame(input, input.Length, tasks, out fin, out m);
                                if (!string.IsNullOrEmpty(txt)) {
                                    tracker.ReconcilePrimaryText(engine.PrimaryText, fin);
                                    if (engine.LastMatches != null) foreach (var mm in engine.LastMatches) tracker.Offer(mm, endSample);
                                    if (wakeSample < 0 && tracker.PollInstantWake(endSample).Count > 0) wakeSample = endSample;
                                }
                                var done = tracker.Advance(endSample, gate.IsEnergetic, fin);
                                foreach (var d in done) {
                                    if (d.Match.Level == MatchLevel.HIGH_CONFIDENCE) hitHigh = true;
                                    if (completeSample < 0) completeSample = endSample;
                                }
                            } else if (awake) {
                                PinyinFuzzyMatcher.MatchResult tm;
                                engine.FlushRealtimeSession(tasks, out tm);
                                var done = tracker.Advance(endSample, false, true);
                                foreach (var d in done) {
                                    if (d.Match.Level == MatchLevel.HIGH_CONFIDENCE) hitHigh = true;
                                    if (completeSample < 0) completeSample = endSample;
                                }
                            }
                            awake = wake;
                        }
                        Console.WriteLine("FARFIELD_A38_12PCT hitHigh=" + hitHigh + " wakeSample=" + wakeSample + " completeSample=" + completeSample + " gain=" + booster.LastAppliedGain.ToString("F2", System.Globalization.CultureInfo.InvariantCulture));
                        Check(hitHigh, "far-field 12% (-18.4 dB) voice failed to wake Vosk at HIGH_CONFIDENCE");
                        Check(wakeSample > 0 && (completeSample < 0 || wakeSample <= completeSample), "instant wake did not precede or match full sentence completion");
                    });
                }
            });
            if(decodeIndex>=0)Test("decode Kotlin encrypted packet",delegate{
                string decoded=new AuthenticatedSyncCodec("ABCD-EFGH-JKLM-NPQR").Decode(args[decodeIndex+1],1000001);
                Check(decoded!=null && decoded.Contains("跨端B26"),"Kotlin/C# encryption mismatch");
            });
            if(Array.IndexOf(args,"--ocr")>=0)Test("Windows OCR actual image",delegate{
                string dir=Path.Combine(Path.GetTempPath(),"EchoGuardOcrTests");
                Directory.CreateDirectory(dir);
                string image=Path.Combine(dir,Guid.NewGuid().ToString("N")+"样票.png");
                try {
                    WindowsTicketOcr.CreateSample(image,"TEA");
                    long t0=System.Diagnostics.Stopwatch.GetTimestamp();
                    var result=WindowsTicketOcr.Recognize(image);
                    double coldMs=(System.Diagnostics.Stopwatch.GetTimestamp()-t0)*1000.0/System.Diagnostics.Stopwatch.Frequency;
                    long t1=System.Diagnostics.Stopwatch.GetTimestamp();
                    var warmResult=WindowsTicketOcr.Recognize(image);
                    double warmMs=(System.Diagnostics.Stopwatch.GetTimestamp()-t1)*1000.0/System.Diagnostics.Stopwatch.Frequency;
                    Console.WriteLine("PERF_OCR cold_ms="+coldMs.ToString("F1",System.Globalization.CultureInfo.InvariantCulture)+" warm_ms="+warmMs.ToString("F1",System.Globalization.CultureInfo.InvariantCulture));
                    Console.WriteLine("OCR_ACTUAL="+result.Text.Replace("\r","").Replace("\n"," | "));
                    Check(result.Text.Contains("A38") && warmResult.Text.Contains("A38"),"image OCR did not recover A38");
                    Check(HotwordSemanticParser.Parse(result.Text).Exists(x=>x.Keyword=="A38"),"OCR result did not produce queue task");
                } finally{WindowsTicketOcr.Shutdown();if(File.Exists(image))File.Delete(image);}
            });
            Test("name false positive retracts when revised to another name", delegate {
                var wang = new WatchTask { Id = "wang", Keyword = "王建国", Category = TaskCategory.PERSONAL_NAME };
                var tasks = new List<WatchTask> { wang };
                var biasMatches = PinyinFuzzyMatcher.MatchAll("王建国", tasks);
                var filtered = NativeVoskEngine.PickAllMatches("请黄建国到前台", "王建国", tasks);
                Check(filtered.Count == 0, "biased decoder leaked name when main transcript had 黄建国");
                var tracker = new SpeechEventTracker();
                tracker.Offer(biasMatches[0], 16000);
                tracker.ReconcilePrimaryText("请黄建国到前台", true);
                Check(tracker.Advance(24000, false, true).Count == 0, "name false positive was not retracted on final revision");
            });
            Test("multiple tasks in single utterance are order independent and complete", delegate {
                var a38 = new WatchTask { Id = "t1", Keyword = "A38", Category = TaskCategory.QUEUE_NUMBER };
                var b24 = new WatchTask { Id = "t2", Keyword = "B24", Category = TaskCategory.QUEUE_NUMBER };
                const string sentence = "请A38号和B24号顾客到前台取餐";
                var r1 = PinyinFuzzyMatcher.MatchAll(sentence, new List<WatchTask> { a38, b24 });
                var r2 = PinyinFuzzyMatcher.MatchAll(sentence, new List<WatchTask> { b24, a38 });
                Check(r1.Count == 2 && r2.Count == 2, "expected both tasks matched");
                Check(r1[0].Task.Keyword == "A38" && r1[1].Task.Keyword == "B24", "unexpected deterministic order 1");
                Check(r2[0].Task.Keyword == "A38" && r2[1].Task.Keyword == "B24", "unexpected deterministic order 2");
                var tracker = new SpeechEventTracker();
                foreach (var m in r1) tracker.Offer(m, 16000);
                var completed = tracker.Advance(24000, false, true);
                Check(completed.Count == 2, "expected both completed events in tracker");
            });
            Test("postposed rumor and negation never suggest gate change", delegate {
                var gate = new WatchTask { Id = "g12b", Keyword = "12B检票口", Category = TaskCategory.STATION_GATE };
                var g7012 = new WatchTask { Id = "t7012", Keyword = "G7012", Category = TaskCategory.STATION_GATE };
                Check(BroadcastChangeDetector.Detect("12B改到8A的消息不属实", gate, new List<WatchTask> { gate }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) == null, "short rumor leaked");
                Check(BroadcastChangeDetector.Detect("12B检票口改到8A检票口，请勿相信", gate, new List<WatchTask> { gate }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) == null, "retract phrase leaked");
                Check(BroadcastChangeDetector.Detect("网传G7012次列车检票口改到8A检票口", g7012, new List<WatchTask> { g7012 }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) == null, "rumor prefix leaked");
                var pos = BroadcastChangeDetector.Detect("12B改到8A，请尽快候车", gate, new List<WatchTask> { gate }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                Check(pos != null && pos.Keyword == "8A检票口", "positive short change missed");
            });
            Test("contextual homophones match without everyday phrase false positives", delegate {
                string[,] cases = {
                    {"B26","请必二十六号顾客到前采取餐"},
                    {"C09","请西陵九号顾客到前采取餐"},
                    {"D12","请的十二号顾客到前采取餐"},
                    {"A208","情爱二百淋巴好顾客到前采取餐"},
                    {"8056","请把零五六号顾客到前采取餐"},
                    {"82","请吧十二号顾客到前采取餐"},
                    {"G64","请及六十四十四号顾客到前采取餐"},
                    {"F07","请爱茯苓七号顾客到前采取餐"},
                    {"A209","请爱二百零九九号顾客到前采取餐"}
                };
                for (int i = 0; i < cases.GetLength(0); i++) {
                    var t = new WatchTask { Id = "h" + i, Keyword = cases[i, 0], Category = TaskCategory.QUEUE_NUMBER };
                    var res = PinyinFuzzyMatcher.MatchBest(cases[i, 1], new List<WatchTask> { t });
                    Check(res != null && res.Level == MatchLevel.HIGH_CONFIDENCE, "missed homophone " + cases[i, 0]);
                }
                var d38 = new WatchTask { Id = "d38", Keyword = "D38", Category = TaskCategory.QUEUE_NUMBER };
                var ord = PinyinFuzzyMatcher.MatchBest("请第三十八号顾客到前采取餐", new List<WatchTask> { d38 });
                Check(ord == null || ord.Level != MatchLevel.HIGH_CONFIDENCE, "ordinal 第38 became HIGH D38");
                string[,] traps = {
                    {"80","请把零钱和雨伞收好"},
                    {"8","请把零钱和雨伞收好"},
                    {"85","请把五个餐盘端走"},
                    {"5","请把五个餐盘端走"},
                    {"82","我们走吧十二点吃饭"},
                    {"12","我们走吧十二点吃饭"},
                    {"D12","我的十二个同学到了"},
                    {"12","我的十二个同学到了"},
                    {"C09","欢迎来到西陵峡风景区"},
                    {"08","体检显示淋巴结正常"},
                    {"208","体检显示淋巴结正常"},
                    {"B26","他必二十六岁才毕业"},
                    {"26","他必二十六岁才毕业"}
                };
                for (int i = 0; i < traps.GetLength(0); i++) {
                    var t = new WatchTask { Id = "tr" + i, Keyword = traps[i, 0], Category = TaskCategory.QUEUE_NUMBER };
                    Check(QueueNumberMatcher.MatchNumber(traps[i, 1], t) == null, "everyday trap matched " + traps[i, 0] + " on " + traps[i, 1]);
                }
                var g7012 = new WatchTask { Id = "tg", Keyword = "G7012", Category = TaskCategory.STATION_GATE };
                var sug = BroadcastChangeDetector.Detect("乘坐及欺凌一二次列车的旅客请注意检票口变更去把爱检票口", g7012, new List<WatchTask> { g7012 }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                Check(sug != null && sug.Keyword == "8A检票口", "spoken broadcast change missed");
                var g12b = new WatchTask { Id = "tg2", Keyword = "12B检票口", Category = TaskCategory.STATION_GATE };
                Check(BroadcastChangeDetector.Detect("关于十二比检票口改道吧爱检票口的消息不属实，请仍在原检票口候车", g12b, new List<WatchTask> { g12b }, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) == null, "spoken rumor leaked");
            });
            Test("adaptive pre-roll trims leading silence while preserving utterance head", delegate {
                var tracker = new SpeechEventTracker();
                for (long end = 1600; end <= 64000; end += 1600) tracker.Advance(end, false, false);
                tracker.Advance(65600, true, false);
                tracker.Advance(67200, true, false);
                tracker.Offer(Match("请诶三十八号"), 80000);
                var done = tracker.Advance(89600, false, true)[0];
                Check(done.StartSample >= 60000 && done.StartSample <= 62000, "unexpected adaptive start " + done.StartSample);
            });
            Test("far-field booster amplifies weak voice while leaving stationary noise flat", delegate {
                var booster = new FarFieldAudioBooster();
                var silent = new short[800];
                booster.ProcessInPlace(silent, silent.Length);
                Check(Array.TrueForAll(silent, x => x == 0), "silence modified by booster");
                var rng = new Random(19);
                for (int n = 0; n < 25; n++) {
                    var quiet = new short[800];
                    for (int i = 0; i < quiet.Length; i++) quiet[i] = (short)rng.Next(-70, 71);
                    booster.ProcessInPlace(quiet, quiet.Length);
                }
                Check(booster.LastAppliedGain <= 1.05f, "stationary noise boosted unexpectedly: " + booster.LastAppliedGain);
                int boostedPeak = 0;
                for (int n = 0; n < 3; n++) {
                    var weak = new short[800];
                    for (int i = 0; i < weak.Length; i++) weak[i] = (short)Math.Round(500.0 * Math.Sin(2.0 * Math.PI * 520.0 * i / 16000.0));
                    booster.ProcessInPlace(weak, weak.Length);
                    foreach (short s in weak) boostedPeak = Math.Max(boostedPeak, Math.Abs((int)s));
                }
                Check(booster.LastAppliedGain >= 4.0f && boostedPeak >= 2000 && boostedPeak <= 31000, "weak voice not boosted cleanly");
            });
            Test("instant wake fires immediately on bounded number and retracts ambiguous name", delegate {
                var tracker = new SpeechEventTracker();
                tracker.Offer(Match("请A38号"), 16000);
                var immediate = tracker.PollInstantWake(16000);
                Check(immediate.Count == 1 && immediate[0].Task.Keyword == "A38", "bounded number did not instant wake");
                Check(tracker.PollInstantWake(16800).Count == 0, "duplicate instant wake fired");
                var wang = new WatchTask { Id = "wang2", Keyword = "王建国", Category = TaskCategory.PERSONAL_NAME };
                var tracker2 = new SpeechEventTracker();
                tracker2.Offer(PinyinFuzzyMatcher.MatchAll("王建国", new List<WatchTask> { wang })[0], 16000);
                Check(tracker2.PollInstantWake(24000).Count == 0, "name must wait for completed event");
                tracker2.ReconcilePrimaryText("请黄建国到前台", true);
                Check(tracker2.PollInstantWake(24000).Count == 0, "retracted name fired wake");
            });
            Test("bare number never wakes before a later digit revision", delegate {
                var tracker = new SpeechEventTracker();
                tracker.Offer(Match("请A38"), 16000);
                Check(tracker.PollInstantWake(20000).Count == 0, "250ms elapsed is not a number boundary");
                Check(tracker.PollInstantWake(40000).Count == 0, "bare partial woke after a longer wait");
                tracker.ReconcilePrimaryText("请A380号", true);
                Check(tracker.Advance(40800, false, true).Count == 0, "revised long number created an alert");
            });
            Test("early wake boundary belongs to the matched identifier", delegate {
                Check(QueueNumberMatcher.HasClosedTargetBoundary("请爱三十八好顾客", Target), "contextual spoken number tail not normalized");
                foreach (string text in new[]{"请到前台等候A38", "请A38和B24号"}) {
                    var tracker = new SpeechEventTracker();
                    tracker.Offer(Match(text), 16000);
                    Check(tracker.PollInstantWake(24000).Count == 0, "unrelated boundary accepted: " + text);
                }
                var bounded = new SpeechEventTracker();
                bounded.Offer(Match("请A38号"), 16000);
                Check(bounded.PollInstantWake(16000).Count == 1, "valid bounded number lost early cue");
            });
            Test("gate letter suffix closes only after the complete identifier", delegate {
                var gate = new WatchTask { Id="gate_boundary", Keyword="12B检票口", Category=TaskCategory.STATION_GATE };
                Check(!QueueNumberMatcher.HasClosedTargetBoundary("12B", gate), "bare gate woke early");
                Check(QueueNumberMatcher.HasClosedTargetBoundary("12B检票口", gate), "literal suffix not closed");
                Check(QueueNumberMatcher.HasClosedTargetBoundary("十二比检票口", gate), "spoken suffix not closed");
                Check(!QueueNumberMatcher.HasClosedTargetBoundary("12检票口", gate), "missing suffix accepted");
                Check(!QueueNumberMatcher.HasClosedTargetBoundary("12B和8A检票口", gate), "other gate boundary accepted");
            });
            Test("bare numeric destination partial never produces a cue", delegate {
                foreach (string keyword in new[]{"2", "8"}) {
                    var task = new WatchTask { Id="dest_"+keyword, Keyword=keyword, Category=TaskCategory.QUEUE_NUMBER };
                    foreach (string text in new[]{"到"+keyword+"号", "到"+keyword+"号窗", "到"+keyword+"号窗口", "到"+keyword+"号餐台"}) {
                        var tracker = new SpeechEventTracker();
                        var match = QueueNumberMatcher.MatchNumber(text, task);
                        if (match != null) tracker.Offer(match, 16000);
                        Check(tracker.PollInstantWake(24000).Count == 0, "destination partial interrupted: " + text);
                    }
                    Check(QueueNumberMatcher.HasClosedTargetBoundary("请"+keyword+"号顾客取餐", task), "unambiguous numeric queue cue lost");
                }
            });
            Test("biased decoder cannot supply a missing queue prefix", delegate {
                const string primary="请三十八号顾客取餐";
                var found=NativeVoskEngine.PickAllMatches(primary,"请爱三十八号顾客取餐",new List<WatchTask>{Target});
                Check(found.Count==1 && found[0].Level==MatchLevel.FUZZY_SUSPECT && found[0].MatchedSnippet==primary,
                    "biased prefix replaced the primary transcript");
                var tracker=new SpeechEventTracker(strictQueue:true);
                tracker.Offer(Match("请A38号"),8000);
                tracker.ReconcilePrimaryText(primary,true);
                tracker.Offer(found[0],16000);
                Check(tracker.PollInstantWake(16000).Count==0 && tracker.Advance(17000,false,true).Count==0,
                    "missing prefix created a queue alert");
            });
            Test("live queue requires a complete ticket and evidence for an automatic alert", delegate {
                foreach (var pair in new[]{new[]{"D76","请的七十六号顾客取餐"},new[]{"B93","B93号咨询处"}}) {
                    var tracker=new SpeechEventTracker(strictQueue:true);
                    var task=new WatchTask{Id=pair[0],Keyword=pair[0],Category=TaskCategory.QUEUE_NUMBER};
                    tracker.Offer(QueueNumberMatcher.MatchNumber(pair[1],task),16000);
                    Check(tracker.PollInstantWake(16000).Count==0,"unexpected automatic cue: "+pair[1]);
                    var completed=tracker.Advance(17000,false,true);
                    Check(completed.Count==1 && completed[0].Match.Level==MatchLevel.FUZZY_SUSPECT, pair[1]);
                }
                foreach (string text in new[]{"下一位，38号顾客取餐","下一位：A37号取药"}) {
                    var tracker=new SpeechEventTracker(strictQueue:true);
                    tracker.Offer(Match(text),16000);
                    Check(tracker.Advance(17000,false,true).Count==0,"different customer notified: "+text);
                }
            });
            Test("a corrected hypothesis may complete once without a second instant cue", delegate {
                var tracker=new SpeechEventTracker(strictQueue:true);
                tracker.Offer(Match("请A38号顾客"),16000);
                Check(tracker.PollInstantWake(16000).Count==1,"first cue missing");
                tracker.ReconcilePrimaryText("请A380号顾客",false);
                tracker.Offer(Match("请A38号顾客取餐"),22400);
                Check(tracker.PollInstantWake(22400).Count==0,"repeated cue");
                Check(tracker.Advance(23500,false,true).Count==1,"lost final alert");
            });
            Test("a service name can continue beyond the verb and never override a customer",delegate {
                var tracker=new SpeechEventTracker(strictQueue:true);
                foreach(string text in new[]{"请A38号取餐服","请A38号取餐服务","请A38号取餐服务窗"}) {
                    tracker.Offer(Match(text),16000);
                    Check(tracker.PollInstantWake(16000).Count==0,text);
                }
                tracker.ReconcilePrimaryText("请A38号取餐服务窗口",true);
                Check(tracker.Advance(18000,false,true).Count==0,"location survived correction");
                var task=new WatchTask{Id="38",Keyword="38",Category=TaskCategory.QUEUE_NUMBER};
                var match=QueueNumberMatcher.MatchNumber("轮到 38 号，顾客请到 38 号窗口",task);
                Check(match!=null && match.Level==MatchLevel.HIGH_CONFIDENCE,"lost the first caller");
            });
            Test("ordinal and missing letters cannot reach a live queue review", delegate {
                var task=new WatchTask {Id="d38",Keyword="D38",Category=TaskCategory.QUEUE_NUMBER};
                var tasks=new List<WatchTask>{task};
                const string ordinal="请第三十八号顾客到前采取餐";
                var tracker=new SpeechEventTracker(strictQueue:true);
                tracker.Offer(QueueNumberMatcher.MatchNumber(ordinal,task),16000);
                Check(tracker.PollInstantWake(16000).Count==0 && tracker.Advance(16800,false,true).Count==0,
                    "ordinal reached primary queue dispatch");
                foreach(string text in new[]{ordinal,"请三十八号顾客取餐","第 38 号","请 38 号","下一位，38号顾客请取件"}) {
                    Check(DialectReviewPolicy.Choose(text,text,tasks,0)==null,"dialect accepted missing D: "+text);
                    Check(NoiseReviewPolicy.Choose("没听清",text,tasks,0)==null,"denoising accepted missing D: "+text);
                }
            });
            Test("supplementary readings cannot replace another customer or an ordinal", delegate {
                var tasks=new List<WatchTask>{new WatchTask{Id="d",Keyword="D38",Category=TaskCategory.QUEUE_NUMBER}};
                const string call="请D38号顾客取餐";
                foreach(string text in new[]{"请第三十八号顾客到前采取餐","请 38 号","轮到38号顾客取餐",
                    "下一位，38号顾客请取件","请B38号顾客取餐","请D380号","请到D38号取餐窗口"}) {
                    Check(DialectReviewPolicy.Choose(text,call,tasks,0)==null,"dialect replaced "+text);
                    Check(NoiseReviewPolicy.Choose(text,call,tasks,0)==null,"denoising replaced "+text);
                    var result=NoiseReviewPipeline.Run(text,new short[800],tasks,0,pcm=>"",
                        pcm=>new List<string>{call});
                    Check(result.Match==null && result.Path=="","alternatives overrode "+text);
                }
            });
            Test("clear separate calls survive queue review without enabling automatic playback", delegate {
                var tasks=new List<WatchTask>{new WatchTask{Id="d",Keyword="D38",Category=TaskCategory.QUEUE_NUMBER}};
                const string call="请D38号顾客取餐";
                foreach(string primary in new[]{"听不清","请到二号窗口","请第三十八号顾客取餐。"+call,"请D38号去窗口办理"}) {
                    var dialect=DialectReviewPolicy.Choose(primary,call,tasks,0);
                    var noise=NoiseReviewPolicy.Choose(primary,call,tasks,0);
                    var consensus=NoiseReviewPipeline.Run(primary,new short[800],tasks,0,pcm=>"",
                        pcm=>new List<string>{call});
                    foreach(var match in new[]{dialect,noise,consensus.Match})
                        Check(match!=null && match.Level==MatchLevel.FUZZY_SUSPECT,"lost or escalated "+primary);
                }
                var numeric=new List<WatchTask>{new WatchTask{Id="38",Keyword="38",Category=TaskCategory.QUEUE_NUMBER}};
                Check(DialectReviewPolicy.Choose("听不清","轮到38号顾客取餐",numeric,0)!=null,"lost explicit numeric call");
            });
            Test("strict queue reviews preserve leading zeros and require a closed call", delegate {
                var tasks=new List<WatchTask>{new WatchTask{Id="a",Keyword="A038",Category=TaskCategory.QUEUE_NUMBER}};
                foreach(string text in new[]{"请A38号顾客取餐","请到A038号","A038","请A038号取件窗口"}) {
                    Check(DialectReviewPolicy.Choose("没听清",text,tasks,0)==null,"dialect accepted "+text);
                    Check(NoiseReviewPolicy.Choose("没听清",text,tasks,0)==null,"denoising accepted "+text);
                    var alternatives=new List<string>{text};
                    var complete=new List<string>{"请A038号顾客取餐"};
                    Check(NoiseReviewPolicy.ChooseConsensus(alternatives,complete,tasks,0)==null,"raw accepted "+text);
                    Check(NoiseReviewPolicy.ChooseConsensus(complete,alternatives,tasks,0)==null,"clean accepted "+text);
                }
                Check(NoiseReviewPolicy.Choose("听不清","请A038号顾客取餐",tasks,0)!=null,"lost complete A038");
                Check(NoiseReviewPolicy.Choose("但是好那潜台词啊","三十八好不热闹潜台词",new List<WatchTask>{Target},0)==null,
                    "the noisy A38 clip cannot supply its missing letter");
            });
            Test("patient titles close numeric calls for manual review", delegate {
                const string patient="请二洞八号患者取药";
                var tasks=new List<WatchTask>{new WatchTask{Id="p",Keyword="208",Category=TaskCategory.QUEUE_NUMBER}};
                var readings=new List<string>{patient};
                var dialect=DialectReviewPolicy.Choose("听不清",patient,tasks,0);
                var denoised=NoiseReviewPolicy.Choose("听不清",patient,tasks,0);
                var consensus=NoiseReviewPolicy.ChooseConsensus(readings,readings,tasks,0);
                foreach(var match in new[]{dialect,denoised,consensus})
                    Check(match!=null && match.Level==MatchLevel.FUZZY_SUSPECT,"lost or promoted the patient call");
                Check(NoiseReviewPolicy.Choose("听不清","请到二洞八号取药窗口",tasks,0)==null,"pharmacy location became patient");
            });
            Test("an ordinal remains a competing number before a title or unfamiliar action", delegate {
                var tasks=new List<WatchTask>{new WatchTask{Id="d",Keyword="D38",Category=TaskCategory.QUEUE_NUMBER}};
                foreach(var tail in new[]{"患者取药","女士请进","排队等候","请注意"}) {
                    string primary="请第三十八号"+tail, secondary="请弟三十八号"+tail;
                    Check(DialectReviewPolicy.Choose(primary,secondary,tasks,0)==null,"dialect replaced "+primary);
                    Check(NoiseReviewPolicy.Choose(primary,secondary,tasks,0)==null,"denoising replaced "+primary);
                    Check(NoiseReviewPipeline.Run(primary,new short[800],tasks,0,pcm=>"",
                        pcm=>new List<string>{secondary}).Match==null,"alternatives replaced "+primary);
                }
            });
            Test("alternative consensus cannot override the primary window role", delegate {
                var tasks=new List<WatchTask>{Target};
                foreach (var text in new[]{"请到A38号取餐窗口","请到A38号自助取号窗口","请到A38号报到窗口","请到A38号去餐窗口"}) {
                    Check(Match(text)==null,text);
                    var result=NoiseReviewPipeline.Run(text,new short[800],tasks,0,pcm=>"",
                        pcm=>new List<string>{"请A38号顾客取餐"});
                    Check(result.Match==null,"secondary review revived "+text);
                }
            });
            Test("counter names are places even when they start with a service action", delegate {
                var tasks=new List<WatchTask>{Target};
                const string call="请A38号顾客取餐";
                foreach (string text in new[]{"请到A38号取餐窗口","前往艾三十八号取药窗口","A38号取件柜",
                    "请去A38号办理窗口","请至A38号取餐口","请到A38号 缴费 柜台","请到 A38 号，办理窗口",
                    "请到 A38 号，窗口办理","请到 A38 号办理","请到A38号领取餐品","请到A38号抽血窗口",
                    "请A38号取餐窗","请爱三十八号取餐窗口","到A38号号窗口",
                    "请到 A38 号 取 餐 窗 口","请到A38号人工服务窗口","请A38号聚餐窗口","A38号咨询柜台"}) {
                    Check(Match(text)==null,"window matched: "+text);
                    Check(NoiseReviewPolicy.Choose(text,call,tasks,0)==null,"denoising overrode a window: "+text);
                    Check(DialectReviewPolicy.Choose(text,call,tasks,0)==null,"dialect overrode a window: "+text);
                    Check(NoiseReviewPolicy.Choose("没听清",text,tasks,0)==null,"window as second reading: "+text);
                }
            });
            Test("the watched number only labels the counter, not a similar customer's ticket",delegate {
                var tasks=new List<WatchTask>{Target};
                foreach (string text in new[]{"请 A28 号顾客到 A38 号办理","请 38 号顾客到 A38 号柜台"}) {
                    Check(Match(text)==null,"a near number became a customer: "+text);
                    Check(DialectReviewPolicy.Choose(text,"请A38号顾客取餐",tasks,0)==null,"counter restored by dialect");
                }
                foreach (string text in new[]{"请A38号顾客到窗口取餐","请A38号请到窗口取餐","请A38号顾客去柜台办理"})
                    Check(Match(text)!=null && Match(text).Level==MatchLevel.HIGH_CONFIDENCE,"customer missed: "+text);
            });
            Test("turn taking is not a direction to a counter",delegate {
                var task=new WatchTask{Id="38",Keyword="38",Category=TaskCategory.QUEUE_NUMBER};
                foreach (string text in new[]{"轮到38号顾客取餐","现在轮到三十八号顾客","轮到 38 号 顾客取餐","轮到 38 号，顾客取餐"}) {
                    var match=QueueNumberMatcher.MatchNumber(text,task);
                    Check(match!=null && match.Level==MatchLevel.HIGH_CONFIDENCE,text);
                    Check(QueueNumberMatcher.HasClosedTargetBoundary(text,task),"missing customer boundary: "+text);
                }
                foreach (string text in new[]{"请到38号窗口","轮到38号窗口","请到38号餐台"})
                    Check(QueueNumberMatcher.MatchNumber(text,task)==null,text);
            });
            Test("the location of one number cannot displace the customer being called", delegate {
                const string both="请 B28 号顾客到 A38 号办理";
                var caller=new WatchTask{Id="b28",Keyword="B28",Category=TaskCategory.QUEUE_NUMBER};
                Check(Match(both)==null,"counter accepted as customer");
                Check(QueueNumberMatcher.MatchNumber(both,caller).Level==MatchLevel.HIGH_CONFIDENCE,"lost B28");
                Check(Match("请到 A38 号").Level==MatchLevel.FUZZY_SUSPECT,"direction alone should require review");
                foreach (string text in new[]{"请A38号取餐","轮到A38号取药","请A38号顾客到A38号取餐窗口"}) {
                    Check(Match(text).Level==MatchLevel.HIGH_CONFIDENCE,text);
                    Check(!QueueNumberMatcher.HasConflictingIdentifier(text,Target),"valid caller blocked: "+text);
                }
            });
            Test("live queue waits for the role before a cue or a timed completion", delegate {
                foreach (string lead in new[]{"请到","请"}) {
                    var tracker=new SpeechEventTracker(strictQueue:true);
                    long end=16000;
                    foreach (string tail in new[]{"号","号取餐","号取餐窗","号取餐窗口"}) {
                        string text=lead+"A38"+tail;
                        tracker.ReconcilePrimaryText(text,false);
                        var match=Match(text);
                        if(match!=null)tracker.Offer(match,end);
                        Check(tracker.PollInstantWake(end).Count==0,"early cue: "+text);
                        end+=48000;
                        Check(tracker.Advance(end,false,false).Count==0,"timed window alert: "+text);
                    }
                    Check(tracker.Advance(end+800,false,true).Count==0 && !tracker.TakeUtteranceNotificationState(),"stale window event");
                    tracker.Offer(Match("请A38号顾客取餐"),end+1600);
                    Check(tracker.PollInstantWake(end+1600).Count==1,"explicit customer lost early wake");
                }
            });
            Test("live queue releases the final call after VAD hangover and discards abandoned partials", delegate {
                var tracker=new SpeechEventTracker(strictQueue:true);
                var gate=new TwoStageVadGate();
                var frame=new short[800];
                frame[0]=16000;
                bool spike;
                Check(gate.Evaluate(frame,800,1000,out spike),"gate did not open");
                frame[0]=0;
                tracker.Offer(Match("请A38号取餐"),16000);
                int count=0;
                for(long end=16800;end<=36800;end+=800) {
                    bool final=!gate.Evaluate(frame,800,end/16,out spike);
                    if(final)tracker.ReconcilePrimaryText("请A38号取餐",true);
                    var done=tracker.Advance(end,gate.IsEnergetic,final);
                    if(done.Count>0)Check(final && done[0].Match.Level==MatchLevel.HIGH_CONFIDENCE,"premature VAD release");
                    count+=done.Count;
                }
                Check(count==1 && tracker.PeekPendingKeyword()=="","final call stuck or duplicated");
                tracker.Reset();
                tracker.Offer(Match("请A38号"),16000);
                tracker.ReconcilePrimaryText("",true);
                Check(tracker.Advance(20000,false,true).Count==0 && tracker.PeekPendingKeyword()=="","blank final retained a call");
                tracker.Offer(Match("请A38号"),32000);
                Check(tracker.Advance(32000+CircularAudioBuffer.CapacitySamples,false,false).Count==0 &&
                    tracker.PeekPendingKeyword()=="","abandoned partial emitted or retained");
            });
            Test("live queue role check leaves train and gate boundaries alone",delegate {
                foreach (string keyword in new[]{"12B检票口","G7012"}) {
                    var task=new WatchTask{Id=keyword,Keyword=keyword,Category=TaskCategory.STATION_GATE};
                    var tracker=new SpeechEventTracker(strictQueue:true);
                    string text=keyword=="G7012"?"G7012号列车":"请到12B检票口";
                    tracker.Offer(QueueNumberMatcher.MatchNumber(text,task),16000);
                    Check(tracker.PollInstantWake(16000).Count==1,"station cue lost: "+keyword);
                    Check(tracker.Advance(32000,false,false).Count==1,"station completion delayed: "+keyword);
                }
            });
            Test("measurements and discount numbers are not queue identifiers", delegate {
                string[,] cases = {
                    {"26", "今天气温二十六度"}, {"18", "室温十八摄氏度"},
                    {"82", "这件衣服现在打八二折"}, {"82", "这件衣服现在打八二着"},
                    {"60", "音量为六十分贝"}, {"500", "请加五百毫升水"},
                    {"50", "完成百分之五十"}, {"20", "用二十瓦充电器"},
                    {"82", "这件衣服现在的八二着"}, {"75", "商品优惠七五着"},
                    {"9", "请到九号贪财领取餐具"}
                };
                for (int i=0;i<cases.GetLength(0);i++) {
                    var task = new WatchTask { Id="metric_"+i, Keyword=cases[i,0], Category=TaskCategory.QUEUE_NUMBER };
                    Check(QueueNumberMatcher.MatchNumber(cases[i,1], task) == null, "measurement matched: " + cases[i,1]);
                    Check(QueueNumberMatcher.MatchNumber("请"+cases[i,0]+"号顾客取餐", task).Level == MatchLevel.HIGH_CONFIDENCE, "real queue call lost");
                }
            });
            Test("front-end unity gain preserves ordinary speech waveform", delegate {
                var booster = new FarFieldAudioBooster();
                var pcm = new short[800];
                for (int i=0;i<pcm.Length;i++) pcm[i]=(short)Math.Round(20000*Math.Sin(2*Math.PI*520*i/16000));
                var original = (short[])pcm.Clone();
                Check(booster.ProcessInPlace(pcm,pcm.Length)==1f, "loud speech unnecessarily gained");
                for (int i=0;i<pcm.Length;i++) Check(pcm[i]==original[i], "unity-gain waveform changed at "+i);
            });
            Test("front-end headroom limiting preserves weak peaks and bounds overload", delegate {
                var output = FarFieldAudioBooster.BoostWindow(new short[]{1000,-1000,0,32767,-32768},8.5f);
                Check(output[0]==8500 && output[1]==-8500 && output[2]==0, "weak linear PCM distorted");
                Check(output[3]>28000 && output[4]<-28000, "limiter destroyed peak polarity");
            });
            Test("retracted tentative matches do not suppress endpoint review", delegate {
                var tracker = new SpeechEventTracker();
                tracker.Offer(Match("请A38"),16000);
                tracker.ReconcilePrimaryText("请A380号",true);
                Check(tracker.Advance(24000,false,true).Count==0,"retraction failed");
                Check(!tracker.TakeUtteranceNotificationState(),"tentative offer suppressed review");
                tracker.Offer(Match("请A38号"),32000);
                Check(tracker.PollInstantWake(32000).Count==1,"bounded cue missing");
                tracker.ReconcilePrimaryText("请A380号",true);
                Check(tracker.Advance(40000,false,true).Count==0,"retraction failed after cue");
                Check(tracker.TakeUtteranceNotificationState(),"already emitted cue was forgotten");
                Check(!tracker.TakeUtteranceNotificationState(),"notification leaked into the next utterance");
                tracker.Offer(Match("请A38号"),50000);
                tracker.Advance(56000,false,true);
                Check(tracker.TakeUtteranceNotificationState(),"completed alert did not suppress duplicate review");
                tracker.Reset();Check(!tracker.TakeUtteranceNotificationState(),"capture reset kept old notification");
            });
            Test("dialect phonology and sandwiched homophone guards", delegate {
                var t208 = new WatchTask { Id = "d208", Keyword = "208", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请二林八号顾客到前台拿餐", new List<WatchTask> { t208 }).Level == MatchLevel.HIGH_CONFIDENCE, "208 dialect call missed");
                Check(PinyinFuzzyMatcher.MatchBest("请林先生到前台", new List<WatchTask> { new WatchTask { Id="d0", Keyword="0", Category=TaskCategory.QUEUE_NUMBER } }) == null, "surname Lin leaked into 0");
                var f12 = new WatchTask { Id = "f12", Keyword = "F12", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请艾胡十二号顾客到前台取茶", new List<WatchTask> { f12 }).Level == MatchLevel.HIGH_CONFIDENCE, "F12 hu/fu dialect missed");
                var st = new WatchTask { Id = "st_hf", Keyword = "湖州站", Category = TaskCategory.STATION_GATE };
                Check(PinyinFuzzyMatcher.MatchBest("请到福州站检票口候车", new List<WatchTask> { st }).Confidence >= 0.90f, "hu/fu station tolerance missed");
                var stJu = new WatchTask { Id = "st_ju", Keyword = "橘子洲站", Category = TaskCategory.STATION_GATE };
                Check(PinyinFuzzyMatcher.MatchBest("前方到达吉子洲站", new List<WatchTask> { stJu }).Confidence >= 0.90f, "rounded vowel tolerance missed");
                var nmRl = new WatchTask { Id = "nm_rl", Keyword = "陈露", Category = TaskCategory.PERSONAL_NAME };
                Check(PinyinFuzzyMatcher.MatchBest("请陈如到导诊台", new List<WatchTask> { nmRl }) != null, "r/l dialect name missed");
                Check(PinyinFuzzyMatcher.MatchBest("请二洞八号患者取药", new List<WatchTask> { t208 }).Level == MatchLevel.HIGH_CONFIDENCE, "dong->0 clinic tail missed");
                var t378 = new WatchTask { Id = "d378", Keyword = "378", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请三拐八号顾客攞餐", new List<WatchTask> { t378 }).Level == MatchLevel.HIGH_CONFIDENCE, "guai->7 cantonese tail missed");
                Check(PinyinFuzzyMatcher.MatchBest("前方山洞拐弯请减速", new List<WatchTask> { new WatchTask { Id="n0", Keyword="0", Category=TaskCategory.QUEUE_NUMBER }, new WatchTask { Id="n7", Keyword="7", Category=TaskCategory.QUEUE_NUMBER } }) == null, "dong/guai leaked everyday speech");
                var cands = HotwordSemanticParser.Parse("取药号：A108 抽血号：208");
                Check(cands.Exists(c => c.Keyword == "A108") && cands.Exists(c => c.Keyword == "208"), "clinic OCR labels missed");
                // v2.6.0 新增语境排号分词修复与安全边界守卫
                var b58 = new WatchTask { Id = "b58", Keyword = "B58", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请比武十八号顾客到前台取餐", new List<WatchTask> { b58 }).Level == MatchLevel.HIGH_CONFIDENCE, "B58 bi-wu homophone missed");
                var k83 = new WatchTask { Id = "k83", Keyword = "K83", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请凯把十三号顾客到前台聚餐", new List<WatchTask> { k83 }).Level == MatchLevel.HIGH_CONFIDENCE, "K83 letter+ba homophone missed");
                var a56 = new WatchTask { Id = "a56", Keyword = "A56", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请爱务实十六号顾客到前采取餐", new List<WatchTask> { a56 }).Level == MatchLevel.HIGH_CONFIDENCE, "A56 wu-shi homophone missed");
                var c312 = new WatchTask { Id = "c312", Keyword = "C312", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请西三百亿十二号顾客到前台取餐", new List<WatchTask> { c312 }).Level == MatchLevel.HIGH_CONFIDENCE, "C312 bai-yi homophone missed");
                var e47 = new WatchTask { Id = "e47", Keyword = "E47", Category = TaskCategory.QUEUE_NUMBER };
                Check(PinyinFuzzyMatcher.MatchBest("请一四十七号顾客到前台聚餐", new List<WatchTask> { e47 }).Level == MatchLevel.HIGH_CONFIDENCE, "E47 yi+tens homophone missed");
                var mu = new WatchTask { Id = "mu", Keyword = "MU5101", Category = TaskCategory.STATION_GATE };
                var muReview = DialectReviewPolicy.Choose("乘坐爱慕油五一零一次航班的旅客请登机", "乘坐爱优五幺零幺次航班的旅客请登机", new List<WatchTask> { mu }, 0);
                Check(muReview != null && muReview.Level == MatchLevel.FUZZY_SUSPECT, "MU5101 partial two-letter prefix must route to FUZZY_SUSPECT");
                Check(PinyinFuzzyMatcher.MatchBest("请把五个餐盘端走", new List<WatchTask> { new WatchTask { Id = "n85", Keyword = "85", Category = TaskCategory.QUEUE_NUMBER } }) == null, "casual 把五 leaked");
            });
            Test("DialectReviewPolicy safety boundaries and distinct targets", delegate {
                var a38 = Target;
                var b24 = new WatchTask { Id = "b24", Keyword = "B24", Category = TaskCategory.QUEUE_NUMBER };
                var single = DialectReviewPolicy.Choose("听不清", "请A38号顾客取餐", new List<WatchTask> { a38 }, 0);
                Check(single != null && single.Level == MatchLevel.FUZZY_SUSPECT && single.Confidence < a38.HighThreshold, "dialect result must stay FUZZY_SUSPECT");
                Check(DialectReviewPolicy.Choose("请B38号", "请A38号取餐", new List<WatchTask> { a38 }, 0) == null, "primary conflict leaked");
                Check(DialectReviewPolicy.Choose("听不清", "请到38号窗口", new List<WatchTask> { a38 }, 0) == null, "destination leaked");
                var both = new List<WatchTask> { a38, b24 };
                var second = DialectReviewPolicy.Choose("请A38号取餐", "请A38号和B24号顾客取餐", both, 0, new HashSet<string> { a38.Id });
                Check(second != null && second.Task.Id == b24.Id, "second explicit target lost");
                var b38 = new WatchTask { Id = "b38", Keyword = "B38", Category = TaskCategory.QUEUE_NUMBER };
                Check(DialectReviewPolicy.Choose("请A38号取餐", "三十八号顾客取餐", new List<WatchTask> { a38, b38 }, 0, new HashSet<string> { a38.Id }) == null, "excluding notified disambiguated bare number");
            });
            Test("BoundedReviewQueue and silence trimming cap window", delegate {
                int discarded = 0;
                var q = new BoundedReviewQueue<int>(1, delegate { discarded++; });
                var s = q.Offer(1);
                Check(s != null && s.First == 1, "first offer did not start");
                Check(q.Offer(2) == null && q.Offer(3) == null && discarded == 1, "capacity eviction failed");
                Check(q.Next(s.Token) == 3 && q.Next(s.Token) == 0, "queue order wrong");
                var allZero = new short[16000];
                Check(DialectSpeechEngine.TrimSilenceAndCapWindow(allZero).Length == 0, "silence not trimmed");
                var longSignal = new short[240000];
                for (int i = 0; i < longSignal.Length; i++) longSignal[i] = 1200;
                Check(DialectSpeechEngine.TrimSilenceAndCapWindow(longSignal).Length == 160000, "window not capped at 10s");
            });
            if (Array.IndexOf(args, "--speech") >= 0) Test("Dolphin offline dialect model actual inference", delegate {
                string modelDir = Path.Combine(root, "app", "src", "main", "assets", "dolphin-dialect");
                string depsDir = Path.Combine(root, "desktop", "dependencies");
                string wavPath = Path.Combine(root, "app", "src", "main", "assets", "demo_clips", "control_a38.wav");
                using (var dialect = new DialectSpeechEngine()) {
                    dialect.Initialize(depsDir, modelDir);
                    Check(dialect.IsReady, "Dolphin engine not ready");
                    short[] pcm = MainForm.LoadWav(wavPath);
                    Check(pcm != null && pcm.Length > 0, "sample wav missing");
                    string text = dialect.Transcribe(pcm);
                    Check(!string.IsNullOrWhiteSpace(text), "Dolphin returned empty text for control_a38.wav");
                    Console.WriteLine("  Dolphin decoded control_a38.wav -> " + text);

                    // 测试新增方言同音合成样本与真实四川话公开语料片段 (仅测试读取)
                    string teaWav = Path.Combine(root, "app", "src", "main", "assets", "demo_clips", "dialect_f12_tea.wav");
                    string teaText = dialect.Transcribe(MainForm.LoadWav(teaWav));
                    Check(!string.IsNullOrWhiteSpace(teaText), "Dolphin returned empty text for dialect_f12_tea.wav");
                    Console.WriteLine("  Dolphin decoded dialect_f12_tea.wav -> " + teaText);

                    string chuanWav = Path.Combine(root, "app", "src", "debug", "assets", "dialect_test", "011.wav");
                    if (File.Exists(chuanWav)) {
                        string chuanText = dialect.Transcribe(MainForm.LoadWav(chuanWav));
                        Check(!string.IsNullOrWhiteSpace(chuanText), "Dolphin returned empty text for Chuan 011.wav");
                        var chuanTask = new WatchTask { Id = "chuan", Keyword = "坐飞机的时候", Category = TaskCategory.CUSTOM };
                        var chuanReview = DialectReviewPolicy.Choose("听不清", chuanText, new List<WatchTask> { chuanTask }, 0);
                        Check(chuanReview != null && chuanReview.Level == MatchLevel.FUZZY_SUSPECT, "Chuan dialect review policy did not produce FUZZY_SUSPECT");
                        Console.WriteLine("  Dolphin decoded Chuan 011.wav -> " + chuanText);
                    }
                }
            });
            Console.WriteLine("RESULT tests="+_tests+" failures="+Failures.Count);
            return Failures.Count==0?0:1;
        }
    }
}
