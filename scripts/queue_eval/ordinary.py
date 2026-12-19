"""OpenSLR 68. Read local archive, select deterministically, keep only anonymous decision counts."""
import argparse
from collections import Counter, defaultdict
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import re
import tarfile
import wave

from score import evaluate, replay, read
from report import indexed, check, digest

SKIP = re.compile(r'取餐|叫号|排队|排号|顾客|自提|诊室|就诊|门诊|请.*号|取件|候诊|凭号|领餐')
NUMBERS = re.compile('[0-9]|[零〇幺一二两三四五六七八九十百千万亿]{2,}')
TARGETS = ('A38','B72','D47','H95','208','36')


def sha(value):
    return hashlib.sha256(value).hexdigest()


def order(name):
    return sha(('EchoGuard-v1/'+name).encode('utf8'))


def inspect(source):
    # No extraction of arbitrary archive member paths.
    files,transcripts={},{}
    with tarfile.open(source,'r|gz') as arc:
        for member in arc:
            if not member.isfile():
                continue
            filename=PurePosixPath(member.name).name
            if filename.upper()=='TRANS.TXT':
                lines=arc.extractfile(member).read().decode('utf-8-sig').splitlines()
                for line in lines:
                    cols=line.strip().split(maxsplit=2)
                    if len(cols)!=3 or not cols[0].endswith('.wav'):
                        continue
                    key=PurePosixPath(cols[0]).name
                    check(key not in transcripts,'Duplicate transcript')
                    transcripts[key]=(cols[1],cols[2])
            if filename.endswith('.wav') and 32000<=member.size<=260096:
                check(filename not in files,'Duplicate file')
                b=arc.extractfile(member).read()
                with wave.open(io.BytesIO(b),'rb') as w:
                    if w.getparams()[:3]!=(1,2,16000) or not (16000<=w.getnframes()<=128000):
                        continue
                    check(len(w.readframes(w.getnframes()))==2*w.getnframes(),'Truncated WAV')
                    files[filename]=(sha(b),w.getnframes())
    check(files and transcripts and set(files).issubset(transcripts),'Transcript index mismatch')
    return files,transcripts


def prepare(source,folder):
    check(not folder.exists(), 'Choose a new local output folder')
    files,labels=inspect(source)
    print('Indexed',len(labels),'utterances;',len(files),'in the duration and format range')
    seen=set()
    groups=defaultdict(list)
    for name in sorted(files,key=order):
        speaker,text=labels[name]
        normalized=''.join(text.split())
        wav_hash,length=files[name]
        if not normalized or SKIP.search(normalized) or wav_hash in seen:
            continue
        seen.add(wav_hash)
        kind='digits' if NUMBERS.search(normalized) else 'other'
        groups[(speaker,kind)].append(name)
    speakers=sorted({s for s,_ in groups},key=order)
    selected={}
    for idx,s in enumerate(speakers):
        for kind in ('digits','other'):
            for name in groups[(s,kind)][:12]:
                key='p%04d'%(len(selected)+1)
                selection=dict(id=key,anonymousGroup='g%03d'%(idx+1),kind=kind,
                    audioFile=key+'.wav',audioSha256=files[name][0],samples=files[name][1])
                selected[name]=selection
    check(len(selected)>0,'Empty sample selection')
    folder.mkdir(parents=True)
    with tarfile.open(source,'r|gz') as arc:
        for member in arc:
            if not member.isfile():
                continue
            name=PurePosixPath(member.name).name
            if name in selected:
                data=arc.extractfile(member).read()
                row=selected[name]
                check(sha(data)==row['audioSha256'],'Input changed')
                path=folder/row['audioFile']
                with path.open('xb') as f:
                    f.write(data)
    check(len(list(folder.glob('*.wav')))==len(selected),'Incomplete archive')
    h=hashlib.sha256()
    with source.open('rb') as stream:
        while data:=stream.read(1024*1024):
            h.update(data)
    manifest=dict(archiveSha256=h.hexdigest(),dataset='SLR68 dev_set.tar.gz',targets=TARGETS,
        transcriptRows=len(labels),durationMatched=len(files),eligible=len(seen),
        speakers=len(speakers),cases=list(selected.values()))
    (folder/'selection.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf8')
    print('Selected',len(selected),'files',len(speakers),'speakers',Counter(r['kind'] for r in selected.values()))


def aggregate(rows):
    result=dict(files=len(rows),speakers=len({r['anonymousGroup'] for r in rows}),
               seconds=sum(r['samples'] for r in rows)/16000)
    for arm in ('baseline','guard','letters'):
        result[arm]={'anyPrompt':sum(any(d[arm]['result']!='MISS' for d in r['trials'].values()) for r in rows),
                     'anyAuto':sum(any(d[arm]['result']=='AUTO' for d in r['trials'].values()) for r in rows),
                     'counts':{t:dict(Counter(r['trials'][t][arm]['result'] for r in rows)) for t in TARGETS}}
    for mode in ['guard','letters']:
        def had(r,key):
            return any(d[key]['result']!='MISS' for d in r['trials'].values())
        result[mode]['added']=[r['id'] for r in rows if had(r,mode) and not had(r,'baseline')]
        result[mode]['removed']=[r['id'] for r in rows if not had(r,mode) and had(r,'baseline')]
    return result


def audit(selection, report):
    """Verify indices, permitted public columns and denominators without access to any speech."""
    plan=read(selection)
    check(report['selectionSha256Lf']==digest(selection), 'Selection file changed')
    check(tuple(plan['targets'])==TARGETS,'Task list mismatch')
    expected=indexed(plan['cases'])
    rows=report['rows']
    check(list(expected)==list(indexed(rows)), 'Missing or reordered file')
    for row in rows:
        original=expected[row['id']]
        check(set(row)=={'id','anonymousGroup','kind','samples','trials'} and
              all(row[k]==original[k] for k in ('anonymousGroup','kind','samples')), 'Unexpected row')
        check(set(row['trials'])==set(TARGETS), 'Missing task')
        for trial in row['trials'].values():
            check(set(trial)=={'baseline','guard','letters'}, 'Missing decision')
            for entry in trial.values():
                check(set(entry)=={'result','path'} and entry['result'] in ('AUTO','REVIEW','MISS')
                    and entry['path'] in {'main','none','other','incomplete','dialect','denoise','consensus',
                                          'queue_pair','queue_retry','queue_prefix'}, 'Invalid result')
    check(report['groups']=={'all':aggregate(rows),**{k:aggregate([r for r in rows if r['kind']==k])
            for k in ('digits','other')}},'Summary mismatch')
    print('Verified',len(rows),'source files for',len(TARGETS),'separate targets')


def score(selection,rawfile,out):
    plan=read(selection)
    data=read(rawfile)
    raw=indexed(data['rows'])
    check(tuple(plan['targets'])==TARGETS and list(raw)==list(indexed(plan['cases'])),'Wrong batch')
    proc=replay.kotlin()
    rows=[]
    try:
        check(proc.stdout.readline().strip().split('\t')==data['vocabulary'],'Wrong vocabulary')
        for c in plan['cases']:
            r=raw[c['id']]
            check(c['samples']==r['samples'] and c['audioSha256']==r['sha256'],'Wrong file')
            trials={}
            for target in TARGETS:
                pair=evaluate(proc,r,target,letters=True)
                trials[target]={k:{'result':v['result'],'path':v['path']} for k,v in pair.items()
                                if k in ('baseline','guard','letters')}
            rows.append(dict(id=c['id'],anonymousGroup=c['anonymousGroup'],kind=c['kind'],samples=c['samples'],
                             trials=trials))
    finally:
        proc.stdin.close()
        proc.wait()
    summary={'all':aggregate(rows),**{kind:aggregate([r for r in rows if r['kind']==kind]) for kind in ('digits','other')}}
    for k,s in summary.items():
        print(k,s['files'],s['seconds'],[(a,s[a]['anyPrompt'],s[a]['anyAuto']) for a in ('baseline','guard','letters')])
    # No source names, speaker IDs, reference text, transcripts or audio in the results.
    report=dict(selectionSha256Lf=digest(selection),modelHashes=data['modelHashes'],workers=data['workers'],
                groups=summary,rows=rows)
    audit(selection,report)
    out.write_text(json.dumps(report,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    commands=p.add_subparsers(dest='action',required=True)
    prep=commands.add_parser('prepare')
    prep.add_argument('--archive',type=Path,required=True)
    prep.add_argument('--folder',type=Path,required=True)
    calculate=commands.add_parser('score')
    calculate.add_argument('--selection',type=Path,required=True)
    calculate.add_argument('--observations',type=Path,required=True)
    calculate.add_argument('--output',type=Path,required=True)
    verify=commands.add_parser('verify')
    verify.add_argument('--selection',type=Path,required=True)
    verify.add_argument('--results',type=Path,required=True)
    args=p.parse_args()
    if args.action=='verify':
        audit(args.selection,read(args.results))
    elif args.action=='prepare':
        prepare(args.archive,args.folder)
    else:
        score(args.selection,args.observations,args.output)
