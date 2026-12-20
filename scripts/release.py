"""Portable verification receipts, APK checks and packaging for EchoGuard 2.6.0."""
from fnmatch import fnmatchcase
from pathlib import Path
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent.parent
SKIP = {'.gradle', 'build', 'release', '.git', '.idea', 'artifacts', '__pycache__'}
# Match the local study directories in .gitignore without excluding source packages named "data".
LOCAL_ROOTS = {'field-data', 'data', 'benchmark-audio', 'benchmark-runtime'}
# Trial tools can also save exports outside those directories. Public tables are reviewed separately.
LOCAL_PATTERNS = (
    'local.properties', '.env*', '*.jks', '*.keystore', '*.pyc', 'echoguard-offline-models-*.zip',
    '*.jsonl', '听界-内部试用备份*.json', '听界-匿名试用汇总*.md', '听界记录-*.csv',
    '听界配对评分*.csv', '现场记录*.csv', 's[0-9]*-p[0-9]*-*.wav',
)
APKS = {
    'EchoGuard-v2.6.0-arm64-v8a.apk': 'app/build/outputs/apk/release/app-arm64-v8a-release.apk',
    'EchoGuard-v2.6.0-universal.apk': 'app/build/outputs/apk/release/app-universal-release.apk',
    'EchoGuard-v2.6.0-x86_64.apk': 'app/build/outputs/apk/release/app-x86_64-release.apk',
    'EchoGuard-WearOS-v2.6.0.apk': 'wear/build/outputs/apk/watch/release/wear-watch-release.apk',
    'EchoGuard-Companion-v2.6.0.apk': 'wear/build/outputs/apk/companion/release/wear-companion-release.apk',
}
EXE = 'EchoGuard-Desktop-v2.6.0.exe'

def sha(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()

def read(path):
    raw = path.read_bytes()
    return raw.decode('utf-16' if raw.startswith((b'\xff\xfe', b'\xfe\xff')) else 'utf-8-sig')

def save(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')

def local_only(path):
    name = path.name.casefold()
    return (name in SKIP or (path.parent == ROOT and name in LOCAL_ROOTS)
            or any(fnmatchcase(name, pattern) for pattern in LOCAL_PATTERNS)
            or path.is_symlink())

def ignore_local(directory, names):
    return {name for name in names if local_only(Path(directory) / name)}

def source_files():
    for base, dirs, files in os.walk(ROOT):
        ignored = ignore_local(base, dirs + files)
        dirs[:] = sorted(set(dirs) - ignored)
        for name in sorted(set(files) - ignored):
            yield Path(base) / name

def build_sources():
    # Documentation may be refreshed from the completed results after verification.
    return {p.relative_to(ROOT).as_posix(): sha(p) for p in source_files()
            if p.relative_to(ROOT).parts[0] not in {'docs', 'licenses'} and p.suffix.lower() != '.md'}

def sdk():
    env = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if env:
        return Path(env)
    value = next(l.split('=', 1)[1] for l in read(ROOT / 'local.properties').splitlines() if l.startswith('sdk.dir='))
    return Path(re.sub(r'\\(.)', r'\1', value))

def validate_apks(out):
    build_tools = sdk() / 'build-tools/35.0.0'
    results = []
    for name, relative in APKS.items():
        path = ROOT / relative
        assert path.is_file(), f'Missing APK: {path}'
        record = {'name': name, 'path': relative, 'sha256': sha(path), 'bytes': path.stat().st_size}
        for label, cmd in [
            ('metadata', [str(build_tools / 'aapt2.exe'), 'dump', 'badging', str(path)]),
            ('signature', [str(build_tools / 'apksigner.bat'), 'verify', '--verbose', '--print-certs', str(path)]),
            ('alignment', [str(build_tools / 'zipalign.exe'), '-c', '-p', '4', str(path)])]:
            result = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
            text = result.stdout.decode('utf-8', errors='replace')
            (out / (name + '.' + label + '.log')).write_text(text, encoding='utf-8')
            assert result.returncode == 0, f'{name}: {label} failed'
            record[label] = True
            if label == 'metadata':
                package = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", text)
                assert package, f'{name}: package metadata missing'
                record.update(application_id=package[1], version_code=int(package[2]), version=package[3])
                assert record['version'] == '2.6.0'
        if name.startswith('EchoGuard-v2.6.0-'):
            with zipfile.ZipFile(path) as z:
                assert any(b'BroadcastChangeDetector' in z.read(n) for n in z.namelist() if n.endswith('.dex')), 'New detector absent from phone APK'
        results.append(record)
    save(out / 'apk-validation.json', {'all_passed': True, 'apks': results})
    return results

def finalize(args):
    out = args.verification
    assert json.loads(read(out / 'verification-source-start.json')) == build_sources(), 'Source changed during verification; rerun verification'
    checks, summary = {}, {'version': '2.6.0', 'verified_at': dt.datetime.now(dt.timezone.utc).isoformat()}
    if args.android:
        xmls = list((ROOT / 'app/build/test-results/testDebugUnitTest').glob('TEST-*.xml'))
        roots = [ET.parse(p).getroot() for p in xmls]
        counts = {k: sum(int(x.get(k, 0)) for x in roots) for k in ['tests', 'failures', 'errors', 'skipped']}
        assert counts['tests'] >= 64 and not any(counts[k] for k in ['failures', 'errors', 'skipped']), counts
        reports = out / 'reports'
        reports.mkdir(exist_ok=True)
        for p in xmls:
            shutil.copy2(p, reports / p.name)
        for rel in ['app/build/reports/lint-results-debug.xml', 'wear/build/reports/lint-results-watchDebug.xml', 'wear/build/reports/lint-results-companionDebug.xml']:
            p = ROOT / rel
            assert not [i for i in ET.parse(p).getroot().findall('issue') if i.get('severity') in {'Error', 'Fatal'}], rel
            shutil.copy2(p, reports / (p.parts[-4] + '-' + p.name))
        summary['android_junit'] = counts
        summary['apks'] = validate_apks(out)
        checks['android'] = True
    if args.desktop:
        log = read(out / 'desktop-tests.log')
        match = re.search(r'RESULT tests=(\d+) failures=(\d+)', log)
        assert match and int(match[2]) == 0 and int(match[1]) >= 39
        summary['desktop_tests'] = int(match[1])
        summary['desktop_sha256'] = sha(out / 'desktop' / EXE)
        checks['desktop'] = True
        checks['ocr'] = 'PASS Windows OCR actual image' in log
        checks['speech'] = 'PASS actual Vosk streaming controls and unbiased noise review' in log
        for requested in ['ocr', 'speech']:
            assert not getattr(args, requested) or checks[requested], requested
        if args.android:
            assert (out / 'interop-kotlin.log').is_file() and 'PASS decode Kotlin encrypted packet' in read(out / 'interop-csharp.log')
            checks['interop'] = True
        if args.ui:
            paths = list(out.glob('ui-*/desktop-ui-results.json'))
            assert len(paths) == 1, 'Use a fresh verification directory'
            ui = json.loads(read(paths[0]))
            assert len(ui['passed']) == 16 and not ui['failures']
            summary['ui_checks'] = ui['passed']
            checks['ui'] = True
        if args.hardware:
            assert (out / 'audio-session.log').is_file() and (out / 'microphone.log').is_file()
            checks['hardware'] = True
    summary['checks'] = checks
    summary['full_local_verification'] = all(checks.get(k) for k in ['android', 'desktop', 'ocr', 'speech', 'interop', 'ui', 'hardware'])
    summary['build_sources'] = build_sources()
    summary['boundaries'] = {'android_hardware_tested': False, 'wear_hardware_tested': False,
        'field_accuracy_measured': False, 'battery_measured': False, 'end_to_end_latency_measured': False}
    save(out / 'verification-summary.json', summary)
    print('VERIFICATION_RECEIPT full_local_verification=' + str(summary['full_local_verification']))

def package(args):
    verification, output = args.verification, args.output
    receipt = json.loads(read(verification / 'verification-summary.json'))
    assert receipt['full_local_verification'], 'Full verification is required before packaging'
    assert receipt['build_sources'] == build_sources(), 'Source changed since verification'
    assert receipt['desktop_sha256'] == sha(verification / 'desktop' / EXE), 'Desktop binary changed after verification'
    for item in receipt['apks']:
        assert sha(ROOT / item['path']) == item['sha256'], 'APK changed after verification: ' + item['name']
    output.mkdir(parents=True, exist_ok=False)
    for item in receipt['apks']:
        shutil.copy2(ROOT / item['path'], output / item['name'])
    shutil.copy2(verification / 'desktop' / EXE, output / EXE)
    shutil.copytree(ROOT / 'docs', output / 'docs', ignore=ignore_local)
    shutil.copytree(ROOT / 'licenses', output / 'licenses', ignore=ignore_local)
    for name in ['README.md', 'THIRD_PARTY.md']:
        shutil.copy2(ROOT / name, output / 'docs' / name)
    evidence = output / 'evidence'
    evidence.mkdir()
    for p in verification.iterdir():
        if p.is_file() and p.suffix in {'.json', '.log'} and not local_only(p):
            shutil.copy2(p, evidence / p.name)
    shutil.copytree(verification / 'reports', evidence / 'reports', ignore=ignore_local)
    audio = verification / 'desktop/evaluation-audio'
    if audio.is_dir():
        shutil.copytree(audio, evidence / 'evaluation-audio', ignore=ignore_local)
    shutil.copy2(verification / 'desktop/matching-performance.json', evidence / 'matching-performance.json')
    for ui in verification.glob('ui-*'):
        dest = evidence / 'ui'
        dest.mkdir(exist_ok=True)
        for p in ui.iterdir():
            if p.is_file() and p.suffix in {'.png', '.json', '.log'} and not local_only(p):
                shutil.copy2(p, dest / p.name)
    save(output / 'build-info.json', {'version': '2.6.0', 'build_id': args.build_id, 'verification': receipt['verified_at'],
        'boundaries': receipt['boundaries'], 'source_policy': 'Binaries and build sources bound by SHA256 verification receipt'})
    (output / '开始使用.txt').write_text(
        '听界 EchoGuard 2.6.0 方言增强版 验证构建 ' + args.build_id + '\n\n'
        '普通安卓手机：EchoGuard-v2.6.0-arm64-v8a.apk\nWindows：EchoGuard-Desktop-v2.6.0.exe\n'
        'WearOS / 安卓第二屏：分别使用 WearOS / Companion APK。\n'
        '安装与配对：docs/QUICKSTART-v2.1.md\n本次结果：docs/VALIDATION-v2.1.md、evidence/verification-summary.json\n'
        '本地测试签名。真机和真实场景状态以随包验收记录为准。\n', encoding='utf-8')
    source_zip = output / 'EchoGuard-v2.6.0-source.zip'
    with zipfile.ZipFile(source_zip, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for p in source_files():
            z.write(p, 'EchoGuard/' + p.relative_to(ROOT).as_posix())
    assert receipt['build_sources'] == build_sources(), 'Source changed while packaging'
    files = sorted(p for p in output.rglob('*') if p.is_file())
    manifest = {p.relative_to(output).as_posix(): sha(p) for p in files}
    (output / 'SHA256SUMS.txt').write_text(''.join(v + '  ' + k + '\n' for k, v in manifest.items()), encoding='utf-8')
    for name, expected in manifest.items():
        assert sha(output / name) == expected
    bundle = output.parent / (output.name + '-complete.zip')
    assert not bundle.exists(), 'Output bundle already exists'
    with zipfile.ZipFile(bundle, 'w', zipfile.ZIP_STORED) as z:
        for p in sorted(output.rglob('*')):
            if p.is_file():
                z.write(p, output.name + '/' + p.relative_to(output).as_posix())
    for p in [source_zip, bundle]:
        with zipfile.ZipFile(p) as z:
            assert z.testzip() is None, str(p)
    Path(str(bundle) + '.sha256').write_text(sha(bundle) + '  ' + bundle.name + '\n', encoding='utf-8')
    # Promote only the binaries that have just passed receipt and archive validation.
    for name in [*APKS, EXE]:
        shutil.copy2(output / name, ROOT / 'release' / name)
    print('RELEASE_READY ' + str(bundle))
    print('MANIFEST files=' + str(len(manifest)) + ' mismatches=0')

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['snapshot', 'finalize', 'package'])
    parser.add_argument('--verification', type=Path, required=True)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--build-id', default=dt.datetime.now(dt.timezone(dt.timedelta(hours=8))).strftime('%Y%m%d-%H%M%S'))
    for flag in ['android', 'desktop', 'ocr', 'speech', 'ui', 'hardware']:
        parser.add_argument('--' + flag, action='store_true')
    args = parser.parse_args()
    args.verification.mkdir(parents=True, exist_ok=True)
    if args.command == 'snapshot':
        save(args.verification / 'verification-source-start.json', build_sources())
    elif args.command == 'finalize':
        finalize(args)
    else:
        assert args.output is not None, '--output is required'
        package(args)

if __name__ == '__main__':
    main()
