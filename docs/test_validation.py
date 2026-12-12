"""Run with python -m unittest discover -s docs -p test_validation.py."""
import csv
import io
import tempfile
import unittest
from collections import Counter
from contextlib import redirect_stdout
from pathlib import Path

import analyze_validation_data as field
import verification_materials as materials


class FieldDataTests(unittest.TestCase):
    def analyze(self, *rows):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "samples.csv"
            with source.open("w", encoding="utf-8-sig", newline="") as out:
                writer = csv.writer(out)
                writer.writerow(["场景类别", field.RESULT, "关键词读完至字幕出现_毫秒",
                                 "关键词读完至耳机出声_毫秒", "用户听到后核对耗时_毫秒"])
                writer.writerows(rows)
            result = io.StringIO()
            with redirect_stdout(result):
                field.analyze(source)
            return result.getvalue()

    def test_blank_rows_do_not_become_samples(self):
        self.assertIn("0 行", self.analyze(["", "", " "]))

    def test_false_interrupts_do_not_dilute_positive_rates_or_latency(self):
        report = self.analyze(["食堂", " auto ", 10, 100], ["食堂", "REVIEW", 20, "", 0],
                              ["车站", "MISS", 900], ["车站", "FALSE_INT", 800])
        self.assertIn("正样本=3 | AUTO=1(33.3%) | REVIEW=1(33.3%) | MISS=1(33.3%) | 误打断=1次", report)
        self.assertIn("号码读完至字幕=15.0ms | 号码读完至耳机出声=100.0ms | 用户核对行动=0.0ms", report)
        self.assertIn("[车站] 样本=2 | 正样本=1 | AUTO=0(0.0%)", report)

    def test_only_false_interrupts_and_no_latency(self):
        report = self.analyze(["车站", "FALSE_INT"])
        self.assertIn("无正样本", report)
        self.assertIn("号码读完至耳机出声=未测", report)

    def test_missing_or_invalid_time_is_not_zero(self):
        report = self.analyze(["食堂", "REVIEW", "NaN", "无", ""])
        self.assertIn("号码读完至字幕=未测 | 号码读完至耳机出声=未测 | 用户核对行动=未测", report)

    def test_bad_row_reports_line_number(self):
        for row in [["食堂", "未知"], ["食堂", "AUTO", 1, 2, 3, "多余"]]:
            with self.assertRaisesRegex(ValueError, "第 2 行"):
                self.analyze(row)


class MaterialTests(unittest.TestCase):
    def test_each_strategy_matches_individual_samples(self):
        for i, row in enumerate(materials.matrix_rows(), 1):
            counts = Counter()
            for sample in materials.ABLATION["samples"]:
                state = sample[f"S{i}"]
                overall = "ALL_NEGATIVE" if sample["kind"].startswith("neg") else "ALL_POSITIVE"
                counts[sample["dataset"], state] += 1
                counts[overall, state] += 1
            groups = ["Diag8_Review", "Holdout_Clean", "Holdout_Noisy8dB", "ALL_POSITIVE", "ALL_NEGATIVE"]
            for column, group in enumerate(groups, 1):
                expected = " / ".join(str(counts[group, state]) for state in ("AUTO", "REVIEW", "MISS"))
                self.assertEqual(expected, row[column], (i, group))

    def test_checked_in_pages_are_current_and_refreshable(self):
        docs = materials.DOCS
        for path, refresh in [(docs.parent / "README.md", materials.refresh_readme),
                              (next(docs.glob("路演*.html")), materials.refresh_dashboard)]:
            text = path.read_text(encoding="utf-8-sig")
            self.assertEqual(text, refresh(text))
            with self.assertRaises(ValueError):
                refresh(text.replace(":start -->", ":missing -->", 1))
        for path in [docs / "VALIDATION-v2.1.md", next(docs.glob("*技术申报书*.md"))]:
            self.assertIn(materials.markdown_table(), path.read_text(encoding="utf-8-sig"))
