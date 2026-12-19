"""Synthetic two-call windows. Run offline on the clean numbered source files."""
from argparse import ArgumentParser
from base64 import b64encode
from collections import Counter
import json
from pathlib import Path
import subprocess
import wave
from capture import DOLPHIN, replay, digest
from recall import crop, MANIFEST, read_num, spoken
from report import read, indexed, check, digest as lf_digest
from shared_display import shared

GAP_MS=120
DELAY_MS=250


def pairs():
    clips=indexed(read(MANIFEST)['cases'])
    for c in clips.values():
        if c['kind']!='positive' or c['scene']!='quiet':
            continue
        n=clips[c['id'].replace('_positive_', '_near_')]
        yield c,n
        yield n,c


def load(root,c):
    path=(root/c['audioFile']).resolve()
    check(path.is_relative_to(root.resolve()) and replay.sha(path)==c['audioSha256'],'Wrong clean file')
    with wave.open(str(path),'rb') as wav:
        check(wav.getparams()[:3]==(1,2,16000),'Format')
        return wav.readframes(wav.getnframes())


def keep_first(durations,seconds):
    first,last=durations
    return min(first,max(0,seconds*16000-last-16*(GAP_MS+DELAY_MS)))


def collect(runtime,root):
    rows=[]
    dec=replay.Decoder(runtime)
    proc=replay.kotlin()
    second=subprocess.Popen([runtime/'dolphin.exe',DOLPHIN],stdin=subprocess.PIPE,stdout=subprocess.PIPE)
    try:
        check('[unk]' in proc.stdout.readline(),'Kotlin worker failed')
        for prev,last in pairs():
            a,b=load(root,prev),load(root,last)
            sizes=[len(a)//2,len(b)//2]
            views={}
            for secs in (5,7):
                pcm=crop(a+bytes(GAP_MS*32)+b,secs,DELAY_MS/1000)
                main=dec.decode(pcm,join=True,separator='。')
                second.stdin.write(b64encode(pcm)+b'\n')
                second.stdin.flush()
                line=second.stdout.readline()
                check(line,'Decoder exit')
                aux=line.decode('utf8').strip()
                groups=read_num(proc,main,aux)
                views[str(secs)]=dict(retainedFirst=keep_first(sizes,secs),pcmSha256=digest(pcm),
                    main=main,dialect=aux,identifiers=groups,shown=shared(*groups))
            rows.append(dict(previous=prev['id'],latest=last['id'],samples=sizes,views=views))
            if len(rows)%6==0:
                print(len(rows),'of 72',flush=True)
    finally:
        for p in (proc,second):
            p.stdin.close()
            p.wait()
    return rows


def summary(rows,kotlin=False):
    cases=list(pairs())
    check(len(cases)==len(rows)==72,'Missing orders')
    counts={k:Counter({x:0 for x in ('latest','previous','other','empty','viewPrevious','viewLatest','several',
                                      'entirePrevious')}) for k in ('5','7')}
    proc=None
    try:
        if kotlin:
            proc=replay.kotlin()
            check('[unk]' in proc.stdout.readline(),'Kotlin worker')
        for (prev,last),r in zip(cases,rows):
            check(r['previous']==prev['id'] and r['latest']==last['id'] and list(r['views'])==['5','7'],'Order')
            for k,v in r['views'].items():
                t=counts[k]
                check(keep_first(r['samples'],int(k))==v['retainedFirst'],'Wrong clipping')
                groups=v['identifiers']
                check(v['shown']==shared(*groups),'Changed default')
                if proc:
                    check(groups==read_num(proc,v['main'],v['dialect']),'Changed extraction')
                    check(v['shown']==replay.exchange(proc,'shared',*[','.join(g) for g in groups]),'Changed display')
                codes=set(groups[0]+groups[1])
                shown=v['shown']
                t['empty' if not shown else 'previous' if shown==spoken(prev) else
                  'latest' if shown==spoken(last) else 'other']+=1
                t['viewPrevious']+=int(spoken(prev) in codes)
                t['viewLatest']+=int(spoken(last) in codes)
                t['several']+=int(len(codes)>1)
                t['entirePrevious']+=int(v['retainedFirst']==r['samples'][0])
    finally:
        if proc:
            proc.stdin.close()
            proc.wait()
    return counts


def audit(record,kotlin=False):
    check(record['manifestSha256Lf']==lf_digest(MANIFEST) and record['gapMs']==GAP_MS
          and record['delayMs']==DELAY_MS,'Plan changed')
    check(record['counts']==summary(record['rows'],kotlin),'Aggregate mismatch')


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    for name in ('runtime','clean','output'):
        p.add_argument('--'+name,type=Path,required=True)
    a=p.parse_args()
    items=collect(a.runtime.resolve(),a.clean.resolve())
    doc=dict(gapMs=GAP_MS,delayMs=DELAY_MS,manifestSha256Lf=lf_digest(MANIFEST),counts=summary(items),rows=items)
    audit(doc,True)
    a.output.write_text(json.dumps(doc,ensure_ascii=False,indent=2)+'\n','utf8')
    print(doc['counts'])
