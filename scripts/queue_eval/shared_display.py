"""Post-hoc counts for default visibility in the manual call check. Only synthetic views have text."""
import argparse
from collections import Counter
import json
from pathlib import Path
from recall import CONDITIONS, MANIFEST, OUTCOMES, audit, classify, spoken
from capture import replay
from report import check, indexed, read, digest


def shared(left,right):
    if len(left)!=1 or len(right)!=1:
        return ''
    a=left[0]
    b=right[0]
    if a==b:
        return a
    x=''.join(c for c in a if c.isdigit())
    y=''.join(c for c in b if c.isdigit())
    return x if x==y else ''


def calculate(path,kotlin=False):
    source=read(path)
    audit(source,kotlin)
    views=indexed(source['rows'])
    totals={k:Counter({n:0 for n in OUTCOMES+('shownNonCall','spuriousTarget')}) for k in CONDITIONS}
    wrong={k:[] for k in CONDITIONS}
    proc=None
    try:
        if kotlin:
            proc=replay.kotlin()
            check('[unk]' in proc.stdout.readline(),'No Kotlin worker')
        for c in read(MANIFEST)['cases']:
            key=c['id']
            expected=spoken(c)
            for condition in CONDITIONS:
                row=views[key]['views'][condition]
                groups=row['identifiers']
                shown=shared(*groups)
                if proc:
                    out=replay.exchange(proc,'shared',*[','.join(g) for g in groups])
                    check(out==shown,'Kotlin reading does not match '+key)
                counts=totals[condition]
                if expected:
                    label=classify(expected,{shown} if shown else set())
                    counts[label]+=1
                    if label=='other':
                        wrong[condition].append(dict(id=key,expected=expected,shown=shown))
                elif shown:
                    counts['shownNonCall']+=1
                if c['target']==shown and c['kind']!='positive':
                    counts['spuriousTarget']+=1
    finally:
        if proc:
            proc.stdin.close()
            proc.wait()
    return dict(readingsSha256Lf=digest(path),counts=totals,wrong=wrong)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--readings',type=Path,required=True)
    p.add_argument('--output',type=Path,required=True)
    a=p.parse_args()
    report=calculate(a.readings,True)
    print(report['counts'])
    a.output.write_text(json.dumps(report,indent=2)+'\n',encoding='utf8')
