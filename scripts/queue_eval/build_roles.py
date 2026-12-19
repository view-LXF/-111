"""Synthesize a disjoint customer-versus-location challenge without loading any recognizer."""
import argparse
import json
from pathlib import Path
import subprocess
import wave
from array import array

from build_holdout import ROOT, read, sha, mix, require, LETTERS
from build_restaurant import HASH

PRESETS=(0,43,86,129)
CODES=('A65','B93','D61','D328','L72','M49','F313','K82','H325','A753','472','695')
PREFIX={**LETTERS,'M':'艾姆'}
PREVIOUS=('2026-12-12/phone-offline-113','queue-review/extra','queue-guard/holdout',
          'pronunciation/crossed','restaurant/restaurant')


def plan():
    for sid in PRESETS:
        for target in CODES:
            digits=''.join('零一二三四五六七八九'[int(c)] for c in target if c.isdigit())
            cue=PREFIX.get(target[0],'')+digits
            other='第'+digits if target[0].isalpha() else '爱'+digits
            text={
                'pos_call':'请'+cue+'号顾客到二号窗口取餐',
                'pos_arrival':'请'+cue+'到三号窗口领取材料',
                'neg_window':'请到'+cue+'号窗口领取材料',
                'neg_counter':'请六八一号顾客到'+cue+'号柜台办理',
                'neg_longer':'请'+cue+'零号顾客在前台取餐',
                'neg_prefix':'请'+other+'号顾客到前台取餐',
            }
            for kind,line in text.items():
                yield dict(base='s%03d_%s_%s'%(sid,target.lower(),kind),sid=sid,line=line,
                    voice='VITS preset '+str(sid),target=target,kind=kind)


def verify():
    cases=list(plan())
    seen={c['target'] for tag in PREVIOUS
          for c in json.loads((ROOT/'docs/experiments'/(tag+'.json')).read_text('utf8'))['cases']}
    require(len(cases)==288 and len(CODES)==len(set(CODES)),'Wrong sample grid')
    require(not set(CODES).intersection(seen),'Overlap '+str(set(CODES).intersection(seen)))
    require(len({r['base'] for r in cases})==len(cases),'Duplicate case')
    return cases


def build(folder,runtime,model,presto):
    import numpy as np
    from scipy import signal
    import scipy
    plan_rows=verify()
    require(sha(presto)==HASH,'Need the original 16 kHz channel 8 of PRESTO')
    noise=read(presto)
    folder.mkdir(parents=True,exist_ok=False)
    raw=folder/'native'
    raw.mkdir()
    table=folder/'script.tsv'
    table.write_text(''.join('%s\t%d\t%s\n'%(r['base'],r['sid'],r['line']) for r in plan_rows),encoding='utf8')
    subprocess.run([runtime/'rolespeech.exe',model,table,raw],check=True)
    cases=[]
    rates=set()
    for i,r in enumerate(plan_rows):
        source=raw/(r['base']+'.wav')
        with wave.open(str(source)) as w:
            rate=w.getframerate()
            require(w.getnchannels()==1 and w.getsampwidth()==2 and rate in (8000,16000,22050),str(source))
            x=np.frombuffer(w.readframes(w.getnframes()),dtype='<i2').astype(np.float64)
        rates.add(rate)
        pcm=signal.resample_poly(x,16000,rate)
        speech=array('h',np.clip(np.rint(pcm),-32768,32767).astype('<i2').tobytes())
        require(8000<=len(speech)<=160000 and max(map(abs,speech))>160,'Invalid waveform '+r['base'])
        for scene in ('quiet','presto'):
            key=r['base']+'_'+scene
            offset=None
            db=None
            samples=speech
            if scene=='presto':
                offset=(i*45259+920113)%(len(noise)-len(speech))
                db=8
                samples=mix(speech,noise,db,offset)
            dest=folder/(key+'.wav')
            with wave.open(str(dest),'wb') as out:
                out.setparams((1,2,16000,0,'NONE','not compressed'))
                out.writeframes(samples.tobytes())
            cases.append(dict(r,id=key,scene=scene,snrDb=db,offset=offset,samples=len(speech),
                              audioFile=dest.name,audioSha256=sha(dest)))
    require(len(cases)==576,'Wrong number of scenes')
    print('files',len(cases),'unique SHA',len({r['audioSha256'] for r in cases}),'native rates',sorted(rates))
    report=dict(prestoSha256=HASH,modelSha256={k:sha(model/k) for k in ('model.onnx','lexicon.txt','tokens.txt')},
                runtimeSha256={k:sha(runtime/k) for k in ('sherpa-onnx.dll','sherpa-onnx-c-api.dll','onnxruntime.dll')},
                nativeRateHz=sorted(rates),numpy=np.__version__,scipy=scipy.__version__,cases=cases)
    (folder/'roles.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--runtime',required=True,type=Path)
    p.add_argument('--folder',required=True,type=Path)
    p.add_argument('--model',required=True,type=Path)
    p.add_argument('--presto',required=True,type=Path)
    args=p.parse_args()
    build(args.folder,args.runtime,args.model,args.presto)
