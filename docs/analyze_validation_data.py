# -*- coding: utf-8 -*-
"""
《听界 EchoGuard》校园真实场景实机对照统计分析脚本。

严格区分并分列统计：
- AUTO（自动提醒数与占比）
- REVIEW（仅人工核对数与占比）
- MISS（完全漏检数与占比）
- FALSE_INT（错号/日常语误打断次数）
禁止把“人工核对”混入“自动提醒”统一包装为高捕获率。
"""

import csv
import math
import os
from collections import Counter, defaultdict
from statistics import mean

DEFAULT_CSV = os.path.join(os.path.dirname(os.path.abspath(__file__)), "校园真实场景试用验证表_模板.csv")
RESULT = "结果分类(AUTO/REVIEW/MISS/FALSE_INT)"


def _mean_latency(items, column):
    values = []
    for row in items:
        if row[RESULT] not in ("AUTO", "REVIEW"):
            continue
        try:
            value = float(row.get(column) or "")
        except ValueError:
            continue
        if math.isfinite(value) and value >= 0:
            values.append(value)
    return f"{mean(values):.1f}ms" if values else "未测"


def analyze(csv_path: str = DEFAULT_CSV) -> None:
    if not os.path.exists(csv_path):
        raise FileNotFoundError(f"未找到实测数据表：{csv_path}")

    with open(csv_path, "r", encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        rows = []
        for row in reader:
            if None in row:
                raise ValueError(f"第 {reader.line_num} 行字段过多，请检查含逗号的字段是否加了引号")
            if not any((v or "").strip() for v in row.values()):
                continue
            result = (row.get(RESULT) or "").strip().upper()
            if result not in ("AUTO", "REVIEW", "MISS", "FALSE_INT"):
                raise ValueError(f"第 {reader.line_num} 行缺少有效的{RESULT}")
            row[RESULT] = result
            rows.append(row)

    print("=" * 80)
    print("《听界 EchoGuard》校园真机对照实测统计汇总")
    print("=" * 80)

    if not rows:
        print("当前实测记录为 0 行（诚实未测状态）。请接入真实手机并按《手机真机验收步骤.txt》逐条录入。")
        return

    grouped = defaultdict(list)
    for row in rows:
        grouped[(row.get("场景类别") or "").strip() or "未分类"].append(row)

    def summarize(label, items):
        counts = Counter(row[RESULT] for row in items)
        positives = len(items) - counts["FALSE_INT"]
        fields = [f"[{label}] 样本={len(items)}", f"正样本={positives}"]
        for category in ("AUTO", "REVIEW", "MISS"):
            count = counts[category]
            share = f"{count / positives:.1%}" if positives else "无正样本"
            fields.append(f"{category}={count}({share})")
        fields.append(f"误打断={counts['FALSE_INT']}次")
        print(" | ".join(fields))
        print(
            f"    平均耗时  号码读完至字幕={_mean_latency(items, '关键词读完至字幕出现_毫秒')}"
            f" | 号码读完至耳机出声={_mean_latency(items, '关键词读完至耳机出声_毫秒')}"
            f" | 用户核对行动={_mean_latency(items, '用户听到后核对耗时_毫秒')}"
        )

    summarize("全量汇总", rows)
    print("-" * 80)
    for scene, items in grouped.items():
        summarize(scene, items)
    print("=" * 80)


if __name__ == "__main__":
    analyze()
