"""Exercise the offline CSV scorer with synthetic paired trials."""
import csv
import runpy
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory


class FieldTrialScore(unittest.TestCase):
    def test_letter_kit_is_balanced_versioned_per_speaker_and_separate(self):
        trials = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'field-trials.py'))
        seen = {meta[0] for meta, _, _ in trials['plan']()}
        self.assertEqual(len(seen), 144)
        for speaker in trials['SPEAKERS']:
            rows = list(trials['plan'](speaker))
            self.assertEqual(len(rows), 16)
            self.assertEqual(len({line for _,line,_ in rows}), 16)
            self.assertEqual(rows, list(trials['plan'](speaker)))
            for meta, _, _ in rows:
                self.assertNotIn(meta[0], seen)
                seen.add(meta[0])
                self.assertEqual(meta[2], speaker)
            for length in ('63', '428'):
                for letter in 'AHDB':
                    subset = [(m[-1],truth) for m,_,truth in rows if m[3] == letter + length]
                    self.assertCountEqual([order for order,_ in subset], ['AB','BA'])
                    self.assertCountEqual([truth for _,truth in subset], ['正','负'])
            with TemporaryDirectory() as folder:
                root = Path(folder)
                trials['prepare'](root, speaker)
                path = root/'现场记录.csv'
                with path.open(encoding='utf-8-sig', newline='') as f:
                    table = list(csv.reader(f))
                self.assertTrue(all(row[5:] == ['']*5 for row in table[1:]))
                with self.assertRaises(SystemExit):
                    trials['score'](path, speaker)
                for row in table[1:]:
                    row[5:] = ['无', '', '自动', '0', 'demo-only']
                with path.open('w', encoding='utf-8-sig', newline='') as f:
                    csv.writer(f).writerows(table)
                out = StringIO()
                with redirect_stdout(out):
                    trials['score'](path, speaker)
                self.assertIn('全部 | 正 8 负 8', out.getvalue())
                self.assertIn('H 开头 | 正 2 负 2', out.getvalue())
                self.assertNotIn('demo-only', out.getvalue())
                with self.assertRaises(SystemExit):
                    trials['score'](path, 'P2' if speaker == 'P1' else 'P1')
                with self.assertRaises(SystemExit):
                    trials['score'](path)

    def test_full_precision_integer_and_half_millisecond_medians(self):
        trials = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'field-trials.py'))
        a = iter(['0', '7654321', '99999999'])
        b = iter(['99999998', '99999999'])
        with TemporaryDirectory() as folder:
            path = Path(folder) / '现场记录.csv'
            with path.open('w', encoding='utf-8-sig', newline='') as f:
                writer = csv.writer(f)
                writer.writerow(trials['COLUMNS'])
                for meta, _, truth in trials['plan']():
                    if truth == '正':
                        writer.writerow(meta + ['自动', next(a, ''), '核对', next(b, ''), ''])
                    else:
                        writer.writerow(meta + ['无', '', '无', '', ''])
            with redirect_stdout(StringIO()) as output:
                trials['score'](path)
        times = [line.strip() for line in output.getvalue().splitlines() if '正样本延迟' in line]
        self.assertEqual(times, [
            '正样本延迟 n=3/72 中位数 7654321 ms P95 99999999 ms',
            '正样本延迟 n=2/72 中位数 99999998.5 ms P95 99999999 ms',
            '正样本延迟 n=3/24 中位数 7654321 ms P95 99999999 ms',
            '正样本延迟 n=2/24 中位数 99999998.5 ms P95 99999999 ms',
        ])
