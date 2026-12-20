"""Replay synthetic audio through the app's Kotlin filter and decision code with desktop Vosk."""
import argparse
import base64
import ctypes as c
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import wave

ROOT = Path(__file__).resolve().parents[1]
ARCHIVE = ROOT / 'docs/experiments/2026-12-12/phone-offline-113.json'


def manifest_digest(path):
    # Ignore Git checkout line endings, but check WAVs and native libraries byte for byte.
    return hashlib.sha256(path.read_text(encoding='utf-8').encode('utf-8')).hexdigest()


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


class Decoder:
    def __init__(self, runtime):
        runtime = runtime.resolve()
        self.directory = os.add_dll_directory(str(runtime))
        self.lib = c.CDLL(str(runtime / 'libvosk.dll'))

        def function(name, result, *args):
            func = getattr(self.lib, 'vosk_' + name)
            func.argtypes, func.restype = args, result
            return func

        p, s, f, i = c.c_void_p, c.c_char_p, c.c_float, c.c_int
        function('set_log_level', None, i)(-1)
        self.model = function('model_new', p, s)(b'app/src/main/assets/vosk-model-cn')
        if not self.model:
            raise RuntimeError('Vosk model not installed')
        self.standard = function('recognizer_new', p, p, f)
        self.restricted = function('recognizer_new_grm', p, p, f, s)
        self.accept = function('recognizer_accept_waveform', i, p, s, i)
        self.max_alternatives = function('recognizer_set_max_alternatives', None, p, i)
        self.result = function('recognizer_result', s, p)
        self.final = function('recognizer_final_result', s, p)
        self.free = function('recognizer_free', None, p)
        self.close = function('model_free', None, p)

    def decode(self, pcm, grammar=None, *, alternatives=False, join=False, separator=""):
        rec = self.restricted(self.model, 16000, grammar) if grammar else self.standard(self.model, 16000)
        if not rec:
            raise RuntimeError('Vosk recognizer unavailable')
        try:
            if alternatives:
                self.max_alternatives(rec, 3)

            def texts(result):
                value = json.loads(result)
                return [v.get('text', '') for v in value.get('alternatives', [value])]
            parts = []
            for offset in range(0, len(pcm), 3200):
                frame = pcm[offset:offset + 3200]
                status = self.accept(rec, frame, len(frame))
                if status < 0:
                    raise RuntimeError('Vosk waveform rejected')
                if status:
                    parts.extend(texts(self.result(rec)))
            parts.extend(texts(self.final(rec)))
            parts = [p.replace(' ', '') for p in parts if p.strip()]
            if alternatives:
                return list(dict.fromkeys(parts))[:24]
            if join:
                return separator.join(parts)
            return parts[0] if len(parts) == 1 else ''
        finally:
            self.free(rec)


def kotlin(classes=None):
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches/modules-2/files-2.1'
    classes = classes or ROOT / 'app/build/tmp/kotlin-classes'
    cp = [classes / 'debug', classes / 'debugUnitTest',
          next(cache.glob('org.jetbrains.kotlin/kotlin-stdlib/1.9.24/*/kotlin-stdlib-1.9.24.jar')),
          next(cache.glob('com.belerweb/pinyin4j/2.5.1/*/pinyin4j-2.5.1.jar'))]
    java = Path(os.environ['JAVA_HOME']) / ('bin/java.exe' if os.name=='nt' else 'bin/java') if 'JAVA_HOME' in os.environ else 'java'
    # Newer Windows JVMs can still select the system code page for redirected stdout.
    return subprocess.Popen([java, '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8',
                             '-cp', os.pathsep.join(map(str, cp)),
                             'com.echoguard.app.ReviewReplay'], stdin=subprocess.PIPE,
                            stdout=subprocess.PIPE, text=True, encoding='utf8')


def exchange(proc, *args):
    proc.stdin.write('\t'.join(args) + '\n')
    proc.stdin.flush()
    line = proc.stdout.readline()
    if not line:
        raise RuntimeError('Compile :app:compileDebugUnitTestKotlin first')
    return line.rstrip('\r\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--corpus', type=Path, required=True)
    parser.add_argument('--runtime', type=Path, required=True, help='Windows folder with libvosk.dll and its dependencies')
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--extra', action='store_true', help='Use new synthetic trials instead of the archived 113')
    args = parser.parse_args()
    if Path.cwd() != ROOT:
        parser.error('Run from the repository root')
    manifest = args.corpus / 'extra.json' if args.extra else ARCHIVE
    cases = json.loads(manifest.read_text(encoding='utf8'))['cases']
    assert len({x['id'] for x in cases}) == len(cases)
    if not args.extra:
        assert len(cases) == 113
    decoder = Decoder(args.runtime)
    proc = kotlin()
    rows = []
    try:
        words = proc.stdout.readline().strip().split('\t')
        assert '[unk]' in words
        grammar = json.dumps(words, ensure_ascii=False).encode()
        for index, case in enumerate(cases):
            path = args.corpus / case['audioFile']
            assert sha(path) == case['audioSha256'].lower(), path
            with wave.open(str(path), 'rb') as wav:
                assert wav.getparams()[:3] == (1, 2, 16000)
                pcm = wav.readframes(wav.getnframes())
            primary = decoder.decode(pcm) if args.extra else case['syntheticDecodedText']
            start = time.perf_counter()
            filtered = base64.b64decode(exchange(proc, 'filter', base64.b64encode(pcm).decode()))
            raw_text, clean_text = decoder.decode(pcm, grammar), decoder.decode(filtered, grammar)
            raw_id, clean_id, match, plain = exchange(
                proc, 'score', case['target'], primary, raw_text, clean_text).split('\t')
            assert match in ('NONE', 'FUZZY_SUSPECT')
            baseline = case.get('finalDecision', 'MISS' if plain == 'NONE' else 'MATCH')
            added = baseline == 'MISS' and match == 'FUZZY_SUSPECT'
            rows.append(dict(id=case['id'], kind=case['kind'], target=case['target'], baseline=baseline,
                             primary=primary, raw=raw_text, filtered=clean_text, rawCode=raw_id,
                             filteredCode=clean_id, accepted=match != 'NONE', addedReview=added,
                             hostMs=round((time.perf_counter() - start) * 1000, 2)))
            if index % 10 == 0:
                print(index + 1, 'of', len(cases), flush=True)
    finally:
        decoder.close(decoder.model)
        proc.stdin.close()
        proc.wait()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    report = dict(protocol='host-full-vocabulary' if args.extra else 'archived-phone-plus-host-review',
                  manifestSha256Lf=manifest_digest(manifest), voskSha256=sha(args.runtime / 'libvosk.dll'),
                  grammar=words, rows=rows)
    args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
    print('Additional manual reviews:', [r['id'] for r in rows if r['addedReview']])


if __name__ == '__main__':
    main()
