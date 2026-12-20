"""Exercise the offline CSV scorer with synthetic paired trials."""
import csv
import runpy
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory


class FieldTrialScore(unittest.TestCase):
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
