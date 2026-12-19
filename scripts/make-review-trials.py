"""Create a separate synthetic stress set. Rate, voice and seed are fixed before scoring."""
import argparse
from array import array
import hashlib
import json
import math
from pathlib import Path
import random
import subprocess
import sys
import tempfile
import wave

# Each task has one actual call and one confuser (longer number, different prefix, swap or context).
pairs = [
    ('A67', '爱六十七', '爱六百七十'),
    ('B43', '比四十三', '弟四十三'),
    ('C81', '西八十一', '西十八'),
    ('D27', '弟二十七', '弟二十九'),
    ('F52', '艾弗五十二', '艾弗五百二十'),
    ('K96', '凯九十六', '九十六'),
    ('L04', '艾尔零四', '艾尔四十'),
    ('H39', '艾尺三十九', '爱三十九'),
    ('6831', '六八三一', '六八一三'),
    ('4072', '四零七二', '四零七三'),
    ('2506', '二五零六', '二五零六八'),
    ('7319', '七三一九', '七三九一'),
]
contexts = [('43', '请到四十三号窗口领取物品'), ('81', '车厢温度为八十一度'),
            ('67', '这件衣服打折后只要六十七元'), ('27', '请前往二十七号柜台办理手续')]


def trials():
    for idx, (target, yes, no) in enumerate(pairs):
        tail = ['号顾客到自提区领取商品', '号到服务台领取包裹', '号顾客到药房取药'][idx % 3]
        yield target, 'pos', '请' + yes + tail
        yield target, 'neg', '请' + no + tail
    for target, sentence in contexts:
        yield target, 'neg', sentence


def mix(pcm, seed):
    # Measure speech power over the first-to-last active sample, including internal gaps.
    active = [i for i, value in enumerate(pcm) if abs(value) > 160]
    start, end = active[0], active[-1] + 1
    rng = random.Random(seed)
    noise, previous = [], 0
    for _ in pcm:
        previous = .86 * previous + rng.gauss(0, 1)
        noise.append(previous)
    power = lambda x: sum(v*v for v in x[start:end])
    gain = math.sqrt(power(pcm) / (power(noise) * 10**.8))
    summed = [s + n * gain for s, n in zip(pcm, noise)]
    scale = min(1., 32000 / max(map(abs, summed)))
    return array('h', (round(value * scale) for value in summed))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path)
    folder = parser.parse_args().folder.resolve()
    folder.mkdir(parents=True, exist_ok=True)
    assert sys.byteorder == 'little'
    with tempfile.TemporaryDirectory(dir=folder) as tmp:
        source = Path(tmp)
        items = list(trials())
        (source / 'lines.txt').write_text('\n'.join(t for _, _, t in items), encoding='utf-8-sig')
        subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', """
            $ErrorActionPreference='Stop'
            $voice=New-Object -ComObject SAPI.SpVoice
            $voice.Voice=$voice.GetVoices('Name=Microsoft Huihui Desktop').Item(0)
            $i=0
            foreach($line in Get-Content -Encoding UTF8 lines.txt) {
                $voice.Rate=($i % 3)-1
                $stream=New-Object -ComObject SAPI.SpFileStream
                $stream.Format.Type=18
                $stream.Open((Join-Path $PWD "$i.wav"),3,$false)
                try {
                    $voice.AudioOutputStream=$stream
                    [void]$voice.Speak($line)
                } finally { $stream.Close() }
                $i++
            }
        """], cwd=source, check=True)
        cases = []
        for idx, (target, kind, sentence) in enumerate(items):
            with wave.open(str(source / f'{idx}.wav'), 'rb') as wav:
                assert wav.getparams()[:3] == (1, 2, 16000)
                raw = array('h', wav.readframes(wav.getnframes()))
            for variant, samples in [('clean', raw), ('noise8', mix(raw, 20261219 + idx))]:
                name = f'new_{idx:02}_{variant}'
                path = folder / (name + '.wav')
                with wave.open(str(path), 'wb') as wav:
                    wav.setparams((1, 2, 16000, 0, 'NONE', 'not compressed'))
                    wav.writeframes(samples.tobytes())
                cases.append(dict(id=name, target=target, kind=kind + '_' + variant, sentence=sentence,
                                  audioFile=path.name, audioSha256=hashlib.sha256(path.read_bytes()).hexdigest()))
        (folder / 'extra.json').write_text(json.dumps(dict(voice='Microsoft Huihui Desktop', cases=cases),
                                                     ensure_ascii=False, indent=2) + '\n', encoding='utf8')
        print(len(cases), 'synthetic audio files')


if __name__ == '__main__':
    main()
