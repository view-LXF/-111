"""Reweight complete Android target blocks within voice. Offline, Python 3.10+."""
import argparse
from collections import Counter, defaultdict
from hashlib import sha256
import json
from pathlib import Path
import random
import re


DATA = Path(__file__).resolve().parents[2] / 'docs/experiments'
PAIRS = DATA / 'android-pairs/holdout.json'
MANIFEST = DATA / 'queue-guard/holdout.json'
SUMMARY = DATA / 'paired-robustness/summary.json'
VOICES = ('Microsoft Kangkang', 'Microsoft Yaoyao')
SCENES = {'quiet', 'pcafe', 'pstation'}
STRUCTURAL = {'prefix', 'bare', 'longer', 'window', 'amount'}
STATES = ('AUTO', 'REVIEW', 'MISS')
ARMS = ('baseline', 'guard')
METRICS = {
    'truePrompt': (True, ('AUTO', 'REVIEW')),
    'falsePrompt': (False, ('AUTO', 'REVIEW')),
    'trueAuto': (True, ('AUTO',)),
    'falseAuto': (False, ('AUTO',)),
}
SEED = 20261219
ROUNDS = 50_000


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def check_totals(doc):
    """Independently reconcile the two pooled groups with android_score.accuracy."""
    for label, positive in [('positive', True), ('negative', False)]:
        rows = [r for r in doc['rows'] if r['positive'] is positive]
        counts = {}
        for arm in ARMS:
            freq = Counter(r[arm]['decision'] for r in rows)
            counts[arm] = {s: freq[s] for s in STATES}
        changes = Counter()
        added, lost = [], []
        for r in rows:
            off, on = (r[arm]['decision'] for arm in ARMS)
            changes[off + '>' + on] += 1
            if off == 'MISS' and on != 'MISS':
                added.append(r['id'])
            if off != 'MISS' and on == 'MISS':
                lost.append(r['id'])
        actual = dict(n=len(rows), transition=dict(changes), added=added, lost=lost, **counts)
        require(actual == doc['groups']['all/' + label], 'Android totals differ: ' + label)


def blocks(doc, manifest):
    """Require one voice per target and the same three scenes for each source sentence."""
    require(doc['stage'] == 'holdout' and doc['complete'] is True and
            doc['device']['device'] == 'phone', 'Expected complete phone holdout')
    rows, cases = doc['rows'], manifest['cases']
    require(len(rows) == len(cases) == 324, 'Expected 324 file pairs')
    groups = defaultdict(list)
    roots = defaultdict(list)
    for i, (row, case) in enumerate(zip(rows, cases)):
        require(row['suite'] == 'holdout' and type(row['i']) is int and row['i'] == i and
                all(row[k] == case[k] for k in ('id', 'target', 'kind', 'scene')) and
                row['positive'] is (case['kind'] == 'positive') and
                row['id'] == case['base'] + '_' + row['scene'] and
                re.fullmatch('[a-f0-9]{64}', row['wavSha256']) and
                row['wavSha256'] == case['audioSha256'].lower(), f'Pair mismatch at index {i}')
        for arm in ARMS:
            require(row.get(arm, {}).get('decision') in STATES, f'Invalid {arm} decision at {i}')
        groups[case['voice'], row['target']].append(row)
        roots[case['base']].append(case)
    for field in ('id', 'wavSha256'):
        require(len({r[field] for r in rows}) == 324, 'Duplicate ' + field)
    require(len(roots) == 108, 'Expected 108 source sentences')
    for base, variants in roots.items():
        require(len(variants) == 3 and {v['scene'] for v in variants} == SCENES and
                all(len({v[k] for v in variants}) == 1 for k in ('voice', 'target', 'kind', 'line', 'rate')),
                'Inconsistent source variants: ' + base)
    require(len({target for voice, target in groups}) == 36 and
            Counter(voice for voice, target in groups) == {v: 18 for v in VOICES},
            'Expected 36 distinct targets, 18 per voice')
    for (_, target), group in groups.items():
        kinds = Counter(r['kind'] for r in group)
        require(len(group) == 9 and kinds['positive'] == kinds['near'] == 3 and
                len(kinds) == 3 and set(kinds) & STRUCTURAL, 'Unbalanced target: ' + target)
    check_totals(doc)
    return groups


def paired_counts(rows, positive, states):
    off = on = added = lost = 0
    for r in rows:
        if r['positive'] is positive:
            before, after = (r[a]['decision'] in states for a in ARMS)
            off += before
            on += after
            added += after and not before
            lost += before and not after
    return dict(baseline=off, guard=on, added=added, lost=lost)


def resample(strata, rounds, seed):
    """One joint draw per round. Each item is a target's vector of paired net counts."""
    rng = random.Random(seed)
    samples = {key: [] for key in METRICS}
    for _ in range(rounds):
        draw = []
        for group in strata:
            draw.extend(rng.choices(group, k=len(group)))
        for key, values in zip(METRICS, zip(*draw), strict=True):
            samples[key].append(sum(values))
    return samples


def analyze(doc, manifest):
    groups = blocks(doc, manifest)
    strata = {voice: [] for voice in VOICES}
    for (voice, target), group in sorted(groups.items()):
        counts = [paired_counts(group, *metric) for metric in METRICS.values()]
        strata[voice].append(tuple(c['guard'] - c['baseline'] for c in counts))
    samples = resample(strata.values(), ROUNDS, SEED)
    metrics = {}
    for i, (key, (positive, states)) in enumerate(METRICS.items()):
        counts = paired_counts(doc['rows'], positive, states)
        delta = counts['guard'] - counts['baseline']
        diffs = [item[i] for group in strata.values() for item in group]
        require(sum(diffs) == delta == counts['added'] - counts['lost'], 'Net change mismatch')
        per_target = 3 if positive else 6
        n = per_target * len(diffs)
        ordered = sorted(samples[key])
        # Nearest ranks for 1/40 and 39/40, with zero-based indexing.
        endpoints = [ordered[(len(ordered) * q - 1) // 40] for q in (1, 39)]
        metrics[key] = dict(
            n=n, **counts, deltaCount=delta, deltaPp=round(100 * delta / n, 6),
            targets=dict(increased=sum(x > 0 for x in diffs), unchanged=diffs.count(0),
                         decreased=sum(x < 0 for x in diffs)),
            resampledCountP025P975=endpoints,
            resampledPpP025P975=[round(100 * x / n, 6) for x in endpoints],
            leaveOneOutPpMinMax=[round(100 * (delta - x) / (n - per_target), 6)
                                 for x in (max(diffs), min(diffs))])
    return dict(pairs=len(doc['rows']), targetsByVoice={v: len(g) for v, g in strata.items()},
                seed=SEED, rounds=ROUNDS, difference='guard - baseline', metrics=metrics)


def calculate():
    pairs = PAIRS.read_text(encoding='utf8')
    manifest = MANIFEST.read_text(encoding='utf8')
    result = analyze(json.loads(pairs), json.loads(manifest))
    result['sha256Lf'] = {p.relative_to(DATA).as_posix(): sha256(s.encode('utf8')).hexdigest()
                          for p, s in [(PAIRS, pairs), (MANIFEST, manifest)]}
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument('--verify', action='store_true', help='Check the published summary')
    action.add_argument('--output', type=Path, help='Write JSON to this file instead of stdout')
    args = parser.parse_args()
    try:
        report = calculate()
        if args.verify:
            require(report == json.loads(SUMMARY.read_text(encoding='utf8')), 'Summary mismatch')
            print('PASS  324 Android pairs, 36 targets, 4 metrics, 50000 joint resamples')
        elif args.output:
            args.output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf8', newline='\n')
        else:
            print(json.dumps(report, indent=2))
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as exc:
        parser.error(str(exc))
