"""Compare letter renderings, ordinal controls, and changed tasks using exactly the same decodes."""
from collections import Counter, defaultdict
from crossed import PREFIX, SUFFIX, ROOT
import argparse
import json
from pathlib import Path
from score import evaluate, replay, read
from report import check, indexed, digest

DATA=ROOT/'docs/experiments/pronunciation'


def stats(rows):
    groups=defaultdict(list)
    for r in rows:
        groups['all'].append(r)
        for key in ['letter','script','format','voice']:
            groups[key+'/'+r[key]].append(r)
        groups['letter/'+r['letter']+'/'+r['format']].append(r)
        groups['letter/'+r['letter']+'/'+r['script']].append(r)
    return {k:{'n':len(rs),**{arm:dict(Counter(r[arm]['result'] for r in rs))
                              for arm in ['main','baseline','guard']}} for k,rs in groups.items()}


def main(obs,out):
    manifest=DATA/'crossed.json'
    all_cases=read(manifest)['cases']
    unique=read(DATA/'unique.json')['cases']
    captured=read(obs)
    check(len(all_cases)==216 and len(unique)==192,'case count')
    raw=indexed(captured['rows'])
    check(list(raw)==[r['id'] for r in unique],'observation order')
    by_hash={c['audioSha256']:raw[c['id']] for c in unique}
    check(len(by_hash)==len(unique) and all(k==v['sha256'] for k,v in by_hash.items()),'hash mismatch')
    measured=defaultdict(list)
    seen=set()
    proc=replay.kotlin()
    try:
        check(proc.stdout.readline().strip().split('\t')==captured['vocabulary'],'vocabulary mismatch')
        for c in all_cases:
            target=c['target']
            a=by_hash[c['audioSha256']]
            meta={k:c[k] for k in ('id','voice','script','format')}
            def test(key,kw):
                row=dict(**meta,source=a['id'],letter=kw[0],target=kw,**evaluate(proc,a,kw))
                measured[key].append(row)
                return row
            if c['kind']=='neg_ordinal':
                test('ordinal',target)
                continue
            measured_row=test('conditions',target)
            if a['id'] in seen:
                continue
            seen.add(a['id'])
            measured['distinct'].append(measured_row)
            for letter in PREFIX:
                if letter!=target[0]:
                    test('other_prefix',letter+target[1:])
            test('near',target[0]+SUFFIX[target[1:]])
    finally:
        proc.stdin.close()
        proc.wait()
    check({k:len(v) for k,v in measured.items()}==
          {'conditions':192,'distinct':168,'other_prefix':504,'near':168,'ordinal':24},'test matrix')
    summary={k:stats(rows) for k,rows in measured.items()}
    for k,s in summary.items():
        print(k,s['all'])
    for k in PREFIX:
        print(k,summary['distinct']['letter/'+k])
    payload=dict(manifestSha256Lf=digest(manifest),observationsSha256Lf=digest(obs),
                 groups=summary,rows=measured)
    out.write_text(json.dumps(payload,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--observations',type=Path,required=True)
    p.add_argument('--output',type=Path,required=True)
    args=p.parse_args()
    main(args.observations,args.output)
