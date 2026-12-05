"""Refresh packaged materials after a successful complete verification run."""
import argparse
import importlib
import json
import re
import runpy
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("verification", type=Path)
args = parser.parse_args()
docs = Path(__file__).resolve().parent
root = docs.parent
verification = args.verification.resolve()
summary = json.loads((verification / "verification-summary.json").read_text(encoding="utf-8-sig"))
ablation = json.loads((verification / "speech-ablation-evaluation.json").read_text(encoding="utf-8-sig"))
fresh_path = verification / "fresh-validation.json"
fresh = json.loads(fresh_path.read_text(encoding="utf-8-sig")) if fresh_path.is_file() else None
assert summary["full_local_verification"]
(docs / "latest-validation.json").write_text(json.dumps({
    "verification_directory": str(verification), "verification": summary, "ablation": ablation,
    "fresh_validation": fresh,
}, ensure_ascii=False, indent=2), encoding="utf-8")
materials = importlib.import_module("verification_materials")
b, triple = materials.bucket, materials.triple
matrix = materials.matrix_rows()
description = materials.findings_text()
summary_text = materials.summary_text()
head = "| 策略 | 诊断集 AUTO/核对/漏检 | 清晰固定集 AUTO/核对/漏检 | 噪声固定集 AUTO/核对/漏检 | 全部正样本 AUTO/核对/漏检 | 负样本误打断/误核对/拒绝 |\n"
table = head + "| --- | --- | --- | --- | --- | --- |\n" + "\n".join("| " + " | ".join(row) + " |" for row in matrix)
validation = f"""# EchoGuard 2.1 本轮验证结果

{summary_text}

## 验证范围

本轮采用 16kHz 单声道、800 采样即 50ms 分帧、远场前级增强、VAD、300ms 唤醒预卷、流式修订及句尾冲刷。
S3/S4 的自动提醒包含先导音与完整高置信事件，先导音发出后即便最终撤回，也保留在自动打断计数中。
前版 100ms 且未覆盖先导音的结果不与本轮作准确率提升对比。此数据集已用于开发回归，不能称为独立盲测。

## 49 条固定合成样本的四级决策对照

{table}

{description}

## 先导提醒修复

1. A38 裸号即使经过 250ms 或更长等待，也不提前出声；后续扩展为 A380 时可以完整撤回。
2. 结束词必须紧跟匹配的号码，前文“前台”或另一个号码的“号”不能充当目标结束边界。
3. 纯数字的“二号／八号”可能继续成为窗口或餐台，须出现明确叫号语境才提前出声。
4. 带字母后缀的检票口须匹配完整后缀；姓名等待完整事件。

已经封口的识别假设仍可能被 ASR 后续修改，本策略不承诺任意语音零误报。
边界回归是人工构造的状态机测试，49 条样本是本机 TTS/数字加噪测试，二者均非真人现场采录。
清晰音频衰减到 12% 只验证数字弱音，不能换算 4~5 米物理拾音距离。

## 未测范围

实体 Android 手机、WearOS 手表、现场准确率、整机续航与端到端出声延迟五项均为 false。
待接设备后，按《手机真机验收步骤.txt》和校园实测模板采录。内部静态扫描仅检查源码标记，不能证明运行时隐私生命周期或第三方验收通过。

## 句尾复核修复

曾经短暂匹配、随后撤回的流式假设不再被记成“已经提醒”。只有实际发出的先导音或完整事件才阻止同句重复复核。
原有降噪复核失败后，独立的全词表识别器分别解码原声与降噪音频，每个语段保留最多三个候选。两边均须包含目标完整号码及其结束语境，多个任务同时成立时放弃分配。不同语段的候选不拼接，识别器不使用任务热词约束。
这条共识路径只生成人工核对事件，不触发自动播放。Vosk 候选分数是路径似然，不作为概率或成功率。实时复核沿用单工作任务、8 秒节流和 6 秒过期丢弃；本机重放耗时保留在逐条记录中，手机耗时未测。
"""
if fresh:
    validation += "\n## 新增 52 条固定回归\n\n" + materials.fresh_summary_text() + "\n\n"
    validation += "| 分组 | 自动 / 核对 / 漏检 | 误打断 / 误核对 / 拒绝 |\n| --- | --- | --- |\n"
    for dataset, values in fresh["by_dataset"].items():
        stats = values["S4_Full_With_NoiseReview"]
        negative = dataset == "Fresh_Negatives"
        validation += f"| {dataset} | {triple(stats) if not negative else '—'} | {triple(stats, True) if negative else '—'} |\n"
    validation += "\n本轮保留每条合成 WAV 与 SHA256，支持 scripts/replay-speech.py 重放。原始输入、处理配置和自动打断分别记录，不将人工核对算成自动识别。\n"
comparison_path = verification / "review-comparison.json"
if not comparison_path.is_file():
    comparison_path = verification / "acoustic-comparison.json"
if comparison_path.is_file():
    comparison = json.loads(comparison_path.read_text(encoding="utf-8"))["summary"]
    validation += "\n## 固定样本的前后对照\n\n| 组别 | 自动提醒 | 人工核对 | 漏检 | 负样本误打断 / 误核对 |\n| --- | --- | --- | --- | --- |\n"
    for key, title in [("before_49", "原 49 条 修改前"), ("after_49", "原 49 条 修改后"), ("before_52", "新增 52 条 修改前"), ("after_52", "新增 52 条 修改后")]:
        pos, neg = comparison[key]["ALL_POSITIVE"], comparison[key]["ALL_NEGATIVE"]
        validation += f"| {title} | {pos['auto_alert']} | {pos['manual_review']} | {pos['missed']} | {neg['false_interrupt_auto']} / {neg['false_review']} |\n"
    before = sum(comparison['before_' + cohort]['ALL_POSITIVE']['missed'] for cohort in ['49', '52'])
    after = sum(comparison['after_' + cohort]['ALL_POSITIVE']['missed'] for cohort in ['49', '52'])
    validation += f"\n两组合计正样本漏检 {before} → {after} 条。自动提醒与人工核对分别计数，逐条变化保留在 evidence/{comparison_path.name}。两组都已用于开发与规则调试，不是独立盲测，也不是现场准确率。\n"
if (verification / "replay-load-comparison.json").is_file():
    validation += "\n## 重放负载差异\n\n最终表格采用两组依次单独重放的结果，输入 WAV 和已验证二进制不变。初次并行重放的结果也完整保留：新增候选曾因超过 6 秒而被丢弃，单组运行才在时限内生成核对事件。这说明复核受运行负载影响，不能把单次本机耗时当成手机延迟保证。详见 evidence/replay-load-comparison.json。\n"
(docs / "VALIDATION-v2.1.md").write_text(validation, encoding="utf-8")
(docs / "RELEASE-20261128.md").write_text("# EchoGuard 2.1 句尾复核修复交付记录\n\n" + summary_text + "\n\n" + description + "\n\n修复流式假设撤回后误抑制句尾复核的问题。新增原声与降噪音频的无热词候选共识，仅供人工核对。保留裸号先导边界修复和不可撤销的先导打断计数。详见 VALIDATION-v2.1.md。\n", encoding="utf-8")
for path in [root / "README.md", docs / "ARCHITECTURE-v2.1.md", docs / "QUICKSTART-v2.1.md"]:
    text = materials.rewrite(path.read_text(encoding="utf-8-sig"))
    if path.name == "README.md":
        start, end = text.index("## 当前验证状态"), text.index("## 打包校验流程")
        text = text[:start] + "## 当前验证状态与边界\n\n" + summary_text + "\n\n" + description + "\n\n详见 docs/VALIDATION-v2.1.md。穿戴同步依赖同一局域网/热点。现场表现和真机指标仍待采录。\n\n" + text[end:]
    text = re.sub(r"verified-[A-Za-z0-9-]+-202611(?:29|30)", verification.name, text)
    if path.name == "ARCHITECTURE-v2.1.md":
        text = text.replace("85Hz 高通 + 噪声门控前级 AGC", "85Hz 只作能量估计；识别样本线性增益，接近满幅才限幅")
        text = re.sub(r"\n## 本轮先导策略\n.*?(?=\n## |\Z)", "", text, flags=re.S)
        text += "\n## 本轮先导策略\n\n裸号与姓名等待完整事件；目标号码必须自身具有明确结束语境才提前提醒。纯数字须排除尚未说完的窗口/餐台语境。先导音最终撤回仍计打断。只有实际提醒会抑制句尾复核，短暂匹配撤回不抑制。原声与降噪全词表候选同时支持完整号码且边界明确时，仅生成核对事件。候选不跨语段拼接，不用任务约束识别器。\n"
    path.write_text(text, encoding="utf-8")
md = next(docs.glob("*技术申报书*.md"))
text = materials.rewrite(md.read_text(encoding="utf-8-sig"))
start, end = text.index("## 三、"), text.index("## 四、")
text = text[:start] + "## 三、本轮可复现实验\n\n" + summary_text + "\n\n" + table + "\n\n" + description + "\n\n裸号等待完整事件，结束词必须属于目标号码。纯数字排除未完成的窗口/餐台语境。详见 VALIDATION-v2.1.md。\n\n" + text[end:]
text = re.sub(r"\| \*\*1\. 完整本地工程验证\*\* \|.*?\|", "| **1. 完整本地工程验证** | " + summary_text + " |", text)
md.write_text(text, encoding="utf-8")
html = next(docs.glob("路演*.html"))
text = materials.rewrite(html.read_text(encoding="utf-8-sig"))
for i, row in enumerate(matrix):
    cells = [row[0], row[1], row[2], row[3], row[5]]
    replacement = "<tr>" + "".join("<td>" + cell + "</td>" for cell in cells) + "</tr>"
    text = re.sub(r"<tr><td><b>S" + str(i + 1) + r"\..*?</tr>", replacement, text)
text = re.sub(r"<b>客观边界揭示</b>.*?</p>", "<b>本轮结果与范围</b>：" + description + "</p>", text, flags=re.S)
text = re.sub(r"(<tr><td><b>本机双端自动化验证</b></td><td>).*?(</td></tr>)", lambda m: m[1] + summary_text + m[2], text)
html.write_text(text, encoding="utf-8")

# Keep the original layouts, bind their output text and matrices to this receipt.
builder = docs / "build_docx.py"
text = builder.read_text(encoding="utf-8-sig")
if "from verification_materials import" not in text:
    text = "from verification_materials import rewrite, matrix_rows, DATA\n" + text
    text = text.replace("def set_font(run, size_pt=10.5, bold=False, color=COLOR_TEXT):", "def set_font(run, size_pt=10.5, bold=False, color=COLOR_TEXT):\n    run.text = rewrite(run.text)")
    text = text.replace("def add_styled_table(headers, rows, col_widths_cm):", "def add_styled_table(headers, rows, col_widths_cm):\n    if headers[0] == '消融版本': rows = matrix_rows()")
    text = text.replace('r"D:\\ai\\EchoGuard\\artifacts\\verified-farfield-20261129\\ui-*\\desktop-home.png"', "str(Path(DATA['verification_directory']) / 'ui-*' / 'desktop-home.png')")
if "finalize_document(doc)" not in text:
    text = text.replace("import rewrite, matrix_rows, DATA", "import rewrite, matrix_rows, DATA, finalize_document")
    text = text.replace("doc.save(out_path)", "finalize_document(doc)\ndoc.save(out_path)")
builder.write_text(text, encoding="utf-8")
builder = docs / "update_pptx.py"
text = builder.read_text(encoding="utf-8-sig")
if "from verification_materials import" not in text:
    text = "from verification_materials import finalize_deck\n" + text
    text = text.replace("prs.save(pptx_path)", "finalize_deck(prs)\nprs.save(pptx_path)")
builder.write_text(text, encoding="utf-8")

# A table figure keeps exact measured counts readable in the established image slots.
from PIL import Image, ImageDraw, ImageFont
image = Image.new("RGB", (1500, 700), "#0f172a")
draw = ImageDraw.Draw(image)
font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 23)
title_font = ImageFont.truetype(r"C:\Windows\Fonts\msyh.ttc", 31)
draw.text((35, 25), "50ms 完整处理流程：49 条固定合成回归样本", font=title_font, fill="#22d3ee")
headers = ["策略", "诊断集", "清晰固定集", "噪声固定集", "负样本"]
xs = [35, 350, 610, 900, 1190]
for x, title in zip(xs, headers): draw.text((x, 110), title, font=font, fill="white")
for i, row in enumerate(matrix):
    y = 180 + i * 92
    draw.rectangle((25, y - 12, 1475, y + 62), fill="#162238" if i % 2 == 0 else "#1e293b")
    for x, value in zip(xs, [row[0], row[1], row[2], row[3], row[5]]): draw.text((x, y), value, font=font, fill="#f1f5f9")
draw.text((35, 590), "正样本：自动 / 核对 / 漏检    负样本：误打断 / 误核对 / 拒绝", font=font, fill="#cbd5e1")
draw.text((35, 640), "先导音发出后仍计打断；仅限合成回归，实体手机与现场表现未测。", font=font, fill="#fbbf24")
image.save(docs / "figures/fig5_ablation_evaluation.png")
runpy.run_path(str(docs / "build_docx.py"), run_name="__main__")
runpy.run_path(str(docs / "update_pptx.py"), run_name="__main__")
print("MATERIALS_REFRESHED", verification)
