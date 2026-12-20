using System;
using System.Collections.Generic;

namespace EchoGuardDesktop
{
    public static class NoiseReviewFilter
    {
        const int N=512, Hop=256;
        static readonly double[] Window=CreateWindow();
        static double[] CreateWindow(){var w=new double[N];for(int i=0;i<N;i++)w[i]=.5*(1-Math.Cos(2*Math.PI*i/(N-1)));return w;}
        static double Load(short[] pcm,int frame,double[] real,double[] imag) {
            double energy=0;
            for(int n=0;n<N;n++) {int at=frame*Hop+n-N;real[n]=(at>=0 && at<pcm.Length?pcm[at]/32768.0:0)*Window[n];imag[n]=0;energy+=real[n]*real[n];}
            return energy/N;
        }
        public static short[] Process(short[] pcm) {
            if(pcm.Length<N)return (short[])pcm.Clone();
            int length=pcm.Length+N*2,frames=(length-N)/Hop+1;
            var real=new double[N];var imag=new double[N];var energies=new double[frames];var valid=new List<int>();
            for(int f=0;f<frames;f++){energies[f]=Load(pcm,f,real,imag);if(energies[f]>1e-12)valid.Add(f);}
            if(valid.Count<4)return (short[])pcm.Clone();
            valid.Sort(delegate(int a,int b){return energies[a].CompareTo(energies[b]);});
            int quiet=Math.Max(1,valid.Count/5);var noise=new double[N];
            for(int f=0;f<quiet;f++) {Load(pcm,valid[f],real,imag);SpectralVoiceEnhancer.Fft(real,imag,false);
                for(int k=0;k<N;k++)noise[k]+=Math.Sqrt(real[k]*real[k]+imag[k]*imag[k])/quiet;}
            var output=new double[length];var weights=new double[length];
            for(int f=0;f<frames;f++) {
                Load(pcm,f,real,imag);SpectralVoiceEnhancer.Fft(real,imag,false);
                for(int k=0;k<N;k++) {double power=real[k]*real[k]+imag[k]*imag[k];double gain=Math.Max(.12,1-.9*noise[k]*noise[k]/(power+1e-18));
                    if(Math.Min(k,N-k)*16000.0/N<100)gain*=.1;real[k]*=gain;imag[k]*=gain;}
                SpectralVoiceEnhancer.Fft(real,imag,true);
                for(int n=0;n<N;n++){int at=f*Hop+n;output[at]+=real[n]*Window[n];weights[at]+=Window[n]*Window[n];}
            }
            var result=new short[pcm.Length];
            for(int i=0;i<result.Length;i++){int at=i+N;double sample=weights[at]>.08?output[at]/weights[at]:pcm[i]/32768.0;
                result[i]=(short)Math.Max(-32768,Math.Min(32767,Math.Round(sample*32768)));}
            return result;
        }
    }
    public static class NoiseReviewPolicy
    {
        static PinyinFuzzyMatcher.MatchResult ExactCandidate(IList<string> texts,WatchTask task,bool strictQueue) {
            if(texts==null)return null;
            foreach(string text in texts) {
                var match=QueueNumberMatcher.MatchNumber(text??"",task);
                if(match!=null && match.Confidence>=.99f && QueueNumberMatcher.HasClosedTargetBoundary(text??"",task) &&
                    (!strictQueue || QueueNumberMatcher.AcceptsQueueReview("",text,task)))return match;
            }
            return null;
        }
        public static bool HasConsensusCandidate(IList<string> raw,IList<WatchTask> tasks,long now,bool strictQueue=true) {
            foreach(var task in tasks)
                if(task.IsActive && !task.IsExpired(now) && QueueNumberMatcher.CanHandle(task) && ExactCandidate(raw,task,strictQueue)!=null)return true;
            return false;
        }
        public static PinyinFuzzyMatcher.MatchResult ChooseConsensus(IList<string> raw,IList<string> filtered,IList<WatchTask> tasks,long now,bool strictQueue=true) {
            PinyinFuzzyMatcher.MatchResult selected=null;
            foreach(var task in tasks) {
                if(!task.IsActive || task.IsExpired(now) || !QueueNumberMatcher.CanHandle(task))continue;
                var match=ExactCandidate(raw,task,strictQueue);
                if(match==null || ExactCandidate(filtered,task,strictQueue)==null)continue;
                float score=Math.Min(.84f,task.HighThreshold-.01f);
                if(score<task.FuzzyThreshold)continue;
                if(selected!=null && selected.Task.Id!=task.Id)return null;
                selected=new PinyinFuzzyMatcher.MatchResult{Task=task,Confidence=score,Level=MatchLevel.FUZZY_SUSPECT,MatchedSnippet=match.MatchedSnippet};
            }
            return selected;
        }
        public static PinyinFuzzyMatcher.MatchResult Choose(string primary,string reviewed,IList<WatchTask> tasks,long now,bool strictQueue=true) {
            var candidates=new List<PinyinFuzzyMatcher.MatchResult>();
            foreach(var task in tasks) {
                if(!task.IsActive || task.IsExpired(now) || !QueueNumberMatcher.CanHandle(task))continue;
                if(QueueNumberMatcher.HasConflictingIdentifier(primary,task))continue;
                if(strictQueue && !QueueNumberMatcher.AcceptsQueueReview(primary,reviewed,task))continue;
                var found=QueueNumberMatcher.MatchNumber(reviewed,task);
                if(found==null || found.Confidence<.82f)continue;
                float score=Math.Min(.85f,Math.Min(task.HighThreshold-.01f,found.Confidence));
                if(score<task.FuzzyThreshold)continue;
                candidates.Add(new PinyinFuzzyMatcher.MatchResult{Task=task,Confidence=score,Level=MatchLevel.FUZZY_SUSPECT,MatchedSnippet=reviewed});
            }
            candidates.Sort(delegate(PinyinFuzzyMatcher.MatchResult a,PinyinFuzzyMatcher.MatchResult b){return b.Confidence.CompareTo(a.Confidence);});
            if(candidates.Count>1 && candidates[0].Confidence-candidates[1].Confidence<.01f)return null;
            return candidates.Count==0?null:candidates[0];
        }
    }
    public sealed class NoiseReviewResult {
        public PinyinFuzzyMatcher.MatchResult Match;
        public string ReviewedText="",Path="";
        public IList<string> RawAlternatives=new List<string>(),FilteredAlternatives=new List<string>();
    }
    public static class NoiseReviewPipeline {
        public static NoiseReviewResult Run(string primary,short[] raw,IList<WatchTask> tasks,long now,
            Func<short[],string> transcribe,Func<short[],IList<string>> alternatives,bool strictQueue=true) {
            short[] filtered=null;
            try {
                filtered=NoiseReviewFilter.Process(raw);
                var result=new NoiseReviewResult();
                result.ReviewedText=transcribe(filtered);
                result.Match=NoiseReviewPolicy.Choose(primary,result.ReviewedText,tasks,now,strictQueue);
                if(result.Match!=null){result.Path="denoise";return result;}
                result.RawAlternatives=alternatives(raw);
                if(!NoiseReviewPolicy.HasConsensusCandidate(result.RawAlternatives,tasks,now,strictQueue))return result;
                result.FilteredAlternatives=alternatives(filtered);
                result.Match=NoiseReviewPolicy.ChooseConsensus(result.RawAlternatives,result.FilteredAlternatives,tasks,now,strictQueue);
                if (result.Match!=null) {
                    var task=result.Match.Task;
                    if (QueueNumberMatcher.OnlyNamesPlace(primary,task) ||
                        (strictQueue && !QueueNumberMatcher.AcceptsQueueReview(primary,result.Match.MatchedSnippet,task,consensus:true)))
                        result.Match=null;
                }
                if(result.Match!=null){result.Path="consensus";result.ReviewedText=result.Match.MatchedSnippet;}
                return result;
            } finally {if(filtered!=null)Array.Clear(filtered,0,filtered.Length);}
        }
    }
}
