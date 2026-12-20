"""Prepare paired field trials and score complete A/B records. Python 3.9+, standard library."""
import argparse
import csv
from math import ceil
from pathlib import Path
from random import Random
from statistics import median

SCENES = ('取餐区', '候诊区模拟', '服务大厅模拟')
ENDINGS = ('号顾客请取餐', '号请到诊室就诊', '号请到柜台办理')
COLUMNS = ['编号', '场景', '说话人', '监听目标', '播放顺序', 'A结果', 'A延迟毫秒', 'B结果', 'B延迟毫秒', '备注']
OUTCOMES = ('自动', '核对', '无')
SEED = 20261219


SPEAKERS = ('P1', 'P2', 'P3', 'P4')
LETTER_SCENES = ('两位排号', '三位排号')


def letter_plan(speaker):
    """Separate diagnostic. One speaker, eight customer calls and eight confusers."""
    if speaker not in SPEAKERS:
        raise ValueError('Unknown speaker')
    index = SPEAKERS.index(speaker)
    rng = Random(SEED + 1 + index)
    for block, (scene, number) in enumerate(zip(LETTER_SCENES, ('63', '428'))):
        gated, other = ('H', 'A') if block == 0 else ('A', 'H')
        base = '号顾客取餐'
        cases = [
            (other, base, '请' + gated + number + base),
            (gated, '号顾客到窗口取餐', '请到' + gated + number + '号取餐窗口'),
            ('D', base, '请第' + number + base),
            ('B', base, '请' + number + base if block == 0 else '请到B' + number + '号人工服务窗口办理'),
        ]
        trials = []
        for i, (letter, tail, negative) in enumerate(cases):
            target = letter + number
            orders = ('AB', 'BA') if (i + index + block) % 2 == 0 else ('BA', 'AB')
            trials.append((target, '请' + target + tail, '正', orders[0]))
            trials.append((target, negative, '负', orders[1]))
        rng.shuffle(trials)
        for i, (target, script, truth, order) in enumerate(trials, 1):
            yield [f'S{block+4}-{speaker}-{i:02d}', scene, speaker, target, order], script, truth


def plan(letters=None):
    if letters is not None:
        yield from letter_plan(letters)
        return
    rng = Random(SEED)
    # Six target calls and six confusers per speaker in each scene. One speaker per recording.
    ids = iter(rng.sample(range(100, 900), 72))
    for scene, ending in zip(SCENES, ENDINGS):
        for s in range(1, 5):
            trials = []
            for j in range(6):
                number = str(next(ids))
                letter = ('A', 'B', 'F', '', '', '')[j]
                target = letter + number
                confuser = ['B' + number, target + '0', target[:-1] + str((int(number[-1])+1)%10),
                            number + '1', 'C' + number, ''][j]
                trials.append((target, '请' + target + ending, '正'))
                negative = '请' + confuser + ending if confuser else '请到' + number + '号窗口咨询'
                trials.append((target, negative, '负'))
            rng.shuffle(trials)
            orders = ['AB', 'BA'] * 6
            rng.shuffle(orders)
            for j, ((target, script, truth), order) in enumerate(zip(trials, orders)):
                code = 'S%d-P%d-%02d' % (SCENES.index(scene)+1, s, j+1)
                yield [code, scene, 'P%d'%s, target, order], script, truth


def prepare(folder, letters=None):
    folder.mkdir(parents=True, exist_ok=True)
    trials = list(plan(letters))
    sheets = {
        '播报稿.csv': [['编号', '场景', '说话人', '念稿内容']] + [meta[:3]+[text] for meta,text,_ in trials],
        '现场记录.csv': [COLUMNS] + [meta+['']*5 for meta,_,_ in trials],
        '单独保管的答案.csv': [['编号', '正负']] + [[meta[0],truth] for meta,_,truth in trials],
    }
    if any((folder / name).exists() for name in sheets):
        raise SystemExit('目标中已有表格，请用空目录。')
    for name, rows in sheets.items():
        with (folder / name).open('x', encoding='utf-8-sig', newline='') as f:
            csv.writer(f).writerows(rows)


def score(path, letters=None):
    expected = {meta[0]:(meta, truth) for meta,_,truth in plan(letters)}
    records = []
    with path.open(encoding='utf-8-sig', newline='') as f:
        reader = csv.reader(f)
        if next(reader, []) != COLUMNS:
            raise SystemExit('列名或顺序被改动，请使用原表头。')
        for row in reader:
            if len(row) != len(COLUMNS) or row[0] not in expected:
                raise SystemExit('编号重复、未知或列数错误，行 %d' % reader.line_num)
            meta, truth = expected.pop(row[0])
            if row[:5] != meta:
                raise SystemExit(row[0] + ' 的预设条件有改动。')
            for result, latency in [(row[5],row[6]), (row[7],row[8])]:
                if result not in OUTCOMES:
                    raise SystemExit(row[0] + ' 请填写自动、核对或无。空白不算漏检。')
                if latency and (result == '无' or len(latency) > 8 or not latency.isascii() or not latency.isdecimal()):
                    raise SystemExit(row[0] + ' 仅有提示时可填不超过八位的非负整数毫秒数。')
            records.append((truth, row))
    if expected:
        raise SystemExit('仍缺 %d 条记录。' % len(expected))
    scenes = LETTER_SCENES if letters else SCENES
    groups = [('全部', records)] + [(s, [(t,r) for t,r in records if r[1] == s]) for s in scenes]
    if letters:
        groups.extend((c + ' 开头', [(t,r) for t,r in records if r[3].startswith(c)]) for c in 'AHDB')
    for scene, subset in groups:
        positive, negative = [[r for t,r in subset if t == label] for label in ('正','负')]
        print('\n%s | 正 %d 负 %d' % (scene, len(positive), len(negative)))
        for version, i in [('A',5), ('B',7)]:
            hits = [r for r in positive if r[i] != '无']
            times = sorted(int(r[i+1]) for r in hits if r[i+1])
            print('%s | 自动 %d 核对 %d 漏检 %d 提示覆盖 %.1f%% | 误自动 %d 误核对 %d' % (
                version, sum(r[i]=='自动' for r in positive), sum(r[i]=='核对' for r in positive),
                len(positive)-len(hits), 100*len(hits)/len(positive),
                sum(r[i]=='自动' for r in negative), sum(r[i]=='核对' for r in negative)))
            if times:
                # Eight integer digits and a possible half millisecond, as in the web scorer.
                print('  正样本延迟 n=%d/%d 中位数 %.9g ms P95 %d ms' % (
                    len(times),len(hits),median(times),times[ceil(.95*len(times))-1]))
        for rows, label in [(positive,'正样本提示'),(negative,'负样本误提示')]:
            print('  %s | 仅 A %d 仅 B %d' % (
                label, sum(r[5]!='无' and r[7]=='无' for r in rows),
                sum(r[5]=='无' and r[7]!='无' for r in rows)))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--letters', choices=SPEAKERS, help='Score or prepare the separate 16-clip letter check')
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--prepare', type=Path)
    group.add_argument('--score', type=Path)
    args = parser.parse_args()
    if args.prepare:
        prepare(args.prepare, args.letters)
    else:
        score(args.score, args.letters)
