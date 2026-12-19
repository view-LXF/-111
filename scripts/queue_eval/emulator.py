"""Recheck the API 35 emulator runs. Never export host paths, serials, times or free-form logs."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re

from report import check
from shared_display import shared

SEQUENCE = ['subsystems','quiet-wait','notification-actions','quiet-wait','notification-actions','quiet-wait']
STOP = ['pause','remove','disable','expire','notification']
TESTS = ['control_a38','control_a380','a38_noisy','control_b38','control_38','zero']
KEYS = dict(MILK_TEA_RECEIPT=['A38'], RAILWAY_TICKET=['上海站','南京南站','12B检票口','G7012'],
            HOSPITAL_QUEUE=['B106'])
KINDS = {'quiet-wait':'quiet_wait_result','notification-actions':'action_result','subsystems':'subsystems_result'}


def keep(d,names):
    return {name:d[name] for name in names.split()}


def clean(name,row):
    if name=='quiet-wait':
        return {'runs':[keep(r,'reason ready_ms stop_observed_ms continuedAfterFirst resumedAfterClear '
                             'stopped bufferEmpty notificationGone staleFrameRejected') for r in row['runs']]}
    if name=='notification-actions':
        return keep(row,'source events uniquePendingIntents staleActionRejected completedOnlyCurrent feedbackCount '
                        'noLiveCaptions silentPolicy')
    extra=' shared details' if 'shared' in row['manualCheck'][0] else ''
    return {
        'ticketOcr':[keep(s,'sampleType elapsedMs matchedExpected exactCandidates candidateKeywords candidateCategories')
                     for s in row['ticketOcr']],
        'pairingAndCrypto':keep(row['pairingAndCrypto'],'displayCodeFormatOk uriParsedHostOk uriParsedCodeOk '
            'roundtripTrials roundtripPassed roundtrip50Ms firstDecodeOk replayRejected tamperRejected expiredRejected'),
        'sensorsAndPocketFilter':keep(row['sensorsAndPocketFilter'],'pocketSimulationSwitched pocketSimulationRestored '
            'filterCutoffHz attenuation60HzDb gain1000HzDb'),
        'ringBufferAndReplay':keep(row['ringBufferAndReplay'],'eventGenerated hasCachedAudio audioDurationSec '
            'ringBufferKb diskRecordingCount privateDirAudioFiles replayTriggered replayStoppedCleanly'),
        'manualCheck':[keep(s,'source elapsedMs windowMs signal main aux auxUsed noSideEffects'+extra) for s in row['manualCheck']]
    }


def capture(folder,apk,revision):
    result=[]
    for seq,name in enumerate(SEQUENCE,1):
        lines=(folder/f'{seq}-{name}.jsonl').read_text('utf-8-sig').splitlines()
        records=[json.loads(line) for line in lines]
        check([r['event'] for r in records]==['begin','ready','screen',KINDS[name],'resources','instrument',
              'instrument','end'] and records[-2]['text']=='INSTRUMENTATION_CODE: -1', 'Incomplete suite')
        info=records[1]
        check(info['package']=='com.echoguard.app.experiment' and info['mode']==name.replace('-','_') and
              info['abi']=='x86_64' and info['api']==35 and info['strictQueue'] and not info['letterReview'],
              'Expected isolated experimental x86_64 build')
        result.append(dict(suite=name,initMs=info['init_ms'],data=clean(name,records[3]),
            resources=keep(records[4],'uid_rx_bytes uid_tx_bytes process_cpu_ms wall_duration_ms end_pss_kib')))
    with apk.open('rb') as stream:
        digest=sha256()
        while buf:=stream.read(1048576):
            digest.update(buf)
    return dict(api=35,abi='x86_64',revision=revision,apkSha256=digest.hexdigest(),runs=result,summary=summary(result))


def summary(runs):
    check([r['suite'] for r in runs]==SEQUENCE,'Changed run order')
    stops=[]
    stats=[]
    for row in runs:
        check(set(row) == {'suite','initMs','data','resources'} and
              type(row['initMs']) is int, 'Unexpected Android run fields')
        name=row['suite']
        r=row['data']
        check(clean(name,r)==r,'Unexpected columns')
        m=row['resources']
        check(set(m)=={'uid_rx_bytes','uid_tx_bytes','process_cpu_ms','wall_duration_ms','end_pss_kib'}
              and all(type(x) is int and x>=0 for x in m.values()) and
              min(row['initMs'],m['process_cpu_ms'],m['wall_duration_ms'],m['end_pss_kib'])>0, 'Measurements')
        stats.append(m)
        if name=='quiet-wait':
            check([v['reason'] for v in r['runs']]==STOP,'Missing stop')
            for v in r['runs']:
                check(all(v[k] is True for k in ('continuedAfterFirst','resumedAfterClear','stopped',
                      'bufferEmpty','notificationGone','staleFrameRejected')), 'Transition failed')
                check(v['ready_ms']>=0 and v['stop_observed_ms']>=0, 'Missing timing')
                stops.append(v['stop_observed_ms'])
        elif name=='notification-actions':
            check(r['source']=='bundled_a38' and r['events']==3 and r['feedbackCount']==1 and
                  all(r[k] is True for k in ('uniquePendingIntents','staleActionRejected','completedOnlyCurrent',
                      'noLiveCaptions','silentPolicy')), 'Action failed')
        else:
            check([v['sampleType'] for v in r['ticketOcr']]==list(KEYS), 'Ticket set')
            for t in r['ticketOcr']:
                expected=KEYS[t['sampleType']]
                kind='STATION_GATE' if len(expected)>1 else 'QUEUE_NUMBER'
                check(t['elapsedMs']>0 and sorted(t['candidateKeywords'])==sorted(expected) and
                      t['candidateCategories']==[kind]*len(expected) and t['exactCandidates'] and t['matchedExpected'],
                      'Extra, missing or wrongly classified OCR identifiers')
            pairing=r['pairingAndCrypto']
            check(pairing['roundtripTrials']==pairing['roundtripPassed']==50 and
                  all(v is True for k,v in pairing.items() if not k.startswith('roundtrip')), 'Round trip failed')
            sense=r['sensorsAndPocketFilter']
            check(sense['pocketSimulationSwitched'] and sense['pocketSimulationRestored'] and
                  sense['filterCutoffHz']==200 and sense['attenuation60HzDb']<-12 and abs(sense['gain1000HzDb'])<1,
                  'Pocket or filter failure')
            ring=r['ringBufferAndReplay']
            check(ring['diskRecordingCount']==ring['privateDirAudioFiles']==0 and 0<ring['audioDurationSec']<=15
                  and all(ring[k] for k in ('eventGenerated','hasCachedAudio','replayTriggered',
                      'replayStoppedCleanly')), 'Replay or file count')
            check([t['source'] for t in r['manualCheck']]==TESTS,'Missing manual reading')
            for t in r['manualCheck']:
                check(t['noSideEffects'] and t['signal'] in ('PRESENT','LOW','ZERO') and
                      0<t['windowMs']<=7000 and 0<=t['elapsedMs']<15000 and
                      all(re.fullmatch('[A-Z]?[0-9]{2,5}',word) for word in t['main']+t['aux']),'Read-back fields')
                if 'shared' in t:
                    check(t['shared']==shared(t['main'],t['aux']),'Default visibility')
                    codes=set(t['main']+t['aux'])
                    check(t['details']==(bool(codes) and (len(codes)>1 or not t['shared'])),'Details disclosure')
                if t['source']=='zero':
                    check(not t['main'] and not t['aux'] and t['signal']=='ZERO','Silence fixture')
    return dict(stopChecks=len(stops),minStopMs=min(stops),maxStopMs=max(stops),
                totalRx=sum(x['uid_rx_bytes'] for x in stats),totalTx=sum(x['uid_tx_bytes'] for x in stats),
                largestEndPssKiB=max(x['end_pss_kib'] for x in stats))


def audit(doc):
    check(set(doc)=={'revision','apkSha256','api','abi','runs','summary'},'Unexpected emulator fields')
    check(re.fullmatch('[0-9a-f]{7,40}',doc['revision']) and re.fullmatch('[0-9a-f]{64}',doc['apkSha256'])
          and doc['api']==35 and doc['abi']=='x86_64','Build metadata')
    check(doc['summary']==summary(doc['runs']), 'Aggregate mismatch')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--folder',type=Path,required=True)
    p.add_argument('--apk',type=Path,required=True)
    p.add_argument('--revision',required=True)
    p.add_argument('--output',type=Path,required=True)
    args=p.parse_args()
    data=capture(args.folder,args.apk,args.revision)
    audit(data)
    print(data['summary'])
    args.output.parent.mkdir(parents=True,exist_ok=True)
    args.output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n','utf8')
