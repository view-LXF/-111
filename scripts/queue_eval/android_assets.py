"""Prepare hash-checked optional WAV assets for the Android debug instrumentation."""
import argparse
from pathlib import Path
import hashlib
import json
import re
import shutil
import wave

ROOT = Path(__file__).resolve().parents[2]
DEST = ROOT/'app/build/queue-evaluation/regression'


def row(path, identity, target, digest=None):
    if not re.fullmatch('[A-Za-z0-9_-]+', identity) or not re.fullmatch('[A-Za-z0-9_-]+', path.stem):
        raise ValueError(f'Invalid case reference {identity}')
    if not target or any(c.isspace() for c in target):
        raise ValueError(f'Invalid target {target}')
    sha = hashlib.sha256(path.read_bytes()).hexdigest()
    if digest is not None and sha != digest.lower():
        raise ValueError(f'Wrong WAV hash for {identity}')
    with wave.open(str(path), 'rb') as w:
        if w.getparams()[:3] != (1, 2, 16000) or not (0 < w.getnframes() <= 16_000 * 20):
            raise ValueError(f'Expected 16k mono PCM up to 20 seconds for {identity}')
    category = 'STATION_GATE' if target == 'MU5101' or target.endswith('检票口') else 'QUEUE_NUMBER'
    return '\t'.join([path.stem, target, category, identity, sha])


def bundled():
    base = ROOT/'app/src/main/assets/demo_clips'
    samples = [('control_a38','A38'), ('control_a380','A38'), ('control_b38','A38'),
               ('control_38','A38'), ('new_07_clean','D27'), ('new_07_clean','D29'),
               ('new_00_noise8','A67'), ('fresh_noisy8db_03','F36')]
    return [row(base/(stem+'.wav'), stem+'_'+target, target) for stem,target in samples]


def prepare(name, manifest, corpus):
    data = json.loads(manifest.read_text(encoding='utf8'))['cases']
    if not data or len({c['id'] for c in data}) != len(data):
        raise ValueError('Empty or duplicate cases')
    lines = []
    target = DEST/name
    target.mkdir(parents=True,exist_ok=True)
    for c in data:
        path = (corpus/c['audioFile']).resolve()
        if not path.is_relative_to(corpus.resolve()) or path.suffix != '.wav':
            raise ValueError(path)
        lines.append(row(path,c['id'],c['target'],c['audioSha256']))
        shutil.copyfile(path,target/path.name)
    (DEST/(name+'.tsv')).write_text('\n'.join(lines)+'\n',encoding='utf-8',newline='\n')
    print('Prepared', name, len(lines))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--suite',required=True,choices=['bundled','legacy','extra','holdout'])
    parser.add_argument('--corpus',type=Path,default=ROOT/'benchmark-audio')
    args = parser.parse_args()
    if args.suite == 'bundled':
        file = ROOT/'app/src/debug/assets/regression/bundled.tsv'
        file.parent.mkdir(exist_ok=True,parents=True)
        file.write_text('\n'.join(bundled())+'\n',encoding='utf8',newline='\n')
        print('Prepared bundled smoke suite')
        return
    sources = {'legacy':'2026-12-12/phone-offline-113.json','extra':'queue-review/extra.json',
               'holdout':'queue-guard/holdout.json'}
    prepare(args.suite,ROOT/'docs/experiments'/sources[args.suite],args.corpus)


if __name__ == '__main__':
    main()
