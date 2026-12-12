"""Render competition materials from the latest measured receipt, not copied totals."""
import json
import re
from pathlib import Path

DOCS = Path(__file__).resolve().parent
STRATEGIES = ("S1_Baseline_Substring", "S2_Boundary_Retraction",
              "S3_Hotword_Biased_Gated", "S4_Full_With_NoiseReview")
LABELS = ["S1 子串基线", "S2 边界与撤回", "S3 偏置与先导", "S4 句尾复核"]


def use_receipt(receipt):
    """Share one receipt across the Markdown, HTML and Office generators."""
    global DATA, SUMMARY, ABLATION
    DATA, SUMMARY, ABLATION = receipt, receipt["verification"], receipt["ablation"]


if (DOCS / "latest-validation.json").is_file():
    use_receipt(json.loads((DOCS / "latest-validation.json").read_text(encoding="utf-8-sig")))


def bucket(dataset, strategy=-1):
    source = ABLATION["overall"] if dataset.startswith("ALL_") else ABLATION["by_dataset"]
    return source[dataset][STRATEGIES[strategy]]


def triple(stats, negative=False):
    fields = ("false_interrupt_auto", "false_review", "true_reject") if negative else ("auto_alert", "manual_review", "missed")
    return " / ".join(str(stats[field]) for field in fields)


def matrix_rows():
    return [[label] + [triple(bucket(ds, index), ds == "ALL_NEGATIVE") for ds in
            ["Diag8_Review", "Holdout_Clean", "Holdout_Noisy8dB", "ALL_POSITIVE", "ALL_NEGATIVE"]]
            for index, label in enumerate(LABELS)]


def markdown_table():
    head = "| 策略 | 诊断集 AUTO/核对/漏检 | 清晰固定集 AUTO/核对/漏检 | 噪声固定集 AUTO/核对/漏检 | 全部正样本 AUTO/核对/漏检 | 负样本误打断/误核对/拒绝 |"
    rows = ["| " + " | ".join(row) + " |" for row in matrix_rows()]
    return "\n".join([head, "| --- | --- | --- | --- | --- | --- |", *rows])


def apk_size(abi):
    apk = next(a for a in SUMMARY["apks"] if a["name"].endswith(f"-{abi}.apk"))
    return f"{apk['bytes'] / 1024**2:.2f} MiB"


def replace_block(text, name, content):
    """Only replace owned regions. Missing or duplicate markers must fail visibly."""
    start, end = f"<!-- {name}:start -->", f"<!-- {name}:end -->"
    if text.count(start) != 1 or text.count(end) != 1 or text.index(start) >= text.index(end):
        raise ValueError(f"检查生成区域标记 {name}")
    return text[:text.index(start) + len(start)] + "\n" + content + "\n" + text[text.index(end):]


def refresh_readme(text):
    section = f"""## 三、v{SUMMARY['version']} 开发主机验证记录（{SUMMARY['verified_at'][:10]}）

以下数据对应[原始验证记录](docs/latest-validation.json)中的构建，后续源码改动需另行验证。详见[验证说明](docs/VALIDATION-v2.1.md)和[回归自检报告](docs/REDTEAM-AUDIT-v2.1.md)。

{summary_text()} arm64-v8a 安装包为 {apk_size('arm64-v8a')}。

**49 条固定合成样本的四级策略对照**

{markdown_table()}

{combined_summary_text()}"""
    return replace_block(text, "validation", section)


def refresh_dashboard(text):
    neg = bucket("ALL_NEGATIVE")
    counts = f"{SUMMARY['android_junit']['tests']} + {SUMMARY['desktop_tests']} 项"
    kpis = f"""        <div class="kpi"><span>手机安装包体积</span><strong>{apk_size('arm64-v8a')}</strong><small>arm64-v8a 含 Dolphin 模型</small></div>
        <div class="kpi"><span>负样本误打断</span><strong>{neg['false_interrupt_auto']} / 16</strong><small>49 条固定合成样本</small></div>
        <div class="kpi"><span>开发主机验证</span><strong>{counts}</strong><small>Android + Windows + {len(SUMMARY['ui_checks'])} UI</small></div>"""
    rows = []
    for row in matrix_rows():
        cells = row[:4] + [row[-1]]
        rows.append("          <tr>" + "".join(f"<td>{cell}</td>" for cell in cells) + "</tr>")
    text = replace_block(text, "kpis", kpis)
    text = replace_block(text, "strategies", "\n".join(rows))
    text = replace_block(text, "findings", "          <b>本轮结果与范围</b> " + findings_text())
    return replace_block(text, "checks",
        f"          <tr><td><b>本机双端自动化验证</b></td><td>{summary_text()}</td></tr>")


def summary_text():
    return (f"本轮自动化验证：{SUMMARY['android_junit']['tests']} 项 Android 单元测试、"
            f"{SUMMARY['desktop_tests']} 项 Windows 核心/OCR/Vosk 测试、"
            f"{len(SUMMARY['ui_checks'])} 项 UI 检查通过；{len(SUMMARY['apks'])} 个 APK 已校验，双向加密互通、"
            "本机音量恢复与麦克风启停通过。实体手机/手表、现场准确率、续航与端到端延迟未测。")


def findings_text():
    pos, neg = bucket("ALL_POSITIVE"), bucket("ALL_NEGATIVE")
    return (f"本轮 33 条正样本：{pos['auto_alert']} 自动提醒、{pos['manual_review']} 人工核对、{pos['missed']} 漏检。"
            f"16 条负样本误打断 {neg['false_interrupt_auto']} 次、误核对 {neg['false_review']} 次，统计包含已发出的先导音。"
            "评测使用 50ms 帧、远场增强与 300ms 预卷；先导音后续被撤回仍计入打断。"
            "这些固定合成样本用于开发回归，不能替代真人现场识别率，也不能证明音箱级远场能力。" + fresh_summary_text())


def fresh_summary_text():
    fresh = DATA.get("fresh_validation")
    if not fresh:
        return ""
    pos = fresh["overall"]["ALL_POSITIVE"]["S4_Full_With_NoiseReview"]
    neg = fresh["overall"]["ALL_NEGATIVE"]["S4_Full_With_NoiseReview"]
    return (f"另 52 条固定合成回归：36 条正样本中 {pos['auto_alert']} 自动、{pos['manual_review']} 核对、{pos['missed']} 漏检；"
            f"16 条负样本误打断 {neg['false_interrupt_auto']} 次、误核对 {neg['false_review']} 次。这组也已用于调试，并非独立盲测。")


def combined_summary_text():
    fresh = DATA.get("fresh_validation")
    if not fresh:
        return findings_text()
    def add(group, field):
        return bucket(group)[field] + fresh["overall"][group]["S4_Full_With_NoiseReview"][field]
    return (f"101 条固定合成回归：69 条正样本为 {add('ALL_POSITIVE', 'auto_alert')} 自动 / "
            f"{add('ALL_POSITIVE', 'manual_review')} 核对 / {add('ALL_POSITIVE', 'missed')} 漏检；"
            f"32 条负样本为 {add('ALL_NEGATIVE', 'false_interrupt_auto')} 误打断 / "
            f"{add('ALL_NEGATIVE', 'false_review')} 误核对 / {add('ALL_NEGATIVE', 'true_reject')} 拒绝。"
            "均已用于开发调试，现场效果与独立盲测未验证。")


def rewrite(text):
    text = str(text)
    text = re.sub(r"\d+\s*项\s*Android", f"{SUMMARY['android_junit']['tests']} 项 Android", text)
    text = re.sub(r"\d+\s*项\s*Windows", f"{SUMMARY['desktop_tests']} 项 Windows", text)
    if text.startswith("关键发现：") or text.startswith("消融结论"):
        return findings_text()
    if text.startswith("scripts/verify.ps1 实测全通："):
        return summary_text()
    replacements = {
        "78 项": f"{SUMMARY['android_junit']['tests']} 项",
        "57 项": f"{SUMMARY['desktop_tests']} 项",
        "5 级策略": "4 级策略", "5级策略": "4级策略",
        "未调参": "固定", "未参与任何规则调参的": "固定回归使用的",
        "独立保留集": "固定回归集", "独立评测": "合成回归评测",
        "绝不乱切歌": "本组合成样本内计数", "误打断直接清零": "按先导音与完整事件合并计数",
        "0/16": f"{bucket('ALL_NEGATIVE')['false_interrupt_auto']}/16",
        "8/8": f"{bucket('Diag8_Review')['auto_alert']}/8",
        "稳态底噪 1x": "底噪收敛后降低增益", "稳态底噪维持 1x": "底噪收敛后降低增益",
        "远场 -18.4dB": "数字弱音 -18.4dB", "远场 -18.4 dB": "数字弱音 -18.4 dB",
        "85Hz 高通 + 噪声门控前级 AGC": "85Hz 能量估计 + 线性门控增益与近满幅限幅",
        "人声最高": "弱信号最高",
    }
    for old, new in replacements.items():
        text = text.replace(old, new)
    text = text.replace("49 条跨声线 4 级策略消融结果与句首自适应等待缩减实证（本机合成集）", "49 条固定合成样本的四级对照与先导打断计数")
    return text


def finalize_deck(prs):
    from pptx.util import Pt, Inches
    from pptx.dml.color import RGBColor

    def lines(shape, values):
        tf = shape.text_frame
        tf.clear()
        for i, value in enumerate(values):
            p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
            p.text = value
            p.line_spacing = 1.12
            p.space_after = Pt(7)
            for run in p.runs:
                run.font.name = "微软雅黑"
                run.font.size = Pt(17 if i == 0 else 14)
                run.font.bold = i == 0
                run.font.color.rgb = RGBColor.from_string("22D3EE" if i == 0 else "F1F5F9")

    for slide in prs.slides:
        for shape in slide.shapes:
            frames = [shape.text_frame] if shape.has_text_frame else []
            if shape.has_table:
                frames += [cell.text_frame for row in shape.table.rows for cell in row.cells]
            for tf in frames:
                for p in tf.paragraphs:
                    for run in p.runs:
                        run.text = rewrite(run.text)

    def right(slide):
        candidates = [s for s in slide.shapes if s.has_text_frame and s.left.inches > 6 and 1.5 < s.top.inches < 6.8]
        target = max(candidates, key=lambda s: s.left)
        for shape in candidates:
            if shape is not target:
                shape.text_frame.clear()
        return target

    lines(right(prs.slides[5]), ["原声回溯与先导提醒", "15 秒原始 PCM 在内存中循环保留", "号码结束边界明确时可先发提示音", "裸号、姓名等待完整事件再提醒", "原声与降噪候选共识只生成核对事件"])
    lines(right(prs.slides[6]), ["拾音与硬件限制", "默认机身拾音，耳机用于媒体播放", "200Hz 高通只能削减部分低频成分", "弱音衰减测试不能换算真实拾音米数", "蓝牙路由、进兜与混响效果仍须真机验证"])
    lines(right(prs.slides[7]), ["当前完整处理流程的回归结果",
        "50ms 帧、远场增强与 300ms 预卷", "自动打断统计包含先导音，撤回后仍计数",
        "清晰固定集：" + triple(bucket("Holdout_Clean")),
        "噪声固定集：" + triple(bucket("Holdout_Noisy8dB")),
        "以上分别为自动 / 核对 / 漏检，现场效果未测"])
    lines(right(prs.slides[8]), ["门控统计与能力边界", "静默帧占比不等于整机省电率", "YAMNet 仅作辅助危险音提示", "单声道采集不判断道路来车左右方位", "本轮没有实测手机电池与后台保活"])
    table = prs.slides[10].shapes[4].table
    total_width = table.columns[0].width + table.columns[1].width
    table.columns[0].width = Inches(2.4)
    table.columns[1].width = total_width - Inches(2.4)
    rows = [
        ["维度", "本轮验证结果及适用范围"],
        ["本机验证", summary_text()],
        ["识别回归", combined_summary_text()],
        ["提醒与复核", "裸号等待完整事件，结束词须属于目标号码。撤回的临时匹配不抑制句尾复核。候选共识只供人工核对，忙时可超时丢弃。"],
        ["未测边界", "实体手机与手表、蓝牙路由、真实现场准确率、整机耗电和端到端延迟均未测。"],
        ["下一步", "连接真实设备，按随包验收步骤分列自动提醒、人工核对、漏检、误打断及延迟。"],
    ]
    for i, row in enumerate(rows):
        for j, text in enumerate(row):
            cell = table.cell(i, j)
            cell.text = text
            for p in cell.text_frame.paragraphs:
                p.line_spacing = 1.05
                for run in p.runs:
                    run.font.size = Pt(12)
                    run.font.color.rgb = RGBColor.from_string("F1F5F9")


def finalize_document(doc):
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    for table in doc.tables:
        header = OxmlElement("w:tblHeader")
        table.rows[0]._tr.get_or_add_trPr().append(header)
        for row in table.rows:
            no_split = OxmlElement("w:cantSplit")
            row._tr.get_or_add_trPr().append(no_split)
        if table.cell(0, 0).text == "消融版本":
            labels = ["消融版本", "诊断集(8)\n自动/核对/漏检", "清晰固定集(16)\n自动/核对/漏检", "噪声固定集(9)\n自动/核对/漏检", "正样本(33)\n自动/核对/漏检", "负样本(16)\n误打断/误核对/拒绝"]
            for cell, label in zip(table.rows[0].cells, labels):
                cell.paragraphs[0].runs[0].text = label
        for row in table.rows:
            for cell in row.cells:
                for paragraph in cell.paragraphs:
                    for run in paragraph.runs:
                        run.text = run.text.replace("desktop/src/", "")
    for paragraph in doc.paragraphs:
        if paragraph.text.startswith("四、"):
            paragraph.paragraph_format.page_break_before = True
        if paragraph.text.startswith(("一、", "二、", "三、", "四、")):
            paragraph.paragraph_format.keep_with_next = True
