"""Consent-required loudspeaker test. Never grants permissions. No audio or primary transcript is exported."""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import statistics
import re
import wave

from paired_phone import ROOT, PACKAGE, phone, identity, check, read

SAMPLES = ROOT/'app/src/main/assets/demo_clips'
CLIPS = ['control_a38','control_a380','control_b38','a38_noisy','control_38']
LABELS = {'control_a38','a38_noisy'}
SCHEDULE = [('a1',False,CLIPS), ('b1',True,CLIPS), ('b2',True,CLIPS[::-1]), ('a2',False,CLIPS[::-1])]
ATTRS = ('decision','stream','path','capture_ms','input_type','max_dbfs','floor_dbfs','clipped',
         'cues','high','review','total_ms','stream_ms','review_ms','first_input_ms','pss_kib',
         'active','frames','max_frame_ms')


def config(strict):
    return dict(mode='nearfield',targets='A38',first='0',count='5',
                strictQueue=str(strict).lower(),letterReview='false')


def commands(folder,adb,serial):
    for name,strict,clips in SCHEDULE:
        paths=[SAMPLES/(clip+'.wav') for clip in clips]
        for p in paths:
            with wave.open(str(p),'rb') as w:
                check(w.getnframes()/w.getframerate()<5,'Clip exceeds capture time')
        yield name,dict(adb=adb,transport='serial:'+serial,package=PACKAGE,output=folder/(name+'.jsonl'),
                        inst_args=config(strict),clips=paths,scale=1.0)


def run(args):
    check(args.consent,'Permission from all people in earshot is required before recording')
    folder=args.folder
    check(not folder.exists(),'Choose an empty new folder. Do not repeat speaker trials without authorization.')
    device=identity(args,'serial:'+args.serial)
    plans=list(commands(folder,args.adb,args.serial))
    folder.mkdir(parents=True)
    (folder/'device.json').write_text(json.dumps(device,indent=2)+'\n',encoding='utf8')
    for name,opts in plans:
        print('Starting',name,flush=True)
        phone.run_instrument(**opts)
        print('Finished',name,flush=True)


def collect(folder):
    device=read(folder/'device.json')
    rows=[]
    for name,strict,clips in SCHEDULE:
        events=list(map(json.loads,(folder/(name+'.jsonl')).read_text(encoding='utf8').splitlines()))
        check(events[0]['event']=='begin' and events[-1]['event']=='end','Incomplete run')
        statuses = [r['text'] for r in events if r.get('text','').startswith('INSTRUMENTATION_CODE:')]
        check(statuses==['INSTRUMENTATION_CODE: -1'],'Bad instrumentation')
        phases = ('play','speaker_start','speaker_finish','result')
        check([(r['event'],r['i']) for r in events if r.get('event') in phases]
              ==[(phase,i) for i in range(len(clips)) for phase in phases], 'Interleaved playbacks')
        phone.validate_result(config(strict),events,'INSTRUMENTATION_CODE: -1',0)
        ready=next(e for e in events if e['event']=='ready')
        check(all(ready[k]==device[k] for k in ('model','api','abi')) and ready['package']==PACKAGE,'Wrong device')
        check(ready['mode']=='nearfield' and ready['strictQueue'] is strict and ready['letterReview'] is False, 'Policy')
        starts=[r for r in events if r['event']=='speaker_start']
        finishes=[r for r in events if r['event']=='speaker_finish']
        captures=[r for r in events if r['event']=='result']
        check(len(starts)==len(finishes)==len(captures)==len(clips),'Wrong count')
        for i,(start,finish,r,clip) in enumerate(zip(starts,finishes,captures,clips)):
            h=sha256((SAMPLES/(clip+'.wav')).read_bytes()).hexdigest()
            check(start['sha256'].lower()==h and start['clip']==clip and start['scale']==1.0,'Wrong stimulus')
            check(start['i']==finish['i']==r['i']==i and r['targets']==['A38'] and r['mode']=='nearfield','Trial mismatch')
            check('primary' not in r and not r['letterReview'],'Unexpected transcript or mode')
            check(r['audio_ms']==7000 and r['input_ms']==7000 and finish['play_ms']>0,'Capture length')
            rows.append(dict(block=name,strict=strict,order=i,clip=clip,positive=clip in LABELS,wavSha256=h,
                             speaker_ms=finish['play_ms'],**{k:r[k] for k in ATTRS}))
    return dict(device={k:device[k] for k in ('model','api','abi','apkSha256','device')},
                target='A38',uniqueSourceClips=len(CLIPS),summary=summarize(rows),rows=rows)


def summarize(rows):
    summary={}
    for name,strict in [('baseline',False),('guard',True)]:
        subset=[r for r in rows if r['strict']==strict]
        summary[name]={}
        for label,value in [('positive',True),('negative',False)]:
            summary[name][label]=dict(Counter(r['decision'] for r in subset if r['positive']==value))
        summary[name]['clippedSamples']=sum(r['clipped'] for r in subset)
        summary[name]['captureMedianMs']=statistics.median(r['capture_ms'] for r in subset)
        summary[name]['quietOrLowContrast']=[r['block']+'/'+r['clip'] for r in subset
                                              if r['max_dbfs'] - r['floor_dbfs']<6 or r['max_dbfs'] < -55]
    return summary


def audit(doc):
    """Recompute the de-identified table using packaged source WAVs. No mic or ADB."""
    check(set(doc)=={'device','target','uniqueSourceClips','summary','rows'}, 'Unexpected top-level field')
    check(set(doc['device'])=={'model','api','abi','apkSha256','device'} and
          re.fullmatch('[a-f0-9]{64}',doc['device']['apkSha256']), 'Device metadata')
    rows=doc['rows']
    check(doc['target']=='A38' and doc['uniqueSourceClips']==len(set(CLIPS)), 'Coverage')
    expected=[(block,strict,i,clip) for block,strict,clips in SCHEDULE for i,clip in enumerate(clips)]
    check(len(rows)==len(expected),'Missing or repeated trials')
    for r,(block,strict,i,clip) in zip(rows,expected):
        check(set(r)=={'block','strict','order','clip','positive','wavSha256','speaker_ms',*ATTRS},
              'Unexpected exported field')
        check((r['block'],r['order'],r['clip'])==(block,i,clip) and r['strict'] is strict
              and r['positive'] is (clip in LABELS),'Trial order or label')
        check(sha256((SAMPLES/(clip+'.wav')).read_bytes()).hexdigest()==r['wavSha256'], 'Audio source')
        check(all(type(r[k]) is int and r[k]>=0 for k in
                  ('cues','high','review','clipped','stream_ms','review_ms','total_ms')) and
              r['total_ms']==r['stream_ms']+r['review_ms'] and r['pss_kib']>0 and
              r['capture_ms']>0 and r['speaker_ms']>0 and r['clipped']<=112000 and
              0<=r['active']<=r['frames']==140 and r['max_frame_ms']>=0,'Timing or count')
        check(all(-91<=r[k]<=0 for k in ('floor_dbfs','max_dbfs')), 'Invalid dBFS')
        stream='AUTO' if r['cues']+r['high'] else 'REVIEW' if r['review'] else 'MISS'
        check(r['stream']==stream and (r['path']=='none' or stream=='MISS') and
              r['decision']==(stream if r['path'] in ('none','timeout') else 'REVIEW'),'Decision')
    check(summarize(rows)==doc['summary'],'Summary changed')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    action=p.add_subparsers(dest='action',required=True)
    live=action.add_parser('run',help='20 speaker playbacks and microphone captures, with permission only')
    live.add_argument('--serial',required=True)
    live.add_argument('--adb',default='adb')
    live.add_argument('--apk',required=True,type=Path)
    live.add_argument('--folder',type=Path,required=True)
    live.add_argument('--consent',action='store_true',help='Confirm that playback and microphone access are authorized')
    calc=action.add_parser('score')
    calc.add_argument('--folder',type=Path,required=True)
    calc.add_argument('--output',type=Path,required=True)
    verify=action.add_parser('verify',help='Recompute an exported 20-trial report offline')
    verify.add_argument('file',type=Path)
    args=p.parse_args()
    if args.action=='run':
        run(args)
    else:
        result=collect(args.folder) if args.action=='score' else read(args.file)
        audit(result)
        if args.action=='score':
            args.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
        print(json.dumps(result['summary'],ensure_ascii=False,indent=2))
