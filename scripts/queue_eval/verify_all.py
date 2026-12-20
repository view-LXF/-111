"""Verify recorded evidence offline. No ADB calls, network access, playback or microphone use."""
from argparse import ArgumentParser
from pathlib import Path
from tempfile import TemporaryDirectory
from subprocess import run
import sys
from report import ROOT, RUNS, check, read, load_all, indexed, digest
import ordinary
import android_score
import nearfield
import repeat_report
import platforms
import window_probe
import emulator
import shared_display
import back_to_back
import recall_window
import counter_check

DATA = ROOT / 'docs/experiments'
HERE = Path(__file__).resolve().parent


def read_checks():
    rows, _ = load_all()
    check(len(rows) == 493, 'Missing legacy or holdout data')
    print('PASS  493 desktop decisions and group totals', flush=True)
    for folder, manifest, score, n in [('restaurant','restaurant','score',672),('roles','roles','frozen-score',576)]:
        base = DATA / folder
        obs_path = base / 'observations.json'
        manifest_path = base / (manifest + '.json')
        cases = indexed(read(manifest_path)['cases'])
        output = read(base / (score + '.json'))
        rec = indexed(read(obs_path)['rows'])
        actual = indexed(output['rows'])
        check(len(cases) == n and list(cases) == list(rec) == list(actual), 'Row ordering or count')
        check(all(rec[k]['sha256'] == c['audioSha256'].lower() and
                  actual[k]['target'] == c['target'] and actual[k]['kind'] == c['kind'] and
                  actual[k]['positive'] == c['kind'].startswith('pos') for k,c in cases.items()), 'Stimulus ID or intent')
        check(output.get('manifestSha256Lf',output.get('sourceSha256Lf')) == digest(manifest_path)
              and output['observationsSha256Lf'] == digest(obs_path), 'Changed input data')
        print(f'PASS  {folder} ({n} file and label associations)', flush=True)
    speech = DATA / 'ordinary-speech'
    ordinary.audit(speech / 'selection.json',read(speech / 'results.json'))
    print('PASS  external read-speech counts', flush=True)
    phone = DATA / 'android-pairs'
    offline = read(phone / 'holdout.json')
    check(offline['complete'] and offline['stage']=='holdout', 'Incomplete Android table')
    android_score.audit(offline)
    check(platforms.summary(offline)==read(phone/'platforms.json'),'Platform comparison mismatch')
    print('PASS  Android paired order, decisions, timing and group totals', flush=True)
    air = read(phone / 'air.json')
    nearfield.audit(air)
    check(air['device']==offline['device'], 'Different Android build or device')
    print('PASS  speaker order, source files, recorded levels and group totals', flush=True)
    repeat_report.gather(DATA/'android-repeat')
    print('PASS  second phone build, paired transitions and process readings (offline files only)', flush=True)

    run([sys.executable,'-B','-X','utf8',HERE/'paired_robustness.py','--verify'],cwd=ROOT,check=True)
    emulator.audit(read(DATA/'emulator/results.json'))
    print('PASS  emulator OCR, notification, reminder stop and resource counts', flush=True)
    manual=DATA/'recall'
    check(shared_display.calculate(manual/'readings.json')==read(manual/'shared.json'),'Manual comparison drift')
    back_to_back.audit(read(manual/'two-calls.json'))
    recall_window.audit(read(manual/'adaptive.json'))
    print('PASS  manual readings, tap timing, two-call and de-identified speech counts', flush=True)
    counter_check.verify_all()
    print('PASS  292 unique synthetic WAV links, models, policy snapshots and 168 + 150 + 174 assignments', flush=True)


def kotlin_checks(source):
    classes = ROOT/'app/build/tmp/kotlin-classes/debugUnitTest/com/echoguard/app/ReviewReplay.class'
    check(classes.is_file(), 'Build :app:compileDebugUnitTestKotlin with Gradle first.')
    with TemporaryDirectory(dir=ROOT/'app/build') as temp:
        out = Path(temp)/'result.json'

        def compare(script, expected, *args):
            check(not out.exists(), 'Stale scratch path')
            cmd = [sys.executable,'-X','utf8',HERE/(script+'.py'),*args,
                   '--report' if script=='verify_baseline' else '--output',out]
            p = run(cmd, cwd=ROOT, stdout=-1, encoding='utf8')
            if p.returncode:
                print(p.stdout)
                p.check_returncode()
            check(read(out)==read(expected), f'Recalculated JSON differs from {expected}')
            print('PASS ',expected.relative_to(DATA).as_posix(), flush=True)
            out.unlink()

        base = DATA / 'queue-guard'
        for label,(manifest,obs,n) in RUNS.items():
            compare('score', base/(label+'-score.json'), '--observations',obs,'--manifest',manifest)
        flags = ['--source',source.resolve()] if source else []
        compare('verify_baseline',base/'baseline-check.json',*flags)
        p = DATA / 'pronunciation'
        compare('cross_score',p/'score.json','--observations',p/'observations.json')
        compare('letter_check',p/'letter-score.json','--study','crossed','--observations',p/'observations.json',
                '--source',p/'score.json')
        r = DATA / 'restaurant'
        compare('letter_check',r/'score.json','--study','independent','--observations',r/'observations.json',
                '--source',r/'restaurant.json')
        v = DATA / 'roles'
        compare('delivery',v/'regression.json')
        compare('score',v/'frozen-score.json','--observations',v/'observations.json','--manifest',v/'roles.json')
        compare('delivery',v/'delivery.json','--roles')
        compare('delivery',v/'current.json','--current')
        compare('counter_check', counter_check.DATA/'initial/current.json')
        compare('counter_check', counter_check.DATA/'followup/current.json', '--followup')
        compare('counter_check', counter_check.DATA/'challenge/current.json', '--challenge')
        c=DATA/'recall'
        compare('shared_display',c/'shared.json','--readings',c/'readings.json')
        back_to_back.audit(read(c/'two-calls.json'),True)
        print('PASS  recall/two-calls.json', flush=True)
        d = DATA/'digital'
        window_probe.calculate(d/'probe.json',d/'observations.json',out)
        check(read(out)==read(d/'score.json'),'Signal study mismatch')
        print('PASS  digital/score.json', flush=True)


if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('--kotlin',action='store_true',help='Also recompute all synthetic desktop policy decisions')
    parser.add_argument('--source',type=Path,help='Optional extracted comparison sources from 6254cf4')
    args=parser.parse_args()
    read_checks()
    if args.kotlin:
        bundled=ROOT/'comparison/6254cf4'
        kotlin_checks(args.source or (bundled if bundled.is_dir() else None))
