"""Post-hoc check of the app's adaptive cache boundary on the actual waveform bytes.
Only identifiers, window sizes and de-identified counts are retained.
"""
from argparse import ArgumentParser
from base64 import b64encode
from collections import Counter
import json
from pathlib import Path
from back_to_back import GAP_MS, DELAY_MS, load, pairs
from capture import digest, replay
from recall import MANIFEST, ORDINARY, crop, spoken, classify
from report import DATA, check, digest as text_digest, indexed, read
from shared_display import shared

HERE=DATA.parent/'recall'
ONE=HERE/'readings.json'
TWO=HERE/'two-calls.json'


def measure(proc,pcm,delay,observed):
    candidate=crop(pcm,7,delay)
    length=int(replay.exchange(proc,'window',b64encode(candidate).decode()))
    check(length in (80000,112000),'Window selection')
    n=length//16000
    if n in observed:
        check(digest(candidate[-2*length:])==observed[n]['pcmSha256'],'Different bytes')
    return n


def choose(bench,ordinary):
    first=indexed(read(ONE)['rows'])
    dual=read(TWO)['rows']
    proc=replay.kotlin()
    choices=dict(early={},late={},public={},sequence=[])
    try:
        check('[unk]' in proc.stdout.readline(),'Kotlin worker')
        for c in read(MANIFEST)['cases']:
            source=load(bench,c)
            views=first[c['id']]['views']
            choices['early'][c['id']]=measure(proc,source,1,{5:views['early']})
            choices['late'][c['id']]=measure(proc,source,3,{5:views['late'],7:views['extended']})
        for c in read(ORDINARY)['cases']:
            source=load(ordinary,c)
            views=first[c['id']]['views']
            choices['public'][c['id']]=measure(proc,source,1,{5:views['short'],7:views['long']})
        for (a,b),r in zip(pairs(),dual):
            source=load(bench,a)+bytes(GAP_MS*32)+load(bench,b)
            choices['sequence'].append(measure(proc,source,DELAY_MS/1000,{int(k):v for k,v in r['views'].items()}))
    finally:
        proc.stdin.close()
        proc.wait()
    return choices


def totals(choices):
    one=indexed(read(ONE)['rows'])
    two=read(TWO)['rows']
    result={}
    check(set(choices)=={'early','late','public','sequence'},'Unexpected splits')
    for k in ('early','late','public'):
        cases=read(ORDINARY if k=='public' else MANIFEST)['cases']
        check(list(indexed(cases))==list(choices[k]),'Missing IDs')
        counts=Counter()
        for c in cases:
            key=c['id']
            n=choices[k][key]
            check(n in (5,7),'Window size')
            counts['n'+str(n)]+=1
            views=one[key]['views']
            if k=='public':
                counts['any']+=int(views['long' if n==7 else 'short']['visible'])
                continue
            if k=='early' and n==7:
                counts['unscored']+=1  # early 7-second decodes were not part of the original comparison
                continue
            obs=views['early' if k=='early' else 'extended' if n==7 else 'late']
            show=shared(*obs['identifiers'])
            target=spoken(c)
            if target:
                counts[classify(target,{show} if show else set())]+=1
            else:
                counts['nonCallShown']+=int(bool(show))
        result[k]=dict(counts)
    check(len(choices['sequence'])==len(two)==72,'Consecutive-call count')
    for arm in ('5','7','adaptive'):
        counts=Counter()
        for i,((a,b),r) in enumerate(zip(pairs(),two)):
            check(r['previous']==a['id'] and r['latest']==b['id'],'Sequence')
            n=str(choices['sequence'][i]) if arm=='adaptive' else arm
            v=r['views'][n]
            counts['n'+n]+=1
            show=v['shown']
            labels=set(v['identifiers'][0]+v['identifiers'][1])
            counts['previousInEither']+=int(spoken(a) in labels)
            counts['previousShown']+=int(show==spoken(a))
            counts[classify(spoken(b),{show} if show else set())]+=1
        result['two/'+arm]=dict(counts)
    return result


def audit(doc):
    check(doc['sourceSha256Lf']==[text_digest(ONE),text_digest(TWO)],'Input version')
    check(doc['counts']==totals(doc['windows']),'Counts changed')


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    for key in ('holdout','ordinary','output'):
        p.add_argument('--'+key,type=Path,required=True)
    a=p.parse_args()
    sizes=choose(a.holdout,a.ordinary)
    doc=dict(sourceSha256Lf=[text_digest(ONE),text_digest(TWO)],windows=sizes,counts=totals(sizes))
    audit(doc)
    print(json.dumps(doc['counts'],indent=2))
    a.output.write_text(json.dumps(doc,indent=2)+'\n','utf8')
