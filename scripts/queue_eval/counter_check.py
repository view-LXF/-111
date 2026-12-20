"""Contrast customer calls and service counters with identical numbers. No live audio."""
import argparse
from collections import Counter
import csv
import json
from pathlib import Path
import subprocess

from build_holdout import VOICES, ROOT, read as read_pcm, sha, spoken
from report import check, digest, indexed, read
from score import evaluate, replay


DATA = ROOT / 'docs/experiments/counter-check'
LETTERS = 'ABDH'
SUFFIXES = {'initial': ('32', '71', '274', '615'), 'followup': ('79', '356'), 'challenge': ('53', '482')}
SIZES = {'initial': (88, 168), 'followup': (90, 150), 'challenge': (114, 174)}
# Immutable historical outputs. The current rules are independently rerun by verify_all --kotlin.
REFERENCES = {
    'challenge': {
        'bd7644a': 'e8ab3e10c336322444d5ce79dc58afa4eff7671690f4be477c08d8758bbdc776',
    },
    'initial': {
        'bd7644a': '30e14792611addf1e9f3b5c78970f0c30e5f358970642072e0fdb90d08069c69',
        'ac2159e': 'c08601e09d5136324b05646cfd4fd8cff561418fcc0651b0d9254a5acc6e9aae',
        '93c68c9': '8c0a2a802ae0a0f96a470ec9faa38a2ad5a3e1c791a2736f046e2168c187aaf1',
    },
    'followup': {
        'bd7644a': '85b2f6081e60e8a3c17412bac4c5c35301d6045f7f95aa70f6fa44763f7f8919',
        'ac2159e': 'e66ed0d49f28a87fdde707b568bff482674b92a4e3d0ced3b6094d1773241a21',
        '93c68c9': '6d93b8d600d51702a513a6564b1e3c39372741bdea7370385be6f18924c02d1d',
    },
}


def blocks(group):
    voices = VOICES if group == 'initial' else (*VOICES, 'Microsoft Huihui')
    for v, voice in enumerate(voices, 1):
        for suffix in SUFFIXES[group]:
            yield f'v{v}_{suffix}', voice, suffix


def plan(group):
    for base, voice, suffix in blocks(group):
        number = spoken(suffix, len(suffix) == 2)
        for letter in LETTERS:
            code = letter + number
            if group == 'challenge':
                yield base + '_' + letter, voice, '请' + code + '号顾客前往柜台取件'
                yield base + '_go_' + letter, voice, '请' + code + '号去窗口办理'
                yield base + '_desk_' + letter, voice, '请前往' + code + '号取件窗口领取包裹'
                yield base + '_service_' + letter, voice, '请到' + code + '号自助取号窗口排队'
            else:
                followup = group == 'followup'
                yield base + '_' + letter, voice, '请' + code + ('号顾客到窗口取餐' if followup else '号顾客取餐')
                yield base + '_desk_' + letter, voice, '请到' + code + '号取餐窗口' + ('领取餐品' if followup else '')
                if followup:
                    yield base + '_service_' + letter, voice, '请到' + code + '号人工服务窗口办理'
        tail = {'initial': '号顾客取餐', 'followup': '号顾客请到窗口办理', 'challenge': '号顾客前往柜台取件'}[group]
        yield base + '_bare', voice, '请' + number + tail
        yield base + '_ordinal', voice, '请第' + number + tail
        yield base + '_turn', voice, '轮到' + number + tail


def trials(group):
    for base, _, suffix in blocks(group):
        others = 'HDBA' if group == 'challenge' else 'BAHD'
        for letter, other in zip(LETTERS, others, strict=True):
            code = letter + suffix
            yield base + '_' + letter, code, 'call'
            if group == 'challenge':
                yield base + '_go_' + letter, code, 'go'
            yield base + '_desk_' + letter, code, 'counter'
            if group != 'initial':
                yield base + '_service_' + letter, code, 'service'
            yield base + '_' + other, code, 'different_letter'
            yield base + '_bare', code, 'bare'
            yield base + '_ordinal', code, 'ordinal'
        yield base + '_turn', suffix, 'turn'


def write(path, data):
    with path.open('x', encoding='utf8', newline='\n') as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write('\n')


def synthesize(folder, group):
    folder.mkdir(parents=True, exist_ok=False)
    cases = [dict(id=k, voice=v, line=line, audioFile=k+'.wav') for k, v, line in plan(group)]
    with (folder/'speech.csv').open('x', encoding='utf-8-sig', newline='') as f:
        writer = csv.writer(f)
        writer.writerow(['voice', 'line', 'rate', 'wav'])
        for c in cases:
            writer.writerow([c['voice'], c['line'], 1.0, c['audioFile']])
    subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-File',
                    Path(__file__).with_name('synthesize.ps1').resolve(), 'speech.csv'],
                   cwd=folder, check=True)
    for c in cases:
        path = folder/c['audioFile']
        pcm = read_pcm(path)
        check(8000 < len(pcm) < 120000 and max(map(abs, pcm)) > 500, 'Invalid clip '+c['id'])
        c['audioSha256'] = sha(path)
    check(len({c['audioSha256'] for c in cases}) == len(cases), 'Repeated WAV, check synthesizer voices')
    write(folder/'manifest.json', {group: True, 'cases': cases} if group != 'initial' else dict(cases=cases))


def inputs(folder, group):
    manifest = folder/'manifest.json'
    captured = folder/'observations.json'
    study = read(manifest)
    cases = study['cases']
    check(all(study.get(key, False) is (group == key) for key in ('followup', 'challenge')) and
          [(c['id'], c['voice'], c['line']) for c in cases] == list(plan(group)), 'Changed scripts')
    data = read(captured)
    reference = read(DATA.parent/'queue-guard/unseen.json')
    check(data['modelHashes'] == reference['modelHashes'] and data['vocabulary'] == reference['vocabulary'],
          'Different models or vocabulary')
    check(data['workers'] == 2, 'Different decoder sharding')
    decoded = indexed(data['rows'])
    check(len(cases) == len({c['audioSha256'] for c in cases}) == SIZES[group][0] and
          list(decoded) == [c['id'] for c in cases] and
          all(c['audioFile'] == c['id']+'.wav' and c['audioSha256'] == decoded[c['id']]['sha256']
              for c in cases), 'Missing or mismatched WAV')
    return dict(manifestSha256Lf=digest(manifest), observationsSha256Lf=digest(captured)), data, decoded


def calculate(folder, group, classes=None):
    hashes, data, decoded = inputs(folder, group)
    lines = {key: line for key, _, line in plan(group)}
    proc = replay.kotlin(classes)
    rows = []
    try:
        check(proc.stdout.readline().strip().split('\t') == data['vocabulary'], 'Vocabulary mismatch')
        for key, target, kind in trials(group):
            # Isolate the text rule by sending only the script as a perfect primary transcript.
            text = dict(main=lines[key], dialect='', retry='', clean='', nb=[], nbClean=[], fixed='', fixedClean='')
            rows.append(dict(id=key, target=target, kind=kind,
                             text=evaluate(proc, text, target, current=True)['guard'],
                             audio=evaluate(proc, decoded[key], target, current=True)['guard']))
    finally:
        proc.stdin.close()
        proc.wait()
    check(proc.returncode == 0, 'Kotlin scorer failed')
    return dict(**hashes, rows=rows)


def verify(folder, group, *, verbose=True):
    hashes, _, decoded = inputs(folder, group)
    for revision in (*REFERENCES[group], 'current'):
        path = folder/(revision+'.json')
        if revision != 'current':
            check(digest(path) == REFERENCES[group][revision], 'Changed revision snapshot ' + revision)
        report = read(path)
        rows = report['rows']
        check(all(report[k] == v for k, v in hashes.items()), 'Changed input snapshot')
        check([(r['id'], r['target'], r['kind']) for r in rows] == list(trials(group))
              and len(rows) == SIZES[group][1],
              'Target assignment mismatch')
        for arm in ('text', 'audio'):
            check(all(type(r[arm]['retried']) is bool and isinstance(r[arm]['path'], str) and
                      r[arm]['result'] in ('AUTO', 'REVIEW', 'MISS') and
                      (r[arm]['result'] != 'AUTO' or r[arm]['path'] == 'main') for r in rows),
                  'Invalid decision or secondary escalation')
            if verbose:
                print(revision, arm, Counter((r['kind'], r[arm]['result']) for r in rows))
    return {row['sha256'] for row in decoded.values()}


def verify_all():
    distinct = set()
    for group in SIZES:
        hashes = verify(DATA/group, group, verbose=False)
        check(not distinct.intersection(hashes), 'Recording reused in multiple counter groups')
        distinct.update(hashes)
    check(len(distinct) == 292, 'Incomplete synthetic counter archive')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--folder', type=Path)
    grouping = parser.add_mutually_exclusive_group()
    grouping.add_argument('--followup', dest='group', action='store_const', const='followup')
    grouping.add_argument('--challenge', dest='group', action='store_const', const='challenge')
    parser.set_defaults(group='initial')
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--synthesize', action='store_true')
    mode.add_argument('--output', type=Path)
    mode.add_argument('--verify', action='store_true')
    parser.add_argument('--classes', type=Path, help='Optional app/build/tmp/kotlin-classes from reference build')
    args = parser.parse_args()
    if args.synthesize and not args.folder:
        parser.error('Choose a new directory outside the evidence archive with --folder')
    folder = args.folder or DATA/args.group
    if args.synthesize:
        synthesize(folder, args.group)
    elif args.output:
        write(args.output, calculate(folder, args.group, args.classes))
    else:
        verify(folder, args.group)
