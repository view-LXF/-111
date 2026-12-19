"""Collect fixed, alternating Android blocks. No microphone or installation commands."""
import argparse
from dataclasses import dataclass
from hashlib import sha256
import importlib.util
import json
from pathlib import Path
import re
import subprocess

from report import check, read, RUNS
from phone_measurement import check_measurement

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'com.echoguard.app.experiment'
STAGES = ('holdout', 'development', 'reverse')
ORDER_PROBE = ((0, 'A73'), (72, 'A317'), (108, '42'), (162, 'A46'), (234, 'A406'), (270, '51'))
_spec = importlib.util.spec_from_file_location('phone', ROOT/'scripts/run-phone-experiments.py')
phone = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(phone)


@dataclass(frozen=True)
class Arm:
    suite: str
    start: int
    size: int
    strict: bool
    prefix: str = ''

    def args(self):
        return dict(mode='offline', suite=self.suite, first=str(self.start), count=str(self.size),
                    strictQueue=str(self.strict).lower(), letterReview='false')

    def file(self):
        return self.prefix + '%s-%03d-%s.jsonl' % (self.suite, self.start, 'on' if self.strict else 'off')


def schedule(stage):
    if stage == 'smoke':
        return [Arm('bundled', 0, 8, True)]
    if stage == 'holdout':
        return [Arm(stage, block*81, 81, bool(block%2)^bool(step))
                for block in range(4) for step in (0, 1)]
    if stage == 'development':
        return [Arm('legacy', 0, 113, False), Arm('legacy', 0, 113, True),
                Arm('extra', 0, 56, True), Arm('extra', 0, 56, False)]
    if stage == 'reverse':
        samples = manifest('holdout')
        result = []
        for i, target in ORDER_PROBE:
            check({s['target'] for s in samples[i:i+9]} == {target}, 'Order probe target shifted')
            # Reverse the two arms of the original 81-file block for this entire target.
            strict_first = i // 81 % 2 == 0
            for strict in (strict_first, not strict_first):
                result.append(Arm('holdout', i, 9, strict, 'reverse-'))
        return result
    raise ValueError(stage)


def manifest(suite):
    if suite == 'bundled':
        txt = (ROOT/'app/src/debug/assets/regression/bundled.tsv').read_text(encoding='utf8')
        return [dict(target=c[1], id=c[3], audioSha256=c[4]) for c in (s.split('\t') for s in txt.splitlines())]
    ref = {'holdout':'unseen', 'legacy':'old', 'extra':'extra'}[suite]
    path, _, n = RUNS[ref]
    rows = read(path)['cases']
    check(len(rows) == n and len({c['id'] for c in rows}) == n, 'Invalid manifest')
    return rows


def validate(path, arm):
    records = [json.loads(s) for s in path.read_text(encoding='utf8').splitlines()]
    check(records[0]['event']=='begin' and records[-1]['event']=='end', 'Incomplete log')
    statuses = [r['text'] for r in records if r['event']=='instrument' and r['text'].startswith('INSTRUMENTATION_CODE:')]
    check(statuses==['INSTRUMENTATION_CODE: -1'], 'Missing Android success')
    phone.validate_result(arm.args(), records, statuses[0], 0)
    ready = next(r for r in records if r['event']=='ready')
    check(ready['mode']=='offline' and ready['suite']==arm.suite and ready['package']==PACKAGE
          and ready['letterReview'] is False and ready['strictQueue'] is arm.strict, 'Incompatible app or mode')
    data = [r for r in records if r['event']=='result']
    selected = manifest(arm.suite)[arm.start:arm.start+arm.size]
    check(len(selected) == len(data), 'Wrong sample range')
    for actual, sample in zip(data, selected):
        check(actual['id']==sample['id'] and actual['target']==sample['target'] and
              actual['wavSha256']==sample['audioSha256'].lower(), 'Sample mismatch at '+sample['id'])
        check(actual['input_ms'] > 0 and actual['audio_ms'] - actual['input_ms'] == 4200, 'Invalid padding')
        check_measurement(actual, arm.strict)
        check(actual['letterReview'] is False and actual['mode']=='offline', 'Unexpected treatment')
    return ready, data, (records[0]['battery'], records[-1]['battery'])


def identity(args, transport):
    def shell(*rest):
        return phone.adb_check(args.adb, transport, 'shell', *rest, timeout=60).strip()
    apk = shell('pm', 'path', PACKAGE).removeprefix('package:')
    check(re.fullmatch(r'/data/app/[\w=/~+.-]+/base\.apk', apk), 'Need a single installed experimental APK')
    with args.apk.open('rb') as f:
        h = sha256()
        while chunk := f.read(1024*1024):
            h.update(chunk)
    check(shell('sha256sum', apk).split()[0].lower()==h.hexdigest(), 'Installed APK does not match --apk')
    return dict(apkSha256=h.hexdigest(), model=shell('getprop','ro.product.model'),
                api=int(shell('getprop','ro.build.version.sdk')), abi=shell('getprop','ro.product.cpu.abi'),
                device='emulator' if shell('getprop','ro.kernel.qemu')=='1' or
                args.serial.startswith('emulator-') else 'phone')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--stage', required=True, choices=('smoke', *STAGES))
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--folder', required=True, type=Path)
    args = parser.parse_args()
    args.folder.mkdir(exist_ok=True, parents=True)
    transport = 'serial:'+args.serial
    actual = identity(args, transport)
    target = args.folder/'device.json'
    if target.exists():
        check(read(target)==actual, 'Use a new folder when the device or build changes')
    else:
        target.write_text(json.dumps(actual, indent=2)+'\n', encoding='utf8')
    for arm in schedule(args.stage):
        saved = args.folder/arm.file()
        if saved.exists():
            validate(saved, arm)
            print('Already verified', saved.name, flush=True)
            continue
        print('Starting', saved.name, flush=True)
        temp = saved.with_suffix('.partial')
        check(identity(args, transport) == actual, 'Device or installed APK changed between arms')
        phone.run_instrument(args.adb, transport, PACKAGE, temp, arm.args())
        ready, _, _ = validate(temp, arm)
        check(all(ready[k]==actual[k] for k in ('model','api','abi')), 'Runtime device does not match')
        temp.rename(saved)
        print('Verified', saved.name, flush=True)


if __name__=='__main__':
    main()
