"""Synthetic release fixtures. No builds, real recordings or participant records."""
from contextlib import redirect_stdout
from importlib.util import module_from_spec, spec_from_file_location
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile


spec = spec_from_file_location('release', Path(__file__).resolve().parents[1] / 'release.py')
release = module_from_spec(spec)
spec.loader.exec_module(release)


class ReleasePrivacy(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        root = patch.object(release, 'ROOT', self.root)
        root.start()
        self.addCleanup(root.stop)

    def put(self, name, data=b'fixture'):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return path

    def test_local_folders_do_not_enter_source_archive_or_verification_receipt(self):
        required = {
            'app/src/main/java/example/data/Task.kt',
            'app/src/main/assets/demo_clips/control_a38.wav',
            'app/src/main/assets/dolphin-dialect/model.int8.onnx',
            'app/src/main/assets/vosk-model-cn/am/final.mdl',
            'app/libs/sherpa-onnx-2.0.2.aar',
            'desktop/assets/runtime_bundle.zip',
            'desktop/dependencies/sherpa-onnx.dll',
            'scripts/usability/现场试用.html',
        }
        for name in required:
            self.put(name)
        before = release.build_sources()
        self.assertEqual(set(before), required)
        for name in (
            'field-data/paired/device.json', 'data/noise/presto.wav',
            'benchmark-audio/clean/recording.wav', 'benchmark-runtime/engine.dll',
            'EchoGuard-Offline-Models-v2.6.0.zip', 'local.properties', 'signing.JKS',
        ):
            self.put(name)
        self.assertEqual(release.build_sources(), before)
        self.assertEqual({p.relative_to(self.root).as_posix() for p in release.source_files()}, required)

    def test_trial_exports_are_omitted_from_both_archives_and_loose_evidence(self):
        for name in ('README.md', 'THIRD_PARTY.md', 'licenses/NOTICE', 'docs/experiments/results.json',
                     'docs/校园真实场景试用验证表_模板.csv', 'scripts/field/record.js'):
            self.put(name)
        verification = self.root / 'artifacts/check'
        output = self.root / 'release/sample'
        private = (
            '听界-内部试用备份-3轮.json', 'scripts/field/听界记录-2组-123.csv',
            'docs/现场记录.csv', 'docs/听界配对评分 (1).csv', 'docs/S1-P1-01.wav',
            'docs/trials/session.jsonl', 'artifacts/check/听界-内部试用备份-4轮.json',
            'artifacts/check/reports/听界记录-3组-456.csv',
        )
        for name in private:
            self.put(name, b'private fixture')
        self.put('artifacts/check/reports/results.xml')
        self.put('artifacts/check/desktop/matching-performance.json')
        desktop = self.put('artifacts/check/desktop/' + release.EXE)
        apks = [dict(name=name, path=path, sha256=release.sha(self.put(path)))
                for name, path in release.APKS.items()]
        release.save(verification / 'verification-summary.json', dict(
            full_local_verification=True, build_sources=release.build_sources(),
            desktop_sha256=release.sha(desktop), apks=apks, verified_at='fixture', boundaries={}))
        with redirect_stdout(StringIO()):
            release.package(SimpleNamespace(verification=verification, output=output, build_id='fixture'))
        with ZipFile(output / 'EchoGuard-v2.6.0-source.zip') as source, \
                ZipFile(output.with_name('sample-complete.zip')) as bundle:
            self.assertIn('EchoGuard/scripts/field/record.js', source.namelist())
            self.assertIn('sample/docs/experiments/results.json', bundle.namelist())
            self.assertIn('sample/docs/校园真实场景试用验证表_模板.csv', bundle.namelist())
            self.assertIn('sample/evidence/reports/results.xml', bundle.namelist())
            for name in private:
                filename = Path(name).name
                self.assertFalse(any(p.endswith('/' + filename) for p in source.namelist()), name)
                self.assertFalse(any(p.endswith('/' + filename) for p in bundle.namelist()), name)
                self.assertTrue((self.root / name).is_file(), name)
