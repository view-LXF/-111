"""Run the production Kotlin decision functions on frozen, target-independent decodes."""
import argparse
import base64
from collections import Counter
from pathlib import Path
import json
from capture import read, replay

ARMS=('main','baseline','strict','guard')
FIELDS=('main','dialect','retry','clean','nb','nbClean','fixed','fixedClean')


def encode(value):
    if isinstance(value, list):
        value='\n'.join(value)
    return base64.b64encode(value.encode('utf8')).decode()


def evaluate(proc,row,keyword,letters=False,delivery=False,current=False):
    if (delivery or current) and letters:
        raise ValueError("The frozen delivery comparison runs with letter review disabled")
    arms=ARMS+('letters',) if letters else ARMS
    command = 'current' if current else 'delivery' if delivery else 'letters' if letters else 'compare'
    outputs=replay.exchange(proc,command,keyword,*[encode(row[k]) for k in FIELDS]).split('\t')
    if len(outputs)!=len(arms):
        raise RuntimeError(f'Unexpected scorer output: {outputs}')
    decisions={}
    for arm,output in zip(arms,outputs):
        decision,path,retried=output.split(',')
        if decision not in ('AUTO','REVIEW','MISS'):
            raise ValueError(output)
        if decision=='AUTO' and path!='main':
            raise ValueError('Secondary path escalated')
        decisions[arm]=dict(result=decision,path=path,retried=retried=='true')
    return decisions


def scores(rows):
    def hits(row,arm):
        return row[arm]['result']!='MISS'
    return dict(
        n=len(rows),
        counts={arm:dict(Counter(r[arm]['result'] for r in rows)) for arm in ARMS},
        recovered=[r['id'] for r in rows if not hits(r,'baseline') and hits(r,'guard')],
        removed=[r['id'] for r in rows if hits(r,'baseline') and not hits(r,'guard')],
        retries=sum(r['guard']['retried'] for r in rows),
        paths=dict(Counter(r['guard']['path'] for r in rows))
    )


def summarize(rows):
    groups={}
    for row in rows:
        pos='pos' if row['positive'] else 'neg'
        for tag in ('all','scene/'+row['scene'],'type/'+row['kind'],'voice/'+row['voice']):
            groups.setdefault(tag+'/'+pos,[]).append(row)
    return {key:scores(group) for key,group in groups.items()}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--observations',type=Path,required=True)
    parser.add_argument('--manifest',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    cases=read(args.manifest)['cases']
    data=read(args.observations)
    decoded={r['id']:r for r in data['rows']}
    if len(decoded)!=len(data['rows']) or len(set(c['id'] for c in cases))!=len(cases):
        raise ValueError('Duplicate IDs')
    proc=replay.kotlin()
    results=[]
    try:
        if proc.stdout.readline().strip().split('\t')!=data['vocabulary']:
            raise ValueError('Vocabulary mismatch')
        for c in cases:
            r=decoded[c['id']]
            if r['sha256']!=c['audioSha256'].lower():
                raise ValueError('Audio mismatch '+c['id'])
            scene=c.get('scene',c['kind'].split('_',1)[-1])
            results.append(dict(id=c['id'],target=c['target'],kind=c['kind'],scene=scene,
                                voice=c.get('voice','legacy'),positive=c['kind'].startswith('pos'),
                                **evaluate(proc,r,c['target'])))
    finally:
        proc.stdin.close()
        proc.wait()
    groups=summarize(results)
    for key,s in groups.items():
        if key.startswith(('all/','scene/')):
            print(key,s['n'],*[str(s['counts'][arm]) for arm in ARMS])
    args.output.parent.mkdir(exist_ok=True,parents=True)
    data=dict(manifestSha256Lf=replay.manifest_digest(args.manifest),
              observationsSha256Lf=replay.manifest_digest(args.observations),groups=groups,rows=results)
    args.output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    main()
