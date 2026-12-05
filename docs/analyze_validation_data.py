# -*- coding: utf-8 -*-
"""
《听界 EchoGuard》V2.1.0 校园真实场景实机对照统计分析脚本。

严格区分并分列统计：
- AUTO（自动提醒数与占比）
- REVIEW（仅人工核对数与占比）
- MISS（完全漏检数与占比）
- FALSE_INT（错号/日常语误打断次数）
禁止把“人工核对”混入“自动提醒”统一包装为高捕获率。
"""

import csv
import os
from collections import defaultdict

DEFAULT_CSV = os.path.join(os.path.dirname(os.path.abspath(__file__)), "校园真实场景试用验证表_模板.csv")


def _safe_floats(values):
    out = []
    for v in values:
        v = (v or "").strip()
        if v:
            try:
                out.append(float(v))
            except ValueError:
                pass
    return out


def analyze(csv_path: str = DEFAULT_CSV) -> None:
    if not os.path.exists(csv_path):
        raise FileNotFoundError(f"未找到实测数据表：{csv_path}")

    with open(csv_path, "r", encoding="utf-8-sig", newline="") as f:
        rows = [r for r in csv.DictReader(f) if any((v or "").strip() for v in r.values())]

    print("=" * 80)
    print("《听界 EchoGuard》校园真机对照实测统计汇总")
    print("=" * 80)

    if not rows:
        print("当前实测记录为 0 行（诚实未测状态）。请接入真实手机并按《手机真机验收步骤.txt》逐条录入。")
        return

    grouped = defaultdict(list)
    for row in rows:
        grouped[row.get("场景类别", "未分类").strip() or "未分类"].append(row)

    def summarize(label, items):
        n = len(items)
        auto = sum(1 for x in items if x.get("结果分类(AUTO/REVIEW/MISS/FALSE_INT)", "").strip().upper() == "AUTO")
        review = sum(1 for x in items if x.get("结果分类(AUTO/REVIEW/MISS/FALSE_INT)", "").strip().upper() == "REVIEW")
        miss = sum(1 for x in items if x.get("结果分类(AUTO/REVIEW/MISS/FALSE_INT)", "").strip().upper() == "MISS")
        false_int = sum(1 for x in items if x.get("结果分类(AUTO/REVIEW/MISS/FALSE_INT)", "").strip().upper() == "FALSE_INT")
        pos_n = max(1, auto + review + miss)
        t_cap = _safe_floats([x.get("关键词读完至字幕出现_毫秒") for x in items])
        t_ear = _safe_floats([x.get("关键词读完至耳机出声_毫秒") for x in items])
        t_act = _safe_floats([x.get("用户听到后核对耗时_毫秒") for x in items])
        print(
            f"[{label}] 样本={n} | AUTO={auto}({auto/pos_n*100:.1f}%) "
            f"| REVIEW={review}({review/pos_n*100:.1f}%) "
            f"| MISS={miss}({miss/pos_n*100:.1f}%) | 误打断={false_int}次"
        )
        print(
            f"    分段耗时均值(ms): 号码读完->字幕={sum(t_cap)/len(t_cap):.1f if t_cap else 0:.1f}ms"
            f" | 号码读完->耳机出声={sum(t_ear)/len(t_ear):.1f if t_ear else 0:.1f}ms"
            f" | 用户核对行动={sum(t_act)/len(t_act):.1f if t_act else 0:.1f}ms"
        )

    summarize("全量汇总", rows)
    print("-" * 80)
    for scene, items in grouped.items():
        summarize(scene, items)
    print("=" * 80)


if __name__ == "__main__":
    analyze()
