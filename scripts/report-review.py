"""Validate reports and embed the actual PCM recordings in a self-contained listening page."""
import argparse
import base64
from collections import Counter
from pathlib import Path
import hashlib
import json
import wave
from array import array

ROOT = Path(__file__).resolve().parents[1]
DIR = ROOT / 'docs/experiments/queue-review'
ARCHIVE = ROOT / 'docs/experiments/2026-12-12/phone-offline-113.json'


def read(p):
    return json.loads(p.read_text(encoding='utf-8'))


def manifest_digest(path):
    # Ignore Git checkout line endings, but check WAVs and native libraries byte for byte.
    return hashlib.sha256(path.read_text(encoding='utf-8').encode('utf-8')).hexdigest()


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check(extra, corpus=None, results=DIR):
    manifest = DIR / 'extra.json' if extra else ARCHIVE
    cases = read(manifest)['cases']
    data = read(results / ('extra-replay.json' if extra else 'replay.json'))
    rows = data['rows']
    assert len(rows) == len(cases) == (56 if extra else 113)
    assert len({r['id'] for r in rows}) == len(rows)
    assert manifest_digest(manifest) == data['manifestSha256Lf']
    for case, row in zip(cases, rows):
        assert all(row[k] == case[k] for k in ('target', 'id', 'kind'))
        if not extra:
            assert row['baseline'] == case['finalDecision']
            assert row['primary'] == case['syntheticDecodedText']
        else:
            assert row['baseline'] in ('MATCH', 'MISS')
            row['sentence'] = case['sentence']
        if row['accepted']:
            assert row['target'] == row['rawCode'] == row['filteredCode']
        assert row['addedReview'] == (row['baseline'] == 'MISS' and row['accepted'])
        if corpus:
            path = corpus / case['audioFile']
            assert digest(path) == case['audioSha256'].lower()
            with wave.open(str(path), 'rb') as wav:
                assert wav.getparams()[:3] == (1, 2, 16000)
                pcm = array('h', wav.readframes(wav.getnframes()))
            n = len(pcm)
            row['peaks'] = [max(map(abs, pcm[i*n//240:(i+1)*n//240])) for i in range(240)]
            row['audio'] = base64.b64encode(path.read_bytes()).decode()
    return rows


def summary(rows):
    n = len(rows)
    base = sum(r['baseline'] != 'MISS' for r in rows)
    raw = sum(r['baseline'] == 'MISS' and r['rawCode'] == r['target'] for r in rows)
    pair = sum(r['baseline'] == 'MISS' and r['rawCode'] == r['target'] == r['filteredCode'] for r in rows)
    add = sum(r['addedReview'] for r in rows)
    return [n, base, raw, pair, add, base + add]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--corpus', type=Path)
    parser.add_argument('--results', type=Path, default=DIR, help='Folder containing both replay JSON files')
    parser.add_argument('--html', type=Path)
    args = parser.parse_args()
    groups = [check(extra, args.corpus, args.results) for extra in (False, True)]
    for field in ('grammar', 'voskSha256'):
        assert read(args.results / 'extra-replay.json')[field] == read(args.results / 'replay.json')[field]
    print('N, baseline, additional raw, paired, gated, combined')
    for rows in groups:
        for key in ['pos', 'neg', 'pos_clean', 'pos_weak', 'pos_nois', 'neg_clean', 'neg_noise']:
            subset = [r for r in rows if r['kind'].startswith(key)]
            if subset:
                print(key, summary(subset))
        print('Added', [r['id'] for r in rows if r['addedReview']])
        print('Baseline', Counter(r['baseline'] for r in rows))
    if args.html:
        assert args.corpus, 'Specify --corpus to embed audio'
        template = (DIR / 'listening.html.in').read_text(encoding='utf-8')
        content = json.dumps(groups, ensure_ascii=False, separators=(',', ':')).replace('<', r'\u003c')
        args.html.write_text(template.replace('/*DATA*/', content), encoding='utf-8')


if __name__ == '__main__':
    main()
