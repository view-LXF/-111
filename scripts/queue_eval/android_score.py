"""Verify paired offline Android runs and export pseudonym-free evidence, no wall clock, serial or local paths."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import math
from pathlib import Path
import re
from statistics import median
from paired_phone import STAGES, manifest, schedule, validate, check, read
from phone_measurement import bounded, check_device, check_measurement, unsigned

METRICS = ('stream_ms','review_ms','total_ms','pss_kib','max_frame_ms')
KEEP = ('decision','stream','path','cues','high','review','frames','active','first_input_ms',*METRICS)
STATES = ('AUTO','REVIEW','MISS')
ARMS = ('baseline','guard')


def describe(x):
    a = sorted(x)
    return dict(n=len(a),median=median(a),p95=a[math.ceil(len(a)*.95)-1],maximum=max(a))


def accuracy(rows):
    def sent(r,a):
        return r[a]['decision']!='MISS'
    transition = Counter(r['baseline']['decision']+'>'+r['guard']['decision'] for r in rows)
    info = dict(n=len(rows),transition=dict(transition))
    for arm in ARMS:
        counts = Counter(r[arm]['decision'] for r in rows)
        info[arm] = {state:counts[state] for state in STATES}
    info['added'] = [r['id'] for r in rows if sent(r,'guard') and not sent(r,'baseline')]
    info['lost'] = [r['id'] for r in rows if not sent(r,'guard') and sent(r,'baseline')]
    return info


def metrics(rows, arm):
    d = {m:describe(r[arm][m] for r in rows) for m in METRICS}
    d['timeouts'] = sum(r[arm]['path']=='timeout' for r in rows)
    d['fallbacks'] = sum(r[arm]['stream']=='MISS' for r in rows)
    d['unpacedStreamRatio'] = round(sum(r[arm]['stream_ms'] for r in rows)/sum(r['audio_ms'] for r in rows),4)
    d['cueClips'] = sum(r[arm]['cues']>0 for r in rows)
    d['paths'] = dict(Counter(r[arm]['path'] for r in rows))
    return d


def summarize(rows):
    groups = defaultdict(list)
    for r in rows:
        label = '/positive' if r['positive'] else '/negative'
        for group in ('all','scene/'+r['scene'],'type/'+r['kind'],'suite/'+r['suite']):
            groups[group+label].append(r)
    return dict(groups={k:accuracy(v) for k,v in groups.items()},
                performance={a:metrics(rows,a) for a in ARMS})


def temperature(text):
    m = re.search(r'\btemperature:\s*(\d+)',text)
    return int(m[1])/10 if m else None


def score(folder, stage, pairs=None):
    info = read(folder/'device.json')
    device = {k:info[k] for k in ('model','abi','api','device','apkSha256')}
    check(re.fullmatch('[0-9a-f]{64}', device['apkSha256']), 'Invalid APK digest')
    planned = schedule(stage)
    if pairs is not None:
        check(1<=pairs<=len(planned)//2, 'Invalid number of paired blocks')
        planned = planned[:pairs*2]
    runs, rows = [], {}
    for arm in planned:
        armname = 'guard' if arm.strict else 'baseline'
        filename = folder/arm.file()
        ready, data, battery = validate(filename,arm)
        check(all(ready[k]==info[k] for k in ('model','api','abi')), 'Different device')
        runs.append(dict(suite=arm.suite,start=arm.start,count=arm.size,policy=armname,
            init_ms=ready['init_ms'],ready_pss_kib=ready['pss_kib'],
            batteryC=[temperature(b) for b in battery],
            privateLogSha256=hashlib.sha256(filename.read_bytes()).hexdigest()))
        samples = manifest(arm.suite)
        for d in data:
            s = samples[d['i']]
            key = (arm.suite,d['i'])
            row = rows.setdefault(key, dict(suite=arm.suite,id=d['id'],i=d['i'],wavSha256=d['wavSha256'],
                target=s['target'],kind=s['kind'],scene=s.get('scene',s['kind'].split('_',1)[-1]),
                positive=s['kind'].startswith('pos'),audio_ms=d['audio_ms'],input_ms=d['input_ms']))
            check(armname not in row and row['audio_ms']==d['audio_ms'], 'Not paired')
            row[armname] = {k:d[k] for k in KEEP}
    all_rows = list(rows.values())
    check(all(all(a in row for a in ARMS) for row in all_rows),'Missing paired decisions')
    return dict(device=device,stage=stage,complete=len(planned)==len(schedule(stage)),runs=runs,
                **summarize(all_rows),rows=all_rows)


def audit(doc):
    check(set(doc)=={'device','stage','complete','runs','groups','performance','rows'}, 'Unexpected public field')
    check(doc['stage'] in STAGES and type(doc['complete']) is bool, 'Study metadata')
    info=doc['device']
    check_device(info)
    expected = schedule(doc['stage'])
    runs = doc['runs']
    check(len(runs)>0 and len(runs)%2==0 and len(runs)<=len(expected)
          and doc['complete']==(len(runs)==len(expected)), 'Run count')
    exp = []
    for record,arm in zip(runs,expected):
        check(set(record)=={'suite','start','count','policy','init_ms','ready_pss_kib','batteryC','privateLogSha256'}
              and unsigned(record['init_ms']) and unsigned(record['ready_pss_kib']) and record['ready_pss_kib']>0
              and unsigned(record['start']) and unsigned(record['count'])
              and isinstance(record['batteryC'],list) and len(record['batteryC'])==2
              and all(t is None or bounded(t,-100,150) for t in record['batteryC'])
              and re.fullmatch('[a-f0-9]{64}',record['privateLogSha256']), 'Invalid public run record')
        check((record['suite'],record['start'],record['count'],record['policy'])==
              (arm.suite,arm.start,arm.size,'guard' if arm.strict else 'baseline'),'Block schedule')
        if not arm.strict:
            cases=manifest(arm.suite)
            for i in range(arm.start,arm.start+arm.size):
                exp.append((arm.suite,i,cases[i]))
    rows=doc['rows']
    check(len(rows)==len(exp), 'Number of pairs')
    for row,(suite,i,c) in zip(rows,exp):
        check(set(row)=={'suite','id','i','wavSha256','target','kind','scene','positive','audio_ms','input_ms',*ARMS},
              'Unexpected pair field')
        check(row['suite']==suite and row['i']==i and row['id']==c['id'] and
              row['wavSha256']==c['audioSha256'].lower() and row['kind']==c['kind']
              and row['positive'] is c['kind'].startswith('pos') and row['target']==c['target']
              and row['scene']==c.get('scene',c['kind'].split('_',1)[-1]), 'Pair metadata')
        check(unsigned(row['audio_ms']) and unsigned(row['input_ms']) and unsigned(row['i'])
              and row['audio_ms']==row['input_ms']+4200 and row['input_ms']>0, 'Padding')
        for a in ARMS:
            m=row[a]
            check(set(m)==set(KEEP),'Unexpected measurement')
            check_measurement(m, a == 'guard')
        # Android floors samples / 16 for milliseconds, but ceils samples / 800 for frames.
        # At an exact 50 ms boundary the last sub-millisecond tail can add one frame.
        duration = row['audio_ms']
        check((duration+49)//50 <= row['baseline']['frames'] == row['guard']['frames'] <= duration//50+1,
              'Frame count or paired duration differs')
    check(all(doc[k]==v for k,v in summarize(rows).items()),'Summary has changed')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--stage', choices=STAGES, default='holdout')
    p.add_argument('--folder', type=Path)
    p.add_argument('--pairs', type=int,help='Partial result only, count of complete paired blocks')
    target=p.add_mutually_exclusive_group(required=True)
    target.add_argument('--output', type=Path)
    target.add_argument('--verify', type=Path)
    args=p.parse_args()
    if args.output:
        if not args.folder:
            p.error('Supply the directory of captured logs with --folder')
        doc=score(args.folder,args.stage,args.pairs)
        audit(doc)
        args.output.write_text(json.dumps(doc,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    else:
        doc=read(args.verify)
        audit(doc)
    print('Verified',doc['device']['device'],doc['stage'],len(doc['rows']),'pairs')
    for k,group in doc['groups'].items():
        if k.startswith(('all/','scene/')):
            print(k,group['n'],*[group[a] for a in ARMS],'+',len(group['added']),'-',len(group['lost']))
    for a,r in doc['performance'].items():
        print(a,'total_ms',r['total_ms'],'PSS KiB',r['pss_kib'],'timeouts',r['timeouts'])
