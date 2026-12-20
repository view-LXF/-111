"""Check the recorded experiments and build one standalone, offline HTML report."""
import argparse
import base64
import csv
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
from score import ARMS, FIELDS, summarize

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT/'docs/experiments/queue-guard'
RUNS = {
    'unseen': (DATA/'holdout.json', DATA/'unseen.json', 324),
    'old': (DATA.parent/'2026-12-12/phone-offline-113.json', DATA/'dev.json', 113),
    'extra': (DATA.parent/'queue-review/extra.json', DATA/'dev.json', 56)
}


def check(condition, msg):
    if not condition:
        raise ValueError(msg)


def dump_csv(dest, rows):
    """Write flat, reviewed evidence as text or numbers. No formulas or nested logs."""
    columns = list(rows[0])
    for row in rows:
        check(row.keys() == rows[0].keys(), 'CSV column mismatch')
        for value in row.values():
            if isinstance(value, str):
                check(not value.lstrip().startswith(('=', '+', '-', '@'))
                      and not value.startswith(('\r', '\t', '\n')), 'Invalid CSV cell')
            else:
                check(value is None or type(value) in (int, float, bool), 'Non-scalar CSV cell')
    with dest.open('w', encoding='utf-8-sig', newline='') as stream:
        out = csv.DictWriter(stream, fieldnames=columns)
        out.writeheader()
        out.writerows(rows)


def read(path):
    return json.loads(path.read_text(encoding='utf8'))


def digest(path):
    return hashlib.sha256(path.read_text(encoding='utf8').encode('utf8')).hexdigest()


def indexed(rows):
    records = {r['id']: r for r in rows}
    check(len(records)==len(rows), 'Duplicate sample ID')
    return records


def analyze(rows):
    def sent(row,arm):
        return row[arm]['result'] != 'MISS'

    report = {}
    for pos in (True, False):
        select = [r for r in rows if r['positive'] == pos]
        transition = Counter(r['baseline']['result']+'>'+r['guard']['result'] for r in select)
        delta = defaultdict(int)
        hits = defaultdict(int)
        for r in select:
            delta[r['target']] += int(sent(r,'guard'))-int(sent(r,'baseline'))
            hits[r['target']] += int(sent(r,'guard'))
        report['positive' if pos else 'negative'] = dict(n=len(select), transition=dict(transition),
            baseline=sum(sent(r,'baseline') for r in select), guard=sum(sent(r,'guard') for r in select),
            byTargetDelta=dict(sorted(Counter(delta.values()).items())),
            byTargetHits=dict(sorted(Counter(hits.values()).items())))
    return report


def load_all():
    complete, stats, models, seen = [], {}, None, {}
    for name,(manifest,obs,n) in RUNS.items():
        cases = indexed(read(manifest)['cases'])
        captured = read(obs)
        raw = indexed(captured['rows'])
        score = read(DATA/(name+'-score.json'))
        check(digest(manifest)==score['manifestSha256Lf'] and digest(obs)==score['observationsSha256Lf'],
              'File hash mismatch for '+name)
        check(models is None or models==captured['modelHashes'], 'Model mismatch')
        models = captured['modelHashes']
        check(len(cases)==n and list(cases)==list(indexed(score['rows'])), 'Order or count '+name)
        check(score['groups']==summarize(score['rows']), 'Inconsistent subgroup data')
        seen.setdefault(obs,set()).update(cases)
        for r in score['rows']:
            c = cases[r['id']]
            a = raw[r['id']]
            check(a['sha256']==c['audioSha256'].lower(), 'Sample hash '+r['id'])
            check(c['target']==r['target'] and c['kind']==r['kind'] and r['positive']==c['kind'].startswith('pos')
                  and c.get('scene',c['kind'].split('_',1)[-1])==r['scene']
                  and c.get('voice','legacy')==r['voice'], 'Wrong label '+r['id'])
            for key in ARMS:
                verdict = r[key]
                check(verdict['result'] in ('AUTO','REVIEW','MISS'),'Invalid verdict')
                check(verdict['result']!='AUTO' or verdict['path']=='main','Secondary escalation')
            check(r['strict']==r['guard'] or r['guard']['retried'], 'Unexplained arm difference')
            entry = dict(r,run=name,reference=c.get('line',c.get('sentence','')),
                         base=c.get('base',c['id']),audio=c['audioFile'],sha=a['sha256'],
                         duration=round(a['samples']/16),evidence={k:a[k] for k in FIELDS})
            complete.append(entry)
        stats[name] = analyze(score['rows'])
    for obs,keys in seen.items():
        check(keys==set(indexed(read(obs)['rows'])), 'Unexpected decoder runs')
    indexed(complete)
    challenge = [r for r in complete if r['run']=='unseen']
    development = [r for r in complete if r['run']!='unseen']
    targets = {r['target'] for r in challenge}
    check(len(targets)==36 and targets.isdisjoint(r['target'] for r in development), 'Overlapping targets')
    check(len(set(r['sha'] for r in challenge))==324 and
          not {r['sha'] for r in challenge}.intersection(r['sha'] for r in development),
          'Overlapping challenge waveforms')
    check(len({r['base'] for r in challenge})==108, 'Wrong number of roots')
    for stem in {r['base'] for r in challenge}:
        scenes = [r['scene'] for r in challenge if r['base']==stem]
        check(sorted(scenes)==['pcafe','pstation','quiet'], 'Scene mismatch '+stem)
    for target in targets:
        rows = [r for r in challenge if r['target']==target]
        check(len(rows)==9 and sum(r['positive'] for r in rows)==3, 'Unbalanced target '+target)
    check(read(DATA/'baseline-check.json')['identical']==len(complete), 'No archived baseline check')
    stats['dev'] = analyze(development)
    return complete,stats


def render(path, challenge=None, dev=None):
    rows,stats = load_all()
    clips = {}
    for r in rows:
        if r['run']=='unseen':
            if r['scene']!='quiet' or not challenge:
                continue
            base = challenge
        elif dev:
            base = dev
        else:
            continue
        wav = (base/r['audio']).resolve()
        check(wav.is_relative_to(base.resolve()),'Unexpected path')
        data = wav.read_bytes()
        check(hashlib.sha256(data).hexdigest()==r['sha'], 'Unexpected audio '+r['id'])
        clips[r['base']] = base64.b64encode(data).decode('ascii')
    def safe(v):
        return json.dumps(v,ensure_ascii=False,separators=(',',':')).replace('<','\\u003c').replace('&','\\u0026')
    html = Path(__file__).with_name('report.template.html').read_text(encoding='utf8')
    html = html.replace('@@DATA@@',safe(rows)).replace('@@CLIPS@@',safe(clips))
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_text(html,encoding='utf8',newline='\n')
    print('Validated',len(rows),'rows,',len(clips),'audio clips,',path.stat().st_size,'bytes')
    print(stats['unseen'])


if __name__=='__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--output',type=Path)
    p.add_argument('--challenge',type=Path,help='Optional folder of clean reference WAVs')
    p.add_argument('--dev',type=Path,help='Optional development WAVs')
    args = p.parse_args()
    if args.output:
        render(args.output,args.challenge,args.dev)
    else:
        print(json.dumps(load_all()[1],indent=2))
