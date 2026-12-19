"""Digital input controls only. No microphone, room recording, playback or sound device."""
from pathlib import Path
from array import array
import argparse
from hashlib import sha256
import json
import math
import random
import sys
import wave
from nearfield import CLIPS, LABELS, SAMPLES, check, read
from report import indexed
from score import evaluate, replay

LEVELS = ('file','padded','lower','floor','weak')
SEED = 19038
RATE = 16000


def max_rms(pcm):
    return max(math.sqrt(sum(x*x for x in pcm[i:i+1600])/len(pcm[i:i+1600]))
               for i in range(0,len(pcm),1600))


def stimulus(clip,stage):
    check(sys.byteorder=='little','Expected a little-endian PCM host')
    with wave.open(str(SAMPLES/(clip+'.wav')),'rb') as w:
        check(w.getparams()[:3]==(1,2,RATE), 'Invalid source')
        original=array('h',w.readframes(w.getnframes()))
    if stage=='file':
        return original
    # Exact block alignment for the power comparison. Room acoustics are intentionally absent.
    padded=array('h',[0])*(7*RATE)
    start=RATE*9//10
    padded[start:start+len(original)]=original
    check(len(padded)==7*RATE, 'Clip too long')
    if stage=='padded':
        return padded
    factor=32768*10**((-50 if stage=='weak' else -38)/20)/max_rms(padded)
    # Quantize first, then add the same deterministic, independent digital floor.
    lower=array('h',(round(x*factor) for x in padded))
    if stage=='lower':
        return lower
    noise=random.Random(SEED)
    amp=math.sqrt(3)*32768*10**(-65/20)
    return array('h',(x+round((noise.random()*2-1)*amp) for x in lower))


def build(folder):
    folder.mkdir(parents=True,exist_ok=False)
    rows=[]
    for stage in LEVELS:
        for clip in CLIPS:
            key=stage+'_'+clip
            name=key+'.wav'
            pcm=stimulus(clip,stage)
            with wave.open(str(folder/name),'wb') as wav:
                wav.setparams((1,2,RATE,0,'NONE','not compressed'))
                wav.writeframes(pcm.tobytes())
            rows.append(dict(id=key,base=clip,scene=stage,target='A38',
                             kind='positive' if clip in LABELS else 'negative',
                             samples=len(pcm),audioFile=name,
                             audioSha256=sha256((folder/name).read_bytes()).hexdigest()))
    (folder/'probe.json').write_text(json.dumps(dict(cases=rows),indent=2)+'\n',encoding='utf8')


def calculate(manifest,observations,destination):
    cases=read(manifest)['cases']
    data=read(observations)
    sources=indexed(data['rows'])
    check(list(indexed(cases))==list(sources)==[k+'_'+clip for k in LEVELS for clip in CLIPS], 'Order')
    proc=replay.kotlin()
    out=[]
    try:
        check(proc.stdout.readline().strip().split('\t')==data['vocabulary'], 'Vocabulary')
        for c in cases:
            source=sources[c['id']]
            check(source['sha256']==c['audioSha256'] and source['samples']==c['samples'], 'Sample mismatch')
            result=evaluate(proc,source,'A38',delivery=True)['guard']
            print(c['id'],result['result'],result['path'],source['main'],source['dialect'])
            out.append(dict(id=c['id'],**result))
    finally:
        proc.stdin.close()
        proc.wait()
    destination.write_text(json.dumps(out,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest='mode',required=True)
    gen=sub.add_parser('build')
    gen.add_argument('folder',type=Path)
    calc=sub.add_parser('score')
    calc.add_argument('manifest',type=Path)
    calc.add_argument('observations',type=Path)
    calc.add_argument('output',type=Path)
    args=p.parse_args()
    if args.mode=='build':
        build(args.folder)
    else:
        calculate(args.manifest,args.observations,args.output)
