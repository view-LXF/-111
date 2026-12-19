"""Paired simulation for the explicit read-back button. No phone, playback or microphone."""
from base64 import b64encode
from concurrent.futures import ProcessPoolExecutor
from collections import Counter
import argparse
import json
from pathlib import Path
import re
import subprocess
import wave

from capture import DOLPHIN, replay, digest
from report import DATA, check, indexed, read, digest as lf_digest
from score import encode
from build_holdout import plan

MANIFEST = DATA/'holdout.json'
ORDINARY = DATA.parent/'ordinary-speech/selection.json'
CONDITIONS = {'early':(5,1), 'late':(5,3), 'extended':(7,3)}
PUBLIC = {'short':(5,1), 'long':(7,1)}
ID = re.compile(r'[A-Z]?[0-9]{2,5}')
OUTCOMES = ('unique','mixed','digits','other','empty')


def spoken(c):
    """Published speech generation plan. Different task number need not mean no call."""
    t = c['target']
    kind = c['kind']
    return {'positive':t, 'near':t[:-1]+str((int(t[-1])+1)%10), 'bare':t[1:],
            'prefix':('B' if t[0]=='A' else 'A')+t[1:], 'longer':t+'0',
            'amount':None,'window':None}[kind]


def crop(pcm, length, delay):
    size = int(length*32000)
    pad = bytes(int(delay*32000))
    return (pcm+pad)[-size:].rjust(size,b'\0')


def read_num(proc, main, dialect):
    result=replay.exchange(proc,'clues',encode(main),encode(dialect)).split('\t')
    check(len(result)==2,'Missing view')
    outputs=[group.split(',') if group else [] for group in result]
    check(all(len(g)<=3 and all(ID.fullmatch(v) for v in g) for g in outputs),'Unexpected token')
    return outputs


def tasklist():
    rows=read(MANIFEST)['cases']
    words={c['base']:c for c in plan()}
    check(len(rows)==324 and len(read(ORDINARY)['cases'])==480, 'Sample count')
    for c in rows:
        check(all(c[f]==x for f,x in words[c['base']].items()),'Changed reference')
    return [(True,c) for c in rows]+[(False,c) for c in read(ORDINARY)['cases']]


def capture(entry):
    worker,runtime,fs,chunk,log=entry
    primary=replay.Decoder(runtime)
    proc=replay.kotlin()
    second=subprocess.Popen([runtime/'dolphin.exe',DOLPHIN],stdin=subprocess.PIPE,stdout=subprocess.PIPE)
    try:
        check('[unk]' in proc.stdout.readline(), 'Missing Kotlin worker')
        seen=set()
        if log.is_file():
            seen=set(indexed([json.loads(s) for s in log.read_text('utf8').splitlines()]))
        with log.open('a',encoding='utf8') as output:
            for i,(synth,c) in enumerate(chunk):
                if c['id'] in seen:
                    continue
                root=fs[0 if synth else 1].resolve()
                path=(root/c['audioFile']).resolve()
                check(path.is_relative_to(root) and replay.sha(path)==c['audioSha256'],'File mismatch')
                with wave.open(str(path),'rb') as wav:
                    check(wav.getparams()[:3]==(1,2,16000),'Requires mono PCM16 at 16 kHz')
                    pcm=wav.readframes(wav.getnframes())
                record={'id':c['id'],'views':{}}
                for condition,settings in (CONDITIONS if synth else PUBLIC).items():
                    window=crop(pcm,*settings)
                    a=primary.decode(window,join=True,separator='。')
                    second.stdin.write(b64encode(window)+b'\n')
                    second.stdin.flush()
                    reply=second.stdout.readline()
                    check(reply,'Unexpected decoder exit')
                    b=reply.decode('utf8').strip()
                    groups=read_num(proc,a,b)
                    record['views'][condition]=dict(pcmSha256=digest(window),**(
                        dict(main=a,dialect=b,identifiers=groups) if synth else dict(visible=any(groups))))
                output.write(json.dumps(record,ensure_ascii=False)+'\n')
                output.flush()
                if (i+1)%12==0:
                    print(worker,i+1,len(chunk),flush=True)
    finally:
        for p in (proc,second):
            p.stdin.close()
            p.wait()


def classify(expected, values):
    if not values:
        return 'empty'
    if values=={expected}:
        return 'unique'
    if expected in values:
        return 'mixed'
    if expected[0].isalpha() and values=={expected[1:]}:
        return 'digits'
    return 'other'


def summarize(rows,proc=None):
    tasks=tasklist()
    check(list(indexed(rows))==[c['id'] for _,c in tasks],'Record order')
    metrics={k:Counter({x:0 for x in OUTCOMES+('notCalls','shownNonCall','spuriousTarget')}) for k in CONDITIONS}
    public={k:0 for k in PUBLIC}
    for row,(synth,c) in zip(rows,tasks):
        check(set(row)=={'id','views'} and list(row['views'])==list(CONDITIONS if synth else PUBLIC), 'Shape')
        for k,e in row['views'].items():
            check(re.fullmatch('[a-f0-9]{64}',e['pcmSha256']),'Window hash')
            if not synth:
                check(set(e)=={'pcmSha256','visible'} and type(e['visible']) is bool,'Unexpected public data')
                public[k]+=int(e['visible'])
                continue
            groups=e['identifiers']
            check(len(groups)==2 and all(len(group)<=3 and len(set(group))==len(group)
                  and all(ID.fullmatch(v) for v in group) for group in groups),'Invalid identifier')
            if proc:
                check(read_num(proc,e['main'],e['dialect'])==groups,'Rules changed for '+c['id'])
            ids=set(groups[0]+groups[1])
            expected=spoken(c)
            totals=metrics[k]
            if expected is None:
                totals['notCalls']+=1
                totals['shownNonCall']+=int(bool(ids))
            else:
                totals[classify(expected,ids)]+=1
            if c['kind']!='positive' and c['target'] in ids:
                totals['spuriousTarget']+=1
    for x in metrics.values():
        check(x['notCalls']==36 and sum(x[k] for k in OUTCOMES)==288,'Bad denominator')
    return dict(synthetic=metrics,ordinary=public)


def audit(doc, kotlin=False):
    check(doc['inputs']==[lf_digest(MANIFEST),lf_digest(ORDINARY)],'Changed samples')
    check(doc['windows']=={k:list(v) for k,v in {**CONDITIONS,**PUBLIC}.items()},'Settings changed')
    proc=None
    try:
        if kotlin:
            proc=replay.kotlin()
            check('[unk]' in proc.stdout.readline(),'Kotlin unavailable')
        obs=summarize(doc['rows'],proc)
        check(obs==doc['counts'],'Mismatched aggregate')
    finally:
        if proc:
            proc.stdin.close()
            proc.wait()


def run(a):
    tasks=tasklist()
    a.cache.mkdir(exist_ok=True,parents=True)
    config=dict(inputs=[lf_digest(MANIFEST),lf_digest(ORDINARY)],windows={k:list(v) for k,v in {**CONDITIONS,**PUBLIC}.items()},
        workers=a.workers,runtime={f:replay.sha(a.runtime/f) for f in (
            'libvosk.dll','sherpa-onnx.dll','sherpa-onnx-c-api.dll','onnxruntime.dll','dolphin.exe')})
    stamp=a.cache/'settings.json'
    check(not stamp.exists() or read(stamp)==config,'Cache from another run')
    stamp.write_text(json.dumps(config,indent=2),'utf8')
    jobs=[(i,a.runtime.resolve(),[a.holdout,a.ordinary],tasks[i::a.workers],a.cache/('batch%d.jsonl'%i))
          for i in range(a.workers)]
    with ProcessPoolExecutor(max_workers=a.workers) as pool:
        list(pool.map(capture,jobs))
    table=indexed([json.loads(line) for job in jobs for line in job[-1].read_text('utf8').splitlines()])
    config['rows']=[table[c['id']] for _,c in tasks]
    config['counts']=summarize(config['rows'])
    audit(config,True)
    print(config['counts'])
    a.output.write_text(json.dumps(config,ensure_ascii=False,indent=2)+'\n','utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for key in ('runtime','holdout','ordinary','cache','output'):
        p.add_argument('--'+key,type=Path,required=True)
    p.add_argument('--workers',type=int,choices=range(1,9),default=2)
    run(p.parse_args())
