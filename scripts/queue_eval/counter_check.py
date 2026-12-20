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
SUFFIXES = ('32', '71', '274', '615')
FOLLOWUP = ('79', '356')


def blocks(followup):
    voices = (*VOICES, 'Microsoft Huihui') if followup else VOICES
    for v, voice in enumerate(voices, 1):
        for suffix in FOLLOWUP if followup else SUFFIXES:
            yield f'v{v}_{suffix}', voice, suffix


def plan(followup):
    for base, voice, suffix in blocks(followup):
        number = spoken(suffix, len(suffix) == 2)
        for letter in LETTERS:
            code = letter + number
            yield base + '_' + letter, voice, '请' + code + ('号顾客到窗口取餐' if followup else '号顾客取餐')
            yield base + '_desk_' + letter, voice, '请到' + code + '号取餐窗口' + ('领取餐品' if followup else '')
            if followup:
                yield base + '_service_' + letter, voice, '请到' + code + '号人工服务窗口办理'
        tail = '号顾客请到窗口办理' if followup else '号顾客取餐'
        yield base + '_bare', voice, '请' + number + tail
        yield base + '_ordinal', voice, '请第' + number + tail
        yield base + '_turn', voice, '轮到' + number + tail


def trials(followup):
    for base, _, suffix in blocks(followup):
        for letter, other in zip(LETTERS, 'BAHD', strict=True):
            code = letter + suffix
            yield base + '_' + letter, code, 'call'
            yield base + '_desk_' + letter, code, 'counter'
            if followup:
                yield base + '_service_' + letter, code, 'service'
            yield base + '_' + other, code, 'different_letter'
            yield base + '_bare', code, 'bare'
            yield base + '_ordinal', code, 'ordinal'
        yield base + '_turn', suffix, 'turn'


def write(path, data):
    with path.open('x', encoding='utf8', newline='\n') as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write('\n')


def synthesize(folder, followup):
    folder.mkdir(parents=True, exist_ok=False)
    cases = [dict(id=k, voice=v, line=line, audioFile=k+'.wav') for k, v, line in plan(followup)]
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
    write(folder/'manifest.json', dict(followup=True, cases=cases) if followup else dict(cases=cases))


def inputs(folder, followup):
    manifest = folder/'manifest.json'
    captured = folder/'observations.json'
    study = read(manifest)
    cases = study['cases']
    check(study.get('followup', False) is followup and
          [(c['id'], c['voice'], c['line']) for c in cases] == list(plan(followup)), 'Changed scripts')
    data = read(captured)
    decoded = indexed(data['rows'])
    check(len(cases) == len({c['audioSha256'] for c in cases}) == (90 if followup else 88) and
          list(decoded) == [c['id'] for c in cases] and
          all(c['audioFile'] == c['id']+'.wav' and c['audioSha256'] == decoded[c['id']]['sha256']
              for c in cases), 'Missing or mismatched WAV')
    return dict(manifestSha256Lf=digest(manifest), observationsSha256Lf=digest(captured)), data, decoded


def calculate(folder, followup, classes=None):
    hashes, data, decoded = inputs(folder, followup)
    lines = {key: line for key, _, line in plan(followup)}
    proc = replay.kotlin(classes)
    rows = []
    try:
        check(proc.stdout.readline().strip().split('\t') == data['vocabulary'], 'Vocabulary mismatch')
        for key, target, kind in trials(followup):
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


def verify(folder, followup, *, verbose=True):
    hashes, _, _ = inputs(folder, followup)
    for revision in ('bd7644a', 'ac2159e', 'current'):
        report = read(folder/(revision+'.json'))
        rows = report['rows']
        check(all(report[k] == v for k, v in hashes.items()), 'Changed input snapshot')
        check([(r['id'], r['target'], r['kind']) for r in rows] == list(trials(followup))
              and len(rows) == (150 if followup else 168),
              'Target assignment mismatch')
        for arm in ('text', 'audio'):
            check(all(r[arm]['result'] in ('AUTO', 'REVIEW', 'MISS') and
                      (r[arm]['result'] != 'AUTO' or r[arm]['path'] == 'main') for r in rows),
                  'Invalid decision or secondary escalation')
            if verbose:
                print(revision, arm, Counter((r['kind'], r[arm]['result']) for r in rows))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--folder', type=Path)
    parser.add_argument('--followup', action='store_true')
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--synthesize', action='store_true')
    mode.add_argument('--output', type=Path)
    mode.add_argument('--verify', action='store_true')
    parser.add_argument('--classes', type=Path, help='Optional app/build/tmp/kotlin-classes from reference build')
    args = parser.parse_args()
    if args.synthesize and not args.folder:
        parser.error('Choose a new directory outside the evidence archive with --folder')
    folder = args.folder or DATA/('followup' if args.followup else 'initial')
    if args.synthesize:
        synthesize(folder, args.followup)
    elif args.output:
        write(args.output, calculate(folder, args.followup, args.classes))
    else:
        verify(folder, args.followup)
