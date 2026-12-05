using System;
using System.Collections.Generic;
using System.Text;
using System.Text.RegularExpressions;

namespace EchoGuardDesktop
{
    // Changes are scoped to their nearest journey/point identifier and require confirmation.
    public static class BroadcastChangeDetector
    {
        public sealed class ChangeSuggestion { public string Keyword; public TaskCategory Category; public string Reason; }
        sealed class Candidate { public int Cue, End; public string Keyword; public TaskCategory Category; }
        const string Cue = "(?:变更至|变更为|变更到|变更去|改到|改道|改为|改至|调整至|调整为|调整到|调整去|换到|换至|换去|改在|请改去)";
        const string Token = "[A-Za-z0-9零〇幺一二两三四五六七八九十百千万诶爱艾啊唉比币必毕闭壁西希溪吸弟帝蒂笛伊衣医弗吉及机基杰捷尺凯开尔姆恩嗯欧屁批披丘秋阿斯踢梯优悠维薇达不布溜克歪贼]{1,40}";
        static readonly Regex ChangeCue = new Regex(Cue);
        static readonly Regex ExplicitTarget = new Regex(Cue + @"[\s:：]*(" + Token + @")\s*(检票口|登机口|诊室|窗口|柜台)");
        static readonly Regex PrefixGateTarget = new Regex(@"(?:检票口|登机口|诊室|窗口|柜台)\s*(?:已|临时|将)?\s*" + Cue + @"[\s:：]*(" + Token + ")");
        static readonly Regex BareTarget = new Regex(Cue + @"[\s:：]*(" + Token + ")");
        static readonly Regex Tokens = new Regex(Token);
        static readonly Regex Identifier = new Regex(@"^[A-Z]{0,2}[0-9]{1,5}[A-Z]?$");
        static readonly Regex Journey = new Regex(@"^[A-Z]{1,2}[0-9]{1,5}$");
        static readonly Regex PlaceAfter = new Regex(@"^(?:号)?\s*(检票口|登机口|诊室|窗口|柜台)");
        static readonly Regex PlaceBefore = new Regex(@"(检票口|登机口|诊室|窗口|柜台)(?:从|由|原为|原|是|为)?\s*$");
        static readonly Regex NegativeBefore = new Regex(@"(?:没有|并未|尚未|未曾|不会|不要|无需|无须|不再|并非|不是|不|未|取消|撤销|停止|暂停|切勿|请勿)(?:将|把|临时|再次|实际|发生|进行|任何|计划|已|已经|此次|本次|原|检票口|登机口|诊室|窗口|柜台|的|\s){0,8}$");
        static readonly Regex RumorPrefix = new Regex(@"(?:网传|谣传|误传|传言|传闻|所谓)");
        static readonly Regex NegativeAfter = new Regex(@"^\s*[，,：:\s]*(?:的)?(?:消息|通知|说法|信息|传言|传闻|广播|情况|一事|调整|变更)?(?:均|纯属|实属|系|是|为|有|并|属|并不|均不)?(?:不属实|失实|不实|非属实|虚假|假消息|假的|谣言|误传|误报|口误|有误|错误|弄错|搞错|作废|无效|不算数|已取消|已撤销|不成立|不准确)");
        static readonly Regex RetractAfter = new Regex(@"^[，,\s]*(?:请勿相信|切勿轻信|切勿相信|请勿理会|请以原|仍到原|仍在原|维持原|维持不变|保持不变)");
        const string SentenceBreaks = "。！？!?；;\r\n";
        static readonly Regex ExcludedUnit = new Regex(@"^(?:点|时|分|秒|日|月|年|元|块|人|次|趟|车厢|排|座|楼|层)");
        static readonly string[] Places = {"检票口","登机口","诊室","窗口","柜台"};
        static readonly string[,] SpokenLetters = {
            {"艾克斯","X"},{"爱克斯","X"},{"艾弗","F"},{"爱弗","F"},{"艾福","F"},{"爱福","F"},
            {"艾斯","S"},{"爱斯","S"},{"艾尔","L"},{"爱尔","L"},{"艾姆","M"},{"爱姆","M"},
            {"达不溜","W"},{"达布溜","W"},{"艾尺","H"},{"爱尺","H"},{"阿尔","R"},{"阿儿","R"},{"爱伊","I"},
            {"诶","A"},{"爱","A"},{"艾","A"},{"啊","A"},{"唉","A"},
            {"比","B"},{"币","B"},{"必","B"},{"毕","B"},{"闭","B"},{"壁","B"},
            {"西","C"},{"希","C"},{"溪","C"},{"吸","C"},
            {"弟","D"},{"帝","D"},{"蒂","D"},{"笛","D"},
            {"伊","E"},{"衣","E"},{"医","E"},
            {"吉","G"},{"及","G"},{"机","G"},{"基","G"},
            {"杰","J"},{"捷","J"},
            {"凯","K"},{"开","K"},
            {"恩","N"},{"嗯","N"},
            {"欧","O"},
            {"屁","P"},{"批","P"},{"披","P"},
            {"丘","Q"},{"秋","Q"},
            {"踢","T"},{"梯","T"},
            {"优","U"},{"悠","U"},
            {"维","V"},{"薇","V"},
            {"歪","Y"},{"贼","Z"}
        };

        public static ChangeSuggestion Detect(string text, WatchTask task, IList<WatchTask> existing, long nowMs)
        {
            if (task == null || !task.IsActive || task.IsExpired(nowMs) || string.IsNullOrWhiteSpace(text)) return null;
            string normalizedText = QueueNumberMatcher.NormalizeContextualHomophones(text);
            string targetPlace = null;
            string kw = (task.Keyword ?? "").Trim();
            foreach (string p in Places) if (kw.EndsWith(p, StringComparison.Ordinal)) { targetPlace = p; break; }
            var candidates = Candidates(normalizedText, targetPlace);
            candidates.Sort(delegate(Candidate a,Candidate b){return b.Cue.CompareTo(a.Cue);});
            foreach (var c in candidates) {
                if (IsNegated(normalizedText,c) || !BelongsToTask(normalizedText,c.Cue,task)) continue;
                string clean = Regex.Replace(c.Keyword,@"\s+","");
                if (string.Equals(clean,Regex.Replace(task.Keyword??"",@"\s+",""),StringComparison.OrdinalIgnoreCase)) continue;
                bool duplicate = false;
                if (existing != null) foreach (var t in existing)
                    if (t.IsActive && !t.IsExpired(nowMs) && string.Equals(Regex.Replace(t.Keyword??"",@"\s+",""),clean,StringComparison.OrdinalIgnoreCase)) duplicate=true;
                if (duplicate) continue;
                return new ChangeSuggestion {Keyword=c.Keyword,Category=c.Category,Reason="检测到当前任务的广播变更，请核对后确认监听 "+c.Keyword};
            }
            return null;
        }

        static List<Candidate> Candidates(string text, string targetPlace)
        {
            var output = new List<Candidate>();
            var seen = new HashSet<int>();
            for(int variant=0;variant<2;variant++) foreach(Match m in (variant==0?ExplicitTarget:PrefixGateTarget).Matches(text)) {
                if (variant == 1 && ExcludedUnit.IsMatch(text.Substring(m.Index + m.Length).TrimStart())) continue;
                string code=NormalizeSpokenToken(m.Groups[1].Value);
                if(code==null || !Identifier.IsMatch(code))continue;
                string place=variant==0?m.Groups[2].Value:null;
                if(place==null)foreach(string p in Places)if(m.Value.StartsWith(p,StringComparison.Ordinal)){place=p;break;}
                Match cue=ChangeCue.Match(m.Value);
                if(place==null || !cue.Success || !seen.Add(m.Index+cue.Index))continue;
                output.Add(new Candidate {Cue=m.Index+cue.Index,End=m.Index+m.Length,Keyword=code+place,
                    Category=place=="检票口"||place=="登机口"?TaskCategory.STATION_GATE:TaskCategory.CUSTOM});
            }
            if (targetPlace != null) foreach (Match m in BareTarget.Matches(text)) {
                if (ExcludedUnit.IsMatch(text.Substring(m.Index + m.Length).TrimStart())) continue;
                string code = NormalizeSpokenToken(m.Groups[1].Value);
                if (code == null || !Identifier.IsMatch(code)) continue;
                Match cue = ChangeCue.Match(m.Value);
                if (!cue.Success || !seen.Add(m.Index + cue.Index)) continue;
                output.Add(new Candidate { Cue = m.Index + cue.Index, End = m.Index + m.Length, Keyword = code + targetPlace,
                    Category = targetPlace == "检票口" || targetPlace == "登机口" ? TaskCategory.STATION_GATE : TaskCategory.CUSTOM });
            }
            return output;
        }

        static bool IsNegated(string text,Candidate c)
        {
            int clauseStart = Math.Max(0, c.Cue - 64);
            for (int i = c.Cue - 1; i >= clauseStart; i--) if (SentenceBreaks.IndexOf(text[i]) >= 0) { clauseStart = i + 1; break; }
            string beforeClause = text.Substring(clauseStart, c.Cue - clauseStart);
            string beforeShort = text.Substring(Math.Max(0, c.Cue - 32), Math.Min(32, c.Cue));
            int maxEnd = Math.Min(text.Length, c.End + 48);
            int clauseEnd = maxEnd;
            for (int i = c.End; i < maxEnd; i++) if (SentenceBreaks.IndexOf(text[i]) >= 0) { clauseEnd = i; break; }
            string afterClause = text.Substring(c.End, clauseEnd - c.End);
            return NegativeBefore.IsMatch(beforeShort) || RumorPrefix.IsMatch(beforeClause) ||
                NegativeAfter.IsMatch(afterClause) || RetractAfter.IsMatch(afterClause);
        }

        static bool BelongsToTask(string text,int cue,WatchTask task)
        {
            int start=Math.Max(0,cue-240);
            for(int i=cue-1;i>=start;i--)if(SentenceBreaks.IndexOf(text[i])>=0){start=i+1;break;}
            string context=text.Substring(start,cue-start), targetPlace=null;
            string targetCode=(task.Keyword??"").Trim();
            foreach(string p in Places)if(targetCode.EndsWith(p,StringComparison.Ordinal)){targetPlace=p;targetCode=targetCode.Substring(0,targetCode.Length-p.Length);break;}
            if(targetCode.EndsWith("号",StringComparison.Ordinal))targetCode=targetCode.Substring(0,targetCode.Length-1);
            targetCode=targetCode.Replace(" ","").ToUpperInvariant();
            if(!Identifier.IsMatch(targetCode)) {
                if(context.Replace(" ","").IndexOf((task.Keyword??"").Replace(" ",""),StringComparison.Ordinal)<0)return false;
                foreach(Match token in Tokens.Matches(context)){string code=NormalizeSpokenToken(token.Value);if(code!=null && Journey.IsMatch(code))return false;}
                return true;
            }
            string owner=null, bareOwner=null;
            foreach(Match token in Tokens.Matches(context)) {
                string code=NormalizeSpokenToken(token.Value);
                if(code==null || !Identifier.IsMatch(code))continue;
                string after=context.Substring(token.Index+token.Length).TrimStart(), before=context.Substring(0,token.Index);
                Match pa=PlaceAfter.Match(after), pb=PlaceBefore.Match(before);
                string place=pa.Success?pa.Groups[1].Value:pb.Success?pb.Groups[1].Value:null;
                if (targetPlace != null && place == targetPlace) owner = code;
                else if (targetPlace != null && place == null && !Journey.IsMatch(code)) bareOwner = code;
                else if (targetPlace == null && task.Category == TaskCategory.STATION_GATE && Journey.IsMatch(targetCode)) { if (place == null && Journey.IsMatch(code)) owner = code; }
                else if (targetPlace == null && place == null) owner = code;
            }
            string effectiveOwner = owner ?? bareOwner;
            var match=effectiveOwner==null?null:QueueNumberMatcher.MatchNumber(effectiveOwner,task);
            return match!=null && match.Confidence>=.99f;
        }

        static string NormalizeSpokenToken(string raw)
        {
            string rest=(raw??"").Trim();
            if(rest.Length==0)return null;
            if(Regex.IsMatch(rest,@"^[A-Za-z0-9]{1,8}$"))return rest.ToUpperInvariant();
            var prefix=new StringBuilder();string suffix="";
            while(rest.Length>0) {
                if(rest[0]<128 && char.IsLetter(rest[0])){prefix.Append(char.ToUpperInvariant(rest[0]));rest=rest.Substring(1);continue;}
                bool hit=false;
                for(int i=0;i<SpokenLetters.GetLength(0);i++)if(rest.StartsWith(SpokenLetters[i,0],StringComparison.Ordinal)){prefix.Append(SpokenLetters[i,1]);rest=rest.Substring(SpokenLetters[i,0].Length);hit=true;break;}
                if(!hit)break;
            }
            while(rest.Length>0) {
                if(rest[rest.Length-1]<128 && char.IsLetter(rest[rest.Length-1])){suffix=char.ToUpperInvariant(rest[rest.Length-1])+suffix;rest=rest.Substring(0,rest.Length-1);continue;}
                bool hit=false;
                for(int i=0;i<SpokenLetters.GetLength(0);i++)if(rest.EndsWith(SpokenLetters[i,0],StringComparison.Ordinal)){suffix=SpokenLetters[i,1]+suffix;rest=rest.Substring(0,rest.Length-SpokenLetters[i,0].Length);hit=true;break;}
                if(!hit)break;
            }
            string digits=QueueNumberMatcher.ParseChineseNumber(rest);
            return digits==null?null:prefix+digits+suffix;
        }
    }
}
