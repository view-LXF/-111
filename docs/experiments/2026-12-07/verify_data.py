"""Offline audit of the published experiment data; does not run Android ASR."""
import hashlib
import json
import re
import wave
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent

def read(name):
    return json.loads((ROOT / name).read_text(encoding='utf-8'))

def require(condition, message):
    if not condition:
        raise ValueError(message)

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest().upper()

def main():
    files = read('file-manifest.json')['files']
    actual = {p.relative_to(ROOT).as_posix() for p in ROOT.rglob('*') if p.is_file()}
    require(actual == set(files) | {'file-manifest.json'}, 'Unexpected or missing bundle file')
    for name, metadata in files.items():
        p = (ROOT / name).resolve()
        require(p.is_relative_to(ROOT), 'Path outside bundle')
        require(p.stat().st_size == metadata['bytes'], 'File size mismatch: ' + name)
        require(digest(p) == metadata['sha256'], 'File hash mismatch: ' + name)
    manifest = read('stimulus-manifest.json')
    plan = manifest['trialPlan']
    stimuli = {s['sha256']: s for s in manifest['stimuli']}
    require(len(stimuli) == manifest['distinctWaveFiles'] == 18, 'Distinct WAV count')
    require(len(plan) == manifest['playbackTrials'] == 27, 'Playback trial count')
    require(manifest['distinctVoiceCountVerified'] is False, 'Voice count must remain unverified')
    require(manifest['alreadyConsumedForDevelopment'] is True, 'Dataset reuse must be disclosed')
    plan_by_id = {c['id']: c for c in plan}
    require(len(plan_by_id) == 27, 'Duplicate trial ID')
    grouped = defaultdict(list)
    for c in plan:
        require(c['stimulusSha256'] in stimuli, 'Unknown trial stimulus')
        grouped[c['stimulusSha256']].append(c['id'])
    require(sum(len(ids) > 1 for ids in grouped.values()) == 9, 'Duplicate group count')
    for sha256, s in stimuli.items():
        require(digest(ROOT / s['file']) == sha256, 'Stimulus digest')
        require(set(s['caseIds']) == set(grouped[sha256]), 'Stimulus-to-trial map')
        with wave.open(str(ROOT / s['file']), 'rb') as audio:
            require((audio.getframerate(), audio.getnchannels(), audio.getsampwidth()) == (16000, 1, 2), 'WAV format')
            require(audio.getnframes() == s['frames'], 'WAV frame count')
    run = read('rc1-acoustic-trials.json')
    summary = read('rc1-audited-summary.json')
    require([c['id'] for c in run['cases']] == [c['id'] for c in plan], 'Original playback order')
    valid = []
    for c in run['cases']:
        require(c['phaseMetadataRecorded'], 'Missing phase metadata in scored trial')
        require(c['expected'] == plan_by_id[c['id']]['expected'], 'Expected class mismatch')
        require(c['stimulusSha256'] == plan_by_id[c['id']]['stimulusSha256'], 'Stimulus mismatch')
        observed = [o for o in c['observations'] if o['phase'] in ('playback', 'after')]
        outcome = 'AUTO' if any(o['automaticTargetAlert'] for o in observed) else 'REVIEW' if any(o['reviewTargetAlert'] for o in observed) else 'NO_ALERT'
        require(outcome == c['observed'], 'Alert classification: ' + c['id'])
        before = [o['rmsDbfs'] for o in c['observations'] if o['phase'] == 'before' and o['rmsDbfs'] is not None]
        during = [o['rmsDbfs'] for o in c['observations'] if o['phase'] == 'playback' and o['rmsDbfs'] is not None]
        baseline = before[-1] if before else None
        peak = max(during) if during else None
        delivered = baseline is not None and peak is not None and peak - baseline >= 6
        require(c['delivery']['baselineDbfs'] == baseline and c['delivery']['duringPeakDbfs'] == peak, 'Delivery levels')
        require(c['delivery']['screen'] == ('LEVEL_RISE_OBSERVED' if delivered else 'UNCONFIRMED'), 'Delivery screen')
        require(c['validity'] == ('DELIVERY_SCREEN_PASSED' if delivered else 'INCONCLUSIVE_DELIVERY'), 'Validity')
        if delivered:
            valid.append(c)
    require(len(valid) == summary['deliveryScreenPassed'] == 17, 'Delivered trial count')
    require({c['id'] for c in run['cases'] if c not in valid} == set(summary['inconclusiveDelivery']), 'Inconclusive IDs')
    require(len(summary['inconclusiveDelivery']) == 10, 'Inconclusive count')
    for group in summary['groups']:
        selected = [c for c in run['cases'] if c['expected'] == group['expected']]
        screened = [c for c in valid if c['expected'] == group['expected']]
        for rows, key in ((selected, 'all'), (screened, 'deliveryScreenPassed')):
            counts = Counter(c['observed'] for c in rows)
            require(group[key] == dict(total=len(rows), **{k: counts[k] for k in ('AUTO', 'REVIEW', 'NO_ALERT')}), 'Group counts')
        require(group['distinctSourceFiles'] == len({c['stimulusSha256'] for c in selected}), 'Unique source count')
    require(summary['populationAccuracyEstimated'] is False and summary['populationConfidenceIntervalsWithdrawn'] is True, 'Inference correction')
    builds = read('candidate-builds.json')
    receipt = builds['nativeUpgradeReceipt']
    require(builds['applicationCodeChangedByThisPr'] is False and builds['testedSourcesIncludedInPr'] is False, 'Source scope')
    for key in ('rc1UnitTests', 'rc2UnitTests'):
        require(builds[key] == {'tests': 122, 'failures': 0, 'errors': 0, 'skipped': 0}, 'Candidate unit-test counts')
    require(run['apkSha256'].lower() == receipt['artifacts']['rc1']['apkSha256'].lower(), 'rc1 identity')
    for name, changed in receipt['entryChanged'].items():
        require(changed == (receipt['artifacts']['rc1']['entries'][name] != receipt['artifacts']['rc2']['entries'][name]), 'Native/model hash comparison')
    stable = read('rc2-locked-stability.json')
    require(stable['apkSha256'].lower() == receipt['artifacts']['rc2']['apkSha256'].lower(), 'rc2 identity')
    require(stable['status'] == 'COMPLETED' and stable['observedDurationSeconds'] == 605, 'Short stability duration')
    require(len(stable['checks']) == 20 and len(stable['playbacks']) == 15, 'Stability observation counts')
    require(stable['sameProcessAtEnd'], 'Stability process continuity')
    for c in stable['checks']:
        require(all(c[k] for k in ('sameProcessAsStart', 'microphoneServicePresent', 'foregroundService', 'activeMicrophoneNotSilenced')), 'Stability heartbeat')
        require(c['wakefulness'] in ('mWakefulness=Asleep', 'mWakefulness=Dozing'), 'Screen-lock condition')
    for p in stable['playbacks']:
        require(p['sha256'] == plan_by_id[Path(p['sample']).stem]['stimulusSha256'], 'Stability stimulus')
    require(stable['historicalCrashProvenFixed'] is False and stable['batteryConsumptionMeasured'] is False, 'Stability limits')
    crash = read('rc1-native-crash.json')
    require(crash['status'] == 'FAILED_NATIVE_STABILITY' and crash['processUptimeSeconds'] == 108 and crash['signal'] == 'SIGABRT', 'Crash evidence summary')
    human = read('unscored-followups.json')['rc2OwnerSpokenTrial']
    require(not human['operatorConfirmedOneUtterance'] and human['result'] == 'UNSCORED', 'Unconfirmed speech must not be a miss')
    for c in read('development-acoustic-observations.json')['cases']:
        if not c['phaseMetadataRecorded']:
            require(c['observed'] == 'UNSCORED', 'Legacy phase omission must not be scored')
    direct = read('development-direct-model-comparison.json')
    for model in direct['models']:
        require({r['sha256'] for r in model['rows']} == set(stimuli), 'Direct-file model input scope')
        positives = [r for r in model['rows'] if r['expected'] == 'AUTO']
        require(len(positives) == model['positiveDistinctWavs'] == 8, 'Model positive sample count')
        require(sum(r['completeA38'] for r in positives) == model['completeA38InPositives'] == 5, 'Model complete-code count')
    forbidden = {'texts', 'appAudio', 'appPid', 'initialPid', 'finalPid', 'uid', 'serial', 'deviceSerial', 'fingerprint', 'inputSha256', 'password', 'pin', 'token'}
    def inspect(value, name):
        if isinstance(value, dict):
            require(not (set(value) & forbidden), 'Private metadata key in ' + name)
            for v in value.values():
                inspect(v, name)
        elif isinstance(value, list):
            for v in value:
                inspect(v, name)
        elif isinstance(value, str):
            require(not re.search(r'\b[A-Za-z]:[\\/]|/data/(?:app|user)/|/sdcard/|\bgh[oprsu]_[A-Za-z0-9]{20,}', value), 'Private path or credential in ' + name)
    for name in actual:
        if name.endswith('.json'):
            inspect(read(name), name)
    print('VALIDATION_OK: 27 trials, 18 distinct synthetic WAVs, 9 duplicate groups, 17 delivery-screen passes, 10 inconclusive trials; rc2 short stability 605s/20 checks/15 playbacks; human trial UNSCORED.')
    print('This validates exported data consistency, not ASR performance or national competition acceptance.')

if __name__ == '__main__':
    main()
