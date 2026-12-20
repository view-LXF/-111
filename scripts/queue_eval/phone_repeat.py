"""Rebuild and audit the second Android file study. No microphone, playback or device access."""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re

import android_score
import paired_robustness
from android_score import ARMS
from paired_phone import schedule, STAGES
from phone_measurement import unsigned
from report import DATA, RUNS, check, read

OUT = DATA.parent / 'android-repeat'
PREVIOUS = DATA.parent / 'android-pairs/holdout.json'
RESOURCES = ('uid_rx_bytes', 'uid_tx_bytes', 'process_cpu_ms', 'wall_duration_ms', 'end_pss_kib')
REVISION = '8f00cdd'


def target_format(target):
    if re.fullmatch('[0-9]+', target):
        return 'digits'
    if re.fullmatch('[A-Z][0-9]{2}', target):
        return 'letter2'
    check(re.fullmatch('[A-Z][0-9]{3}', target), 'Unexpected target format')
    return 'letter3'


def profile(rows):
    """Transitions compare the same file in different arms. No independent-sample inference."""
    result = {}
    for positive, label in ((True, 'positive'), (False, 'negative')):
        subset = [r for r in rows if r['positive'] is positive]
        tally = android_score.accuracy(subset)
        for arm in ARMS:
            tally[arm]['cueOnly'] = sum(
                m['cues'] > 0 and m['high'] == m['review'] == 0 for m in (r[arm] for r in subset)
            )
            tally[arm]['timeout'] = sum(r[arm]['path'] == 'timeout' for r in subset)
        result[label] = tally
    return result


def within_budget(rows):
    """Post hoc sensitivity only. Exclude the entire pair on a timeout in either arm."""
    kept, omitted = [], []
    for row in rows:
        if any(row[a]['path'] == 'timeout' for a in ARMS):
            omitted.append(row['id'])
        else:
            kept.append(row)
    return dict(omitted=omitted, retained=profile(kept))


def compare_versions(old, new):
    """Keep all changes, including upgrades, downgrades, misses and changes to the timeout flag."""
    check(len(old) == len(new) and len({r['wavSha256'] for r in old}) == len(old), 'Reused primary WAV')
    for x, y in zip(old, new):
        for k in ('suite', 'id', 'i', 'wavSha256', 'target', 'kind', 'scene', 'positive', 'audio_ms', 'input_ms'):
            check(x[k] == y[k], 'Different input across versions: ' + k)
    compared = {}
    for arm in ARMS:
        changes = [dict(id=x['id'], positive=x['positive'], before=x[arm]['decision'], after=y[arm]['decision'],
                        oldPath=x[arm]['path'], newPath=y[arm]['path'])
                   for x, y in zip(old, new)
                   if (x[arm]['decision'], x[arm]['path']) != (y[arm]['decision'], y[arm]['path'])]
        compared[arm] = dict(changes=changes)
        for positive, label in ((True, 'positive'), (False, 'negative')):
            compared[arm][label] = dict(Counter(
                x[arm]['decision'] + '>' + y[arm]['decision'] for x, y in zip(old, new)
                if x['positive'] is positive))
    return compared


def stratify(rows):
    """Post hoc slices. Order and identifier format are not independently assigned."""
    stats = {}
    for fmt in ('letter2', 'letter3', 'digits'):
        group = [r for r in rows if target_format(r['target']) == fmt]
        first = {r['target']: 'guard' if r['i'] // 81 % 2 else 'baseline' for r in group}
        stats[fmt] = dict(targets=len(first), firstArmByTarget=dict(Counter(first.values())), **profile(group))
    return stats


def deduplicate(rows):
    first, repeats = {}, []
    for row in rows:
        digest = row['wavSha256']
        if digest not in first:
            first[digest] = row
            continue
        prev = first[digest]
        check(prev['target'] == row['target'] and prev['positive'] is row['positive'],
              'Same source has inconsistent task or ground truth')
        repeats.append(dict(first=prev['id'], repeated=row['id'], kind=row['kind'],
                            changed=[a for a in ARMS if row[a]['decision'] != prev[a]['decision']]))
    return list(first.values()), repeats


def resources_from_logs(folder, stage, scored):
    blocks = []
    for arm, run in zip(schedule(stage), scored['runs'], strict=True):
        raw = (folder / arm.file()).read_bytes()
        check(sha256(raw).hexdigest() == run['privateLogSha256'], 'Log changed while exporting')
        records = [json.loads(line) for line in raw.decode('utf8').splitlines()]
        usage = [r for r in records if r['event'] == 'resources']
        check(len(usage) == 1, 'Expected one resource measurement per arm')
        blocks.append(dict(privateLogSha256=run['privateLogSha256'], **{k: usage[0][k] for k in RESOURCES}))
    return blocks


def resource_summary(blocks, runs):
    check(len(blocks) == len(runs) and len(set(r['privateLogSha256'] for r in runs)) == len(runs),
          'Missing or repeated resource block')
    for m, run in zip(blocks, runs):
        check(set(m) == {'privateLogSha256', *RESOURCES} and m['privateLogSha256'] == run['privateLogSha256'],
              'Resource block mismatch')
        check(all(unsigned(m[k]) for k in RESOURCES) and
              min(m['process_cpu_ms'], m['end_pss_kib'], m['wall_duration_ms']) > 0,
              'Invalid resource reading')
    temperatures = [t for r in runs for t in r['batteryC'] if t is not None]
    return dict(blocks=len(runs), decisions=sum(r['count'] for r in runs),
                receivedBytes=sum(m['uid_rx_bytes'] for m in blocks), sentBytes=sum(m['uid_tx_bytes'] for m in blocks),
                elapsedMs=sum(m['wall_duration_ms'] for m in blocks), cpuMs=sum(m['process_cpu_ms'] for m in blocks),
                largestEndPssKiB=max(m['end_pss_kib'] for m in blocks),
                batteryRangeC=[min(temperatures), max(temperatures)] if temperatures else None)


def check_windows(table, blocks):
    """Initialisation precedes sequential decoding, even with multiple CPU threads."""
    for run, block in zip(table['runs'], blocks, strict=True):
        first = run['start']
        selected = [r for r in table['rows'] if r['suite'] == run['suite']
                    and first <= r['i'] < first + run['count']]
        check(len(selected) == run['count'], 'Missing decisions for resource window')
        busy = sum(r[run['policy']]['total_ms'] for r in selected)
        check(run['init_ms'] + busy <= block['wall_duration_ms'], 'Timing exceeds process window')


def check_source_lengths(rows):
    """Use exact WAV sample counts to disambiguate partial frames lost by rounding to ms."""
    samples = {}
    for path in dict.fromkeys(path for _, path, _ in RUNS.values()):
        for source in read(path)['rows']:
            n = source['samples']
            check(unsigned(n) and n > 0 and samples.setdefault(source['sha256'], n) == n,
                  'Inconsistent WAV sample count')
    for row in rows:
        n = samples.get(row['wavSha256'])
        # 16 kHz input, 2 s leading and 2.2 s trailing silence, 800 samples per frame.
        check(n is not None and row['input_ms'] == n // 16
              and all(row[a]['frames'] == (n + 67_200 + 799) // 800 for a in ARMS),
              'WAV duration or frame count mismatch: ' + row['id'])


def analyze(main, dev, reverse, resources, *, old=None, manifest=None):
    if old is None:
        old = read(PREVIOUS)
    if manifest is None:
        manifest = read(DATA/'holdout.json')
    for table, stage in ((main, 'holdout'), (old, 'holdout'), (dev, 'development'), (reverse, 'reverse')):
        android_score.audit(table)
        check(table['complete'] and table['stage'] == stage and table['device']['device'] == 'phone',
              'Expected complete phone runs')
    check_source_lengths(main['rows'] + old['rows'] + dev['rows'] + reverse['rows'])
    check(main['device'] == dev['device'] == reverse['device']
          and main['device']['apkSha256'] in (OUT/'PROTOCOL.md').read_text('utf8'),
          'Different APK or device between studies')
    check(all(old['device'][k] == main['device'][k] for k in ('model', 'api', 'abi')), 'Different phone configuration')
    check(old['device']['apkSha256'] != main['device']['apkSha256'], 'Expected a different APK')
    rows = main['rows']
    legacy = [r for r in dev['rows'] if r['suite'] == 'legacy']
    extra = [r for r in dev['rows'] if r['suite'] == 'extra']
    unique, repeats = deduplicate(legacy)
    check(len(unique) == 94 and Counter(x['kind'] for x in repeats) == {'pos_noisy8db': 11, 'pos_noisy': 8},
          'Legacy source grouping changed')
    check(len({r['wavSha256'] for r in rows + legacy + extra}) == 474, 'Source file count')
    probe = reverse['rows']
    corresponding = [rows[r['i']] for r in probe]
    order = dict(original=profile(corresponding), reversed=profile(probe),
                 changed=compare_versions(corresponding, probe))
    runs = main['runs'] + dev['runs'] + reverse['runs']
    totals = dict(all=resource_summary(resources, runs))
    offset = 0
    for name, table in (('primary', main), ('development', dev), ('reverse', reverse)):
        end = offset + len(table['runs'])
        blocks = resources[offset:end]
        check_windows(table, blocks)
        totals[name] = resource_summary(blocks, table['runs'])
        offset = end
    return dict(revision=REVISION, previousRevision='9d5f64d', apkSha256=main['device']['apkSha256'],
                primary=profile(rows), previous=profile(old['rows']),
                changed=compare_versions(old['rows'], rows),
                byScene={k: profile([r for r in rows if r['scene'] == k]) for k in ('quiet', 'pcafe', 'pstation')},
                byFormat=stratify(rows), previousByFormat=stratify(old['rows']),
                legacy=profile(legacy), legacyUnique=profile(unique), repeats=repeats, extra=profile(extra),
                withinBudget={key: within_budget(group) for key, group in
                              [('primary', rows), ('legacy', legacy), ('legacyUnique', unique),
                               ('extra', extra), ('reverse', probe)]},
                orderCheck=order, resources=totals,
                sensitivity=paired_robustness.analyze(main, manifest))


def verify(folder=OUT):
    # Export the very same objects we validated, even if a file is replaced during rendering.
    tables = {key: read(folder/(key+'.json')) for key in (*STAGES, 'resources', 'summary')}
    old = read(PREVIOUS)
    manifest = read(DATA/'holdout.json')
    expected = analyze(*(tables[k] for k in (*STAGES, 'resources')), old=old, manifest=manifest)
    check(expected == tables['summary'], 'Phone repeat summary mismatch')
    print('PASS  phone repeat, 324 primary and 113 + 56 development pairs, 54 reversed pairs, 474 distinct WAVs')
    return tables, old, manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    cmd = parser.add_mutually_exclusive_group(required=True)
    cmd.add_argument('--export', type=Path, help='Private folder of completed paired runs')
    cmd.add_argument('--verify', action='store_true')
    parser.add_argument('--folder', type=Path, default=OUT)
    args = parser.parse_args()
    if args.export:
        tables = {}
        resources = []
        for stage in STAGES:
            tables[stage] = android_score.score(args.export, stage)
            resources.extend(resources_from_logs(args.export, stage, tables[stage]))
        tables['resources'] = resources
        tables['summary'] = analyze(*(tables[k] for k in (*STAGES, 'resources')))
        args.folder.mkdir(parents=True, exist_ok=True)
        paths = [(args.folder / (k + '.json'), v) for k, v in tables.items()]
        check(all(not path.exists() for path, _ in paths), 'Use an empty export folder')
        for path, value in paths:
            path.write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + '\n', encoding='utf8')
    verify(args.folder)


if __name__ == '__main__':
    main()
