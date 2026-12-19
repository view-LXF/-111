"""Post-hoc checks for production delivery rules on unchanged decoder outputs."""
import argparse
from collections import Counter
import json
from pathlib import Path
from report import check, read, indexed, digest
from score import evaluate, replay, encode

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT/'docs/experiments'
STUDIES = {
    'legacy':('queue-guard/dev','queue-guard/old-score'),
    'extra':('queue-guard/dev','queue-guard/extra-score'),
    'holdout':('queue-guard/unseen','queue-guard/unseen-score'),
    'restaurant':('restaurant/observations','restaurant/score'),
    'roles':('roles/observations','roles/frozen-score')
}


def stats(rows):
    info = dict(n=len(rows))
    for arm in ('guard','delivery'):
        counts=Counter(r[arm]['result'] for r in rows)
        info[arm]={k:counts[k] for k in ('AUTO','REVIEW','MISS')}
    info['changes']=[r['id'] for r in rows if r['guard']['result']!=r['delivery']['result']]
    info['skippedNoise']=sum(r['skippedNoise'] for r in rows)
    return info


def analyze(proc,vocab,study,current=False):
    op,sp=[DATA/(k+'.json') for k in STUDIES[study]]
    obs=read(op)
    check(obs['vocabulary']==vocab,'Wrong vocabulary')
    prior=read(sp)
    check(prior['observationsSha256Lf']==digest(op),'Changed raw data')
    dec=indexed(obs['rows'])
    rows=[]
    for c in prior['rows']:
        raw=dec[c['id']]
        target=c['target']
        frozen=evaluate(proc,raw,target)['guard']
        check(c['guard']==frozen,'Changed frozen policy for '+c['id'])
        delivered=evaluate(proc,raw,target,delivery=True)['guard']
        if current:
            frozen=delivered
            candidate=evaluate(proc,raw,target,current=True)['guard']
            check(frozen==candidate or (frozen['result']=='AUTO' and candidate['result']=='REVIEW'
                  and candidate['path']=='ambiguous'), 'Unexpected type of change '+c['id'])
        else:
            candidate=delivered
        skip=replay.exchange(proc,'skip',target,encode(raw['main']))=='true'
        if skip and not current:
            check(frozen['result']=='MISS' or frozen['path'] in ('main','dialect'),'Shortcut could drop a recovery')
        check(frozen['result']==candidate['result'] or
              (frozen['result']=='AUTO' and candidate['result']=='REVIEW' and candidate['path']=='ambiguous') or
              (candidate['result']=='MISS' and candidate['path']=='location'),'Unexplained delivery change '+c['id'])
        rows.append(dict(id=c['id'],positive=c['positive'],kind=c['kind'],scene=c['scene'],target=target,
                         guard=frozen,delivery=candidate,skippedNoise=skip and frozen['path'] not in ('main','dialect')))
    groups={}
    for r in rows:
        for k in ('all', 'scene/'+r['scene'], 'type/'+r['kind']):
            key=k+('/pos' if r['positive'] else '/neg')
            groups.setdefault(key,[]).append(r)
    report={k:stats(batch) for k,batch in groups.items()}
    for k,g in report.items():
        if k.startswith('all/'):
            print(study,k,g['guard'],g['delivery'],'noise skips',g['skippedNoise'])
    return dict(referenceSha256Lf=digest(sp),groups=report,changes=[r for r in rows if r['guard']!=r['delivery']],
                skipped=[r['id'] for r in rows if r['skippedNoise']])


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--output',type=Path,required=True)
    p.add_argument('--roles',action='store_true',help='Only the independent role challenge')
    p.add_argument('--current',action='store_true',help='Compare shipping role evidence against 1f86a5f on all suites')
    args=p.parse_args()
    if args.current and args.roles:
        p.error('--current includes all studies')
    proc=replay.kotlin()
    try:
        vocab=proc.stdout.readline().strip().split('\t')
        docs={k:analyze(proc,vocab,k,args.current) for k in STUDIES if args.current or (k=='roles')==args.roles}
        if args.current:
            docs={'arms':{'guard':'1f86a5f','delivery':'role evidence'}, 'studies':docs}
    finally:
        proc.stdin.close()
        proc.wait()
    args.output.parent.mkdir(parents=True,exist_ok=True)
    args.output.write_text(json.dumps(docs,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    main()
