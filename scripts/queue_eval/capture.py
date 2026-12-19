"""Cache target-independent recognizer outputs for a paired Windows replay."""
import argparse
import base64
from concurrent.futures import ProcessPoolExecutor
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import time
import wave

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('replay', ROOT/'scripts/replay-review.py')
replay = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(replay)
DOLPHIN = ROOT/'app/src/main/assets/dolphin-dialect'
VOSK = ROOT/'app/src/main/assets/vosk-model-cn'


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def digest(data):
    return hashlib.sha256(data).hexdigest()


def capture(batch):
    runtime, cases, corpus, out = batch
    dec = replay.Decoder(runtime)
    kotlin = replay.kotlin()
    engine = subprocess.Popen([runtime/'dolphin.exe', DOLPHIN], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        vocab = kotlin.stdout.readline().strip().split('\t')
        if '[unk]' not in vocab:
            raise RuntimeError('Kotlin client did not start')
        grammar = json.dumps(vocab, ensure_ascii=False).encode()

        def dolphin(pcm):
            engine.stdin.write(base64.b64encode(pcm)+b'\n')
            engine.stdin.flush()
            data = engine.stdout.readline()
            if not data:
                raise RuntimeError('Dolphin stopped')
            return data.decode('utf-8').strip()

        # No target, label, scene or reference sentence is supplied to any recognizer.
        records = []
        for name, wav, expected in cases:
            path = (corpus/wav).resolve()
            if not path.is_relative_to(corpus.resolve()) or replay.sha(path) != expected:
                raise ValueError(f'Unexpected audio file for {name}')
            with wave.open(str(path), 'rb') as stream:
                if stream.getparams()[:3] != (1, 2, 16000):
                    raise ValueError(f'Expected 16 kHz mono PCM16 for {name}')
                pcm = stream.readframes(stream.getnframes())
            row = dict(id=name, sha256=expected, samples=len(pcm)//2)
            views = replay.exchange(kotlin, 'views', base64.b64encode(pcm).decode()).split('\t')
            filtered, slow = map(base64.b64decode, views)
            row.update(filteredSha256=digest(filtered), slowSha256=digest(slow))
            row['hostMs'] = {}

            def run(key, func, *args, **kwargs):
                t = time.perf_counter()
                row[key] = func(*args, **kwargs)
                row['hostMs'][key] = round((time.perf_counter()-t)*1000, 2)

            run('main', dec.decode, pcm, join=True)
            run('dialect', dolphin, pcm)
            run('retry', dolphin, slow)
            run('clean', dec.decode, filtered, join=True)
            run('nb', dec.decode, pcm, alternatives=True)
            run('nbClean', dec.decode, filtered, alternatives=True)
            run('fixed', dec.decode, pcm, grammar)
            run('fixedClean', dec.decode, filtered, grammar)
            print('captured',name,flush=True)
            records.append(row)
            out.write_text(json.dumps(dict(vocabulary=vocab, rows=records), ensure_ascii=False),encoding='utf8')
    finally:
        dec.close(dec.model)
        for proc in [engine, kotlin]:
            proc.stdin.close()
            proc.wait()
    return records


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime',type=Path,required=True)
    parser.add_argument('--corpus',type=Path,required=True)
    parser.add_argument('--manifest',type=Path,nargs='+',required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--workers',type=int,default=4,choices=range(1,9))
    args=parser.parse_args()
    if Path.cwd()!=ROOT:
        parser.error('Run from project root')
    cases=[(c['id'],c['audioFile'],c['audioSha256'].lower())
           for m in args.manifest for c in read(m)['cases']]
    if not cases or len({c[0] for c in cases})!=len(cases):
        raise ValueError('Case IDs must be unique')
    args.output.parent.mkdir(parents=True,exist_ok=True)
    tmp=args.output.parent/(args.output.stem+'-partials')
    tmp.mkdir(exist_ok=True)
    # Fixed sharding keeps the input sequence identical for each decoder instance.
    batches=[(args.runtime.resolve(),cases[k::args.workers],args.corpus,tmp/f'{k}.json')
             for k in range(min(len(cases),args.workers))]
    with ProcessPoolExecutor(max_workers=args.workers) as pool:
        rows={r['id']:r for part in pool.map(capture,batches) for r in part}
    files=[args.runtime/n for n in ['libvosk.dll','sherpa-onnx-c-api.dll','onnxruntime.dll','sherpa-onnx.dll']]
    files.extend([DOLPHIN/'model.int8.onnx',DOLPHIN/'tokens.txt',VOSK/'am/final.mdl',VOSK/'graph/HCLr.fst',VOSK/'graph/Gr.fst'])
    data=dict(workers=args.workers,modelHashes={f.name:replay.sha(f) for f in files},
              vocabulary=read(tmp/'0.json')['vocabulary'],rows=[rows[name] for name,_,_ in cases])
    args.output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    print('complete',len(rows))


if __name__=='__main__':
    main()
