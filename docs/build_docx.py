from verification_materials import rewrite, matrix_rows, DATA, finalize_document
import glob
from pathlib import Path
import docx
from docx.shared import Inches, Pt, RGBColor, Cm
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_ALIGN_VERTICAL
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import nsdecls, qn

docs_dir = Path(__file__).resolve().parent
figures_dir = docs_dir / "figures"
ui_shots = sorted(glob.glob(str(Path(DATA['verification_directory']) / 'ui-*' / 'desktop-home.png')))
desktop_shot = Path(ui_shots[-1]) if ui_shots else None

doc = docx.Document()
for sec in doc.sections:
    sec.top_margin = Cm(2.0)
    sec.bottom_margin = Cm(2.0)
    sec.left_margin = Cm(2.1)
    sec.right_margin = Cm(2.1)

FONT = "微软雅黑"
COLOR_DARK = RGBColor(0x0F, 0x17, 0x2A)
COLOR_TEAL = RGBColor(0x16, 0x4E, 0x63)
COLOR_TEXT = RGBColor(0x1F, 0x29, 0x37)
COLOR_MUTED = RGBColor(0x47, 0x55, 0x69)

def set_font(run, size_pt=10.5, bold=False, color=COLOR_TEXT):
    run.text = rewrite(run.text)
    run.font.name = FONT
    run.font.size = Pt(size_pt)
    run.bold = bold
    run.font.color.rgb = color
    rPr = run._r.get_or_add_rPr()
    rFonts = rPr.find(qn("w:rFonts"))
    if rFonts is None:
        rFonts = OxmlElement("w:rFonts")
        rPr.insert(0, rFonts)
    rFonts.set(qn("w:eastAsia"), FONT)
    rFonts.set(qn("w:ascii"), FONT)
    rFonts.set(qn("w:hAnsi"), FONT)

def add_para(text="", size=10.5, bold=False, color=COLOR_TEXT, align=None, space_before=0, space_after=5, line_spacing=1.25):
    p = doc.add_paragraph()
    if align is not None:
        p.alignment = align
    p.paragraph_format.space_before = Pt(space_before)
    p.paragraph_format.space_after = Pt(space_after)
    p.paragraph_format.line_spacing = line_spacing
    if text:
        r = p.add_run(text)
        set_font(r, size, bold, color)
    return p

def add_kv(label, content):
    p = add_para("", space_after=4)
    r1 = p.add_run(label)
    set_font(r1, 10.5, True, COLOR_DARK)
    r2 = p.add_run(content)
    set_font(r2, 10.5, False, COLOR_TEXT)
    return p

def add_bullet(lead, body):
    p = add_para("", space_after=4.5)
    r1 = p.add_run(lead)
    set_font(r1, 10.5, True, COLOR_TEAL)
    r2 = p.add_run(body)
    set_font(r2, 10.5, False, COLOR_TEXT)
    return p

def add_section(title):
    p = add_para(title, size=13.5, bold=True, color=COLOR_TEAL, space_before=12, space_after=6)
    pBdr = parse_xml(f'<w:pBdr {nsdecls("w")}><w:bottom w:val="single" w:sz="8" w:space="3" w:color="164E63"/></w:pBdr>')
    p._p.get_or_add_pPr().append(pBdr)
    return p

def add_styled_table(headers, rows, col_widths_cm):
    if headers[0] == '消融版本': rows = matrix_rows()
    tbl = doc.add_table(rows=1 + len(rows), cols=len(headers))
    tbl.style = "Table Grid"
    tbl.alignment = WD_TABLE_ALIGNMENT.CENTER
    tbl.autofit = False

    def style_cell(cell, text, is_header=False, alt=False, first_col=False):
        cell.vertical_alignment = WD_ALIGN_VERTICAL.CENTER
        tcPr = cell._tc.get_or_add_tcPr()
        fill = "164E63" if is_header else ("F1F5F9" if alt else "FFFFFF")
        tcPr.append(parse_xml(f'<w:shd {nsdecls("w")} w:fill="{fill}"/>'))
        tcMar = parse_xml(
            f'<w:tcMar {nsdecls("w")}>'
            '<w:top w:w="80" w:type="dxa"/><w:bottom w:w="80" w:type="dxa"/>'
            '<w:left w:w="110" w:type="dxa"/><w:right w:w="110" w:type="dxa"/>'
            '</w:tcMar>'
        )
        tcPr.append(tcMar)
        p = cell.paragraphs[0]
        p.paragraph_format.space_before = Pt(1)
        p.paragraph_format.space_after = Pt(1)
        p.paragraph_format.line_spacing = 1.15
        r = p.add_run(text)
        if is_header:
            set_font(r, 9.2, True, RGBColor(0xFF, 0xFF, 0xFF))
        else:
            set_font(r, 9.0, first_col, COLOR_DARK if first_col else COLOR_TEXT)

    for ci, h in enumerate(headers):
        tbl.rows[0].cells[ci].width = Cm(col_widths_cm[ci])
        style_cell(tbl.rows[0].cells[ci], h, is_header=True)
    for ri, row in enumerate(rows):
        for ci, val in enumerate(row):
            tbl.rows[ri + 1].cells[ci].width = Cm(col_widths_cm[ci])
            style_cell(tbl.rows[ri + 1].cells[ci], val, alt=(ri % 2 == 1), first_col=(ci == 0))
    add_para("", space_after=4)
    return tbl

add_para("第二十届全国大学生软件创新大赛 · 参赛作品技术申报书", size=16.5, bold=True, color=COLOR_DARK, align=WD_ALIGN_PARAGRAPH.CENTER, space_after=4)
add_para("《听界（EchoGuard）》——面向耳机佩戴者的任务感知叫号提醒与原声回溯（V2.1.0）", size=12.0, bold=True, color=COLOR_TEAL, align=WD_ALIGN_PARAGRAPH.CENTER, space_after=10)

add_kv("参赛赛道：", "赛题 2「AI 融入日常——面向移动终端的系统级智能体验创新」")
add_kv("终端形态：", "Android 手机主端 (:app) + 局域网 WearOS 手表 / 第二屏伴侣 (:wear) + Windows 独立离线桌面端")
add_kv("隐私与边界：", "100% 端侧纯离线推理（单机离线运行；穿戴联动依赖同一局域网/热点 UDP 加密，非蓝牙直连）· 零音频文件落盘（15s 内存环回，15s 后覆写清零）")

add_section("一、 痛点聚焦与已有方案能力边界对比")
add_para("作品直击大学生戴耳机在食堂等餐、高铁站候车及医院候诊时的核心冲突：开启降噪极易漏听个人号牌与站台临时广播，而开启常规通透又将全频杂音与大量无关号码全量灌耳。")
add_bullet("• 对现有官方音频方案的客观界定：", "Apple AirPods 具备“对话感知”（需佩戴者开口激活）和“自适应音频（Adaptive Audio）”，但它们聚焦声学环境均衡，并不理解用户手中的临时取餐票号或车次；")
add_bullet("• 对现有系统转写工具的客观界定：", "Google Live Transcribe 官方已支持指定词语或个人姓名振动提醒，但其缺乏“拍照/跨应用抽号与临时过期销毁”“严格号码位数边界抑制长号误触发”与“事件语音倒带切片重播”；")
add_bullet("• 对切通透漏字与 HFP 通道的补充：", "常规通透需等待识别与通道切换后才传声（具体实机端到端时延待测），往往错过喊出核心番号的前半句；而调起蓝牙麦会退出高码率媒体通道（即使用新版 HFP 1.9 32kHz 超宽带仍受限于设备协商），故本系统默认机身拾音保留媒体播放模式。")

add_styled_table(
    ["对比维度", "官方耳机免摘/自适应音频", "Google Live Transcribe 等转写工具", "《听界 EchoGuard》V2.1.0"],
    [
        ["临时任务感知", "无（仅声学降噪混合）", "静态指定词振动，无票据抓取与自动过期", "离线 OCR 拍票 + ACTION_SEND 秒提；人工确认挂载、到点销毁"],
        ["号码边界与抗扰", "全声场均等通透", "子串/词命中易被相邻长号误打断", "完整号码前缀与长度边界 + 流式撤回 + 日常同音口语陷阱拦截"],
        ["漏字补偿与核对", "切通透只能听当下声音，不可回看", "可看文字记录，缺少按事件裁剪的原声倒带", "15s 内存环回 + 句首自适应裁剪重播 + STFT 增强与原声对照"],
        ["强噪兜底与接力", "无强噪复核与任务变动提示", "依赖人工扫读历史转写", "句尾 Wiener 复核限推人工核对；广播识别变更后一键改绑新点位"],
    ],
    [3.0, 4.1, 4.4, 5.3]
)

add_section("二、 核心自研机制与源码映射（文实一致）")
add_styled_table(
    ["自研核心模块", "对应源码路径", "V2.1.0 实现细节与诚实约束"],
    [
        ["跨应用语义与生命周期", "HotwordSemanticParser.kt\ndesktop/src/EchoGuardDspAndAi.cs", "OCR 识图与分享抽取取餐号、车次/航班、检票/登机口；所有候选均须用户点选确认后挂载，到期或核销自动清理。"],
        ["语境同音归一化与边界", "QueueNumberMatcher.kt\ndesktop/src/QueueNumberMatcher.cs", "在严格呼叫/排号语境下归一化离线中文声学同音（必→B、陵→零、把→八、的→D 等）与流式尾组叠字，拦截日常口语如“把零钱收好”“我的十二个同学”“餐才”。"],
        ["句首自适应倒带与撤回", "SpeechEventTracker.kt / Policy\ndesktop/src/SpeechEventTracker.cs", "锚定句子首个高能语音帧裁剪回放起点（上限 2.65s），在保留开头前提下缩短句前冗余等待；偏置词不独立触发高置信，后续修改时立即撤回旧假设。"],
        ["15s 环回与 STFT / Wiener", "CircularAudioBuffer / Enhancer\nNoiseReviewFilter / Policy", "468.75 KB 内存环形区零写盘，15s 后覆写清零；命中截取整句对照【听增强版 / 听原声】；仅句尾未命中且有语音时异步跑 Wiener 复核，封顶为人工核对不切歌。"],
        ["广播变更感知与接力", "BroadcastChangeDetector.kt\ndesktop/src/BroadcastChangeDetector.cs", "识别当前车次检票口变更，拦截后置辟谣否定句，界面生成一键改绑建议，确认后自动暂停旧点位并切入新点位。"],
        ["远场前级增强与瞬时先导唤醒", "FarFieldAudioBooster.kt\nSpeechEventTracker / AudioDuckingPlayer", "85Hz 高通 + 噪声门控前级 AGC（仅对高于底噪 >=4.5dB 人声最高 +18.6dB，稳态底噪 1x）；50ms 帧采集与 Stage-1 先导水滴唤醒音在锁死号界瞬间提前降音（-18.4dB 衰减 A38 实测较句尾提前 1.90s）。"],
        ["两级 VAD 与加密伴侣协同", "TwoStageVadGate / SyncCodec\nwear / desktop", "默认 -52 dBFS 灵敏度与稳态底噪学习 + 1200ms Hangover（静默跳过帧比例独立统计，不混作耗电节省率）；穿戴采用同局域网 AES-256+HMAC UDP（非蓝牙直连），圆屏防切边与网段预填。"],
    ],
    [3.4, 4.8, 8.6]
)

add_section("三、 49 条跨声线 5 级策略消融实验与实测图表")
add_para("采用本机 SpeechAblationProbe 跑通跨 Huihui、OneCore Kangkang（男声）与 OneCore Yaoyao（女声）共 49 条独立评测（evidence/speech-ablation-evaluation.json），严格分列自动提醒 AUTO、人工核对 REVIEW、完全漏检 MISS 与误打断 FALSE_AUTO：")
add_styled_table(
    ["消融版本", "Diag8 清晰(8)\nAUTO/REV/MISS", "保留集清晰(16)\nAUTO/REV/MISS", "+8dB 噪声(9)\nAUTO/REV/MISS", "总正样本(33)\nAUTO/REV/MISS", "16 条负样本\n误打断/误核对/拒绝"],
    [
        ["S1. 朴素子串基线", "8 / 0 / 0", "11 / 0 / 5", "4 / 0 / 5", "23 / 0 / 10", "9 (56.2%) / 0 / 7"],
        ["S2. +边界与流式撤回", "8 / 0 / 0", "3 / 7 / 6", "1 / 2 / 6", "12 / 9 / 12", "0 / 2 / 14"],
        ["S3. +热词偏置门控", "8 / 0 / 0", "5 / 7 / 4", "1 / 2 / 6", "14(+2) / 9 / 10", "0 / 3 / 13"],
        ["S4. +句尾Wiener复核", "8 / 0 / 0", "5 / 7 / 4", "1 / 3(+1) / 5", "14 / 10(+1) / 9", "0 / 3 / 13"],
    ],
    [3.6, 2.5, 2.7, 2.5, 2.7, 2.8]
)
add_para("关键发现：(1) 边界与撤回规则将负样本误打断从 56.2% (9/16) 直接清零；(2) 热词偏置带来 +2 条未调参保留集 AUTO，Wiener 复核在强噪中捞回 +1 条 REVIEW；(3) 小参数离线模型在未见男/女声 +8dB 噪音声场中仍有 5/9 漏检上限，需实机测试迭代；(4) 句首自适应裁剪在可优化样本上将前置静音空白由 1055~1276ms 缩减至 0~176ms。")

figs = [
    (figures_dir / "fig1_biquad_filter.png", "图 1  进兜 200Hz 二阶高通滤波器幅频响应（仅抑制 <200Hz 低频，复杂遮挡仍需真机测试）"),
    (figures_dir / "fig2_stft_enhancement.png", "图 2  实测内置样本 a38_noisy.wav 512 点 STFT 谱减前后波形与语谱对照"),
    (figures_dir / "fig3_vad_power_funnel.png", "图 3  两级自适应 VAD 30s 门控轨迹（演示序列静默跳过唤醒比例 69.3%，非整机省电率）"),
    (figures_dir / "fig4_pinyin_similarity_heatmap.png", "图 4  语境同音归一化与边界拦截匹配矩阵（应用匹配度分，非统计概率）"),
    (figures_dir / "fig5_ablation_evaluation.png", "图 5  49 条跨声线 5 级策略消融结果与句首自适应等待缩减实证（本机合成集）"),
]
for fp, cap in figs:
    if fp.is_file():
        p_img = add_para("", align=WD_ALIGN_PARAGRAPH.CENTER, space_before=4, space_after=2)
        p_img.add_run().add_picture(str(fp), width=Inches(5.8))
        add_para(cap, size=9.0, color=COLOR_MUTED, align=WD_ALIGN_PARAGRAPH.CENTER, space_after=6)

if desktop_shot and desktop_shot.is_file():
    p_ui = add_para("", align=WD_ALIGN_PARAGRAPH.CENTER, space_before=4, space_after=2)
    p_ui.add_run().add_picture(str(desktop_shot), width=Inches(5.6))
    add_para("图 6  EchoGuard V2.1.0 Windows 独立客户端 WebView2 实机交互验收截图（11 项全过）", size=9.0, color=COLOR_MUTED, align=WD_ALIGN_PARAGRAPH.CENTER, space_after=6)

add_section("四、 验证收据与诚实未测边界声明")
add_styled_table(
    ["核心要求", "V2.1.0 真实工程落地、自动化核验及坦诚未测范围"],
    [
        ["1. 本机全量自动化验证", "scripts/verify.ps1 实测全通：78 项 Android JUnit (0 失败 0 跳过)、3 份 Lint 0 Error/Fatal、5 个签名 Release APK；57 项 Windows 核心/OCR/真实 Vosk/远场 -18.4dB 提前 1.90s 唤醒与语音驱动改绑测试 (0 失败，常驻 OCR 热态 26.9ms)；49 条跨声线消融评测；11 项 UI、Core Audio 焦点恢复与 3 轮 50ms 麦克风检查全过。"],
        ["2. 实机与现场未测声明", "本机无物理手机与手表接入 ADB：android_hardware_tested、wear_hardware_tested、field_accuracy_measured、battery_measured、end_to_end_latency_measured 5 项在收据中明确保持 false；校园验证模板保持 0 行空表待实测填写。"],
        ["3. 实机对照计划与隐私", "接实机后按《手机真机验收步骤.txt》在 ≥2 款手机/耳机上测亮屏听歌、锁屏进兜、断连重连、来电中断，分列记录 AUTO/REVIEW/MISS/误打断与三段时延；系统零本地音频持久落盘，局域网同步默认关闭。"],
    ],
    [3.6, 13.2]
)

out_path = docs_dir / "第二十届软件创新大赛_参赛作品技术申报书_听界EchoGuard.docx"
finalize_document(doc)
doc.save(out_path)
print("SAVED_DOCX:", out_path, out_path.stat().st_size, "bytes")
