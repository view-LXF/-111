"""Compare the same stimuli across Android streamed and Windows full-clip evaluation.
No independence assumptions, confidence intervals or pooling across platforms.
"""
from collections import Counter, defaultdict
from pathlib import Path
import argparse
import json
from statistics import median
from report import check, indexed, load_all, read, ROOT
from android_score import audit

DATA = ROOT/'docs/experiments'


def summary(phone):
    audit(phone)
    check(phone['stage']=='holdout' and phone['complete'], 'Full holdout required')
    windows = indexed([r for r in load_all()[0] if r['run']=='unseen'])
    rows = phone['rows']
    check(list(windows)==[r['id'] for r in rows], 'Order')
    check(all(windows[r['id']]['sha']==r['wavSha256'] and windows[r['id']]['target']==r['target']
              for r in rows), 'Unpaired audio or tasks')

    def describe(selected):
        byTarget = defaultdict(list)
        table = Counter()
        bothMissed = []
        changes = []
        for row in selected:
            key = row['id']
            before = row['baseline']['decision']
            after = row['guard']['decision']
            desktop = windows[key]['guard']['result']
            table[desktop+'>'+after] += 1
            byTarget[row['target']].append((int(before!='MISS'),int(after!='MISS')))
            if after==desktop=='MISS':
                bothMissed.append(key)
            if after!=desktop:
                changes.append(dict(id=key,desktop=desktop,phone=after))
        record = dict(n=len(selected),targets=len(byTarget),desktopToAndroidStrict=dict(table),
                      changed=changes,bothSilent=bothMissed)
        check(len(byTarget)==36 and len(set(map(len,byTarget.values())))==1,'Unbalanced targets')
        before = {k:sum(a for a,b in v) for k,v in byTarget.items()}
        after = {k:sum(b for a,b in v) for k,v in byTarget.items()}
        delta = {k:after[k]-before[k] for k in byTarget}
        def hist(data):
            return {str(k):v for k,v in sorted(Counter(data).items())}
        record.update(androidBaselinePromptsPerTarget=hist(before.values()),
                      androidStrictPromptsPerTarget=hist(after.values()),
                      androidPairedDelta=hist(delta.values()),
                      lostTargets=[k for k,v in delta.items() if v<0],
                      neverPrompted=[k for k,v in after.items() if not v])
        return record

    def resources(arm):
        perf = phone['performance'][arm]
        return dict(blockInitMs=[r['init_ms'] for r in phone['runs'] if r['policy']==arm],
                    reviewWhenNeededMs=median(x[arm]['review_ms'] for x in rows if x[arm]['stream']=='MISS'),
                    streamMs=perf['stream_ms'],endPssKiB=perf['pss_kib'],
                    slowestFrameMs=perf['max_frame_ms'],
                    reviewPaths=perf['paths'],unpacedRatio=perf['unpacedStreamRatio'])
    return dict(positives=describe([x for x in rows if x['positive']]),
                negatives=describe([x for x in rows if not x['positive']]),
                resources={k:resources(k) for k in ('baseline','guard')})


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,default=DATA/'android-pairs/holdout.json')
    parser.add_argument('--output',type=Path)
    args=parser.parse_args()
    doc=summary(read(args.input))
    if args.output:
        args.output.write_text(json.dumps(doc,ensure_ascii=False,indent=2)+'\n', encoding='utf8')
    for label in ('positives','negatives'):
        print(label)
        for key,v in doc[label].items():
            if key not in {'changed','bothSilent','neverPrompted'}:
                print(' ',key,v)
        print('  both silent',len(doc[label]['bothSilent']))
    print(doc['resources'])
