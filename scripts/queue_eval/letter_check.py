"""Check additional letter review against unchanged frozen decisions."""
import argparse
from collections import Counter
from pathlib import Path
import json
from score import read, replay, evaluate
from report import indexed, check, digest


def stats(rows):
    return dict(n=len(rows),counts={arm:dict(Counter(r[arm]['result'] for r in rows))
        for arm in ['baseline','guard','letters']},
        added=[r['id'] for r in rows if r['guard']['result']!=r['letters']['result']],
        extraSlowPasses=sum(r['letters']['retried'] and not r['guard']['retried'] for r in rows))


def run(raw_path,source,output,study):
    raw=read(raw_path)
    chosen=read(source)
    decoded=indexed(raw['rows'])
    if study=='crossed':
        cases=[{**r,'positive': k=='distinct','kind':k} for k,rows in chosen['rows'].items()
               if k!='conditions' for r in rows]
    elif study=='independent':
        cases=[dict(**r,positive=r['kind'].startswith('pos')) for r in chosen['cases']]
        check(list(decoded)==list(indexed(cases)), 'Missing or reordered case')
        check(all(decoded[r['id']]['sha256']==r['audioSha256'].lower() for r in cases),'File mismatch')
    else:
        cases=chosen['rows']
        check(chosen['observationsSha256Lf']==digest(raw_path),'Observation mismatch')
    proc=replay.kotlin()
    rows=[]
    try:
        check(proc.stdout.readline().strip().split('\t')==raw['vocabulary'], 'Vocabulary mismatch')
        for c in cases:
            target=c['target']
            model=evaluate(proc,decoded[c.get('source',c['id'])],target,letters=True)
            if study!='independent':
                check(all(c[k]==model[k] for k in ('baseline','main','guard')),'Frozen decision changed')
            if model['guard']['result']!=model['letters']['result']:
                check(model['guard']['result']=='MISS' and model['letters']['result']=='REVIEW' and
                      model['letters']['path']=='queue_prefix','Invalid escalation')
            key=c['id']+':'+target if study=='crossed' else c['id']
            rows.append(dict(id=key,kind=c['kind'],positive=c['positive'],target=target,voice=c.get('voice',''),
                             scene=c.get('scene','quiet'),**{k:model[k] for k in ('baseline','guard','letters')}))
    finally:
        proc.stdin.close()
        proc.wait()
    indexed(rows)
    groups={}
    for r in rows:
        sign='pos' if r['positive'] else 'neg'
        for tag in ('all', 'scene/'+r['scene'],'type/'+r['kind'],'voice/'+r['voice'],'prefix/'+r['target'][0]):
            groups.setdefault(tag+'/'+sign,[]).append(r)
    summary={k:stats(rs) for k,rs in groups.items()}
    for k,g in summary.items():
        if k.startswith(('all/','type/')):print(k,g['n'],g['counts']['guard'],'to',g['counts']['letters'])
    if output is not None:
        output.parent.mkdir(parents=True,exist_ok=True)
        data=dict(study=study,observationsSha256Lf=digest(raw_path),sourceSha256Lf=digest(source),
                  groups=summary,rows=rows)
        output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--observations',type=Path,required=True)
    p.add_argument('--source',type=Path,required=True)
    p.add_argument('--output',type=Path)
    p.add_argument('--study',choices=['frozen','crossed','independent'],required=True)
    a=p.parse_args()
    run(a.observations,a.source,a.output,a.study)
