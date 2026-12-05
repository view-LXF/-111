from verification_materials import finalize_deck
from pathlib import Path
import pptx

docs_dir = Path(__file__).resolve().parent
figures_dir = docs_dir / "figures"
pptx_path = docs_dir / "第二十届软件创新大赛_决赛路演答辩PPT_听界EchoGuard.pptx"
prs = pptx.Presentation(pptx_path)


def copy_run_style(src_run, dst_run):
    if src_run is None:
        return
    dst_run.font.name = src_run.font.name or "微软雅黑"
    if src_run.font.size is not None:
        dst_run.font.size = src_run.font.size
    if src_run.font.bold is not None:
        dst_run.font.bold = src_run.font.bold
    try:
        if src_run.font.color and src_run.font.color.type == 1:
            dst_run.font.color.rgb = src_run.font.color.rgb
    except Exception:
        pass


def set_tf_lines(shape, lines):
    tf = shape.text_frame
    paras = list(tf.paragraphs)
    body_template = paras[-1].runs[0] if paras and paras[-1].runs else None

    for idx, line in enumerate(lines):
        if idx < len(paras):
            p = paras[idx]
            if p.runs:
                p.runs[0].text = line
                for extra in list(p.runs)[1:]:
                    extra._r.getparent().remove(extra._r)
            else:
                r = p.add_run()
                r.text = line
                copy_run_style(body_template, r)
        else:
            p = tf.add_paragraph()
            p.space_before = paras[-1].space_before
            p.space_after = paras[-1].space_after
            p.line_spacing = paras[-1].line_spacing
            r = p.add_run()
            r.text = line
            copy_run_style(body_template, r)
    for idx in range(len(lines), len(paras)):
        p_el = paras[idx]._p
        p_el.getparent().remove(p_el)


def set_cell_text(cell, text):
    tf = cell.text_frame
    paras = list(tf.paragraphs)
    if not paras:
        cell.text = text
        return
    p0 = paras[0]
    if p0.runs:
        p0.runs[0].text = text
        for extra in list(p0.runs)[1:]:
            extra._r.getparent().remove(extra._r)
    else:
        r = p0.add_run()
        r.text = text
    for extra_p in paras[1:]:
        extra_p._p.getparent().remove(extra_p._p)


def find_right_textbox(slide):
    for s in slide.shapes:
        if s.has_text_frame and s.left.inches > 6.0 and s.top.inches > 1.5 and s.top.inches < 6.8:
            return s
    raise RuntimeError("Right-hand text box not found on slide")


def replace_slide_picture(slide, img_path: Path):
    pics = [s for s in slide.shapes if s.shape_type == 13]
    if not pics or not img_path.is_file():
        return
    old = pics[0]
    left, top, width, height = old.left, old.top, old.width, old.height
    old._element.getparent().remove(old._element)
    slide.shapes.add_picture(str(img_path), left, top, width=width, height=height)


# Slide 1: 封面定位收紧，移除超边界承诺
s1 = prs.slides[0]
set_tf_lines(s1.shapes[1], [
    "听界（EchoGuard）",
    "面向耳机佩戴者的任务感知叫号提醒与原声回溯",
    "赛题 2「AI 融入日常」端侧离线原型（Android 主端 + 局域网穿戴伴侣 + Windows 独立端 · V2.1.0）"
])
set_tf_lines(s1.shapes[3], [
    "100% 端侧本地推理",
    "• 单机离线运行不依赖外网",
    "• 内置 Vosk + 离线中文 OCR",
    "• 15s 内存环回 · 零音频写盘"
])
set_tf_lines(s1.shapes[5], [
    "保媒体通道与边界约束",
    "• 默认本机拾音减少切通话降质",
    "• 号码前缀与长度严格拦截 A380",
    "• 跨声线评测实现 0/16 误打断"
])
set_tf_lines(s1.shapes[7], [
    "跨应用抽号与变化接力",
    "• OCR 拍票 + 分享抽词人工确认",
    "• 识别检票口变更并提示一键改绑",
    "• 到期或核销自动清理，保护隐私"
])

# Slide 2: 痛点聚焦（食堂等餐与候车叫号场景）
s2 = prs.slides[1]
set_tf_lines(s2.shapes[0], ["一、聚焦真实场景痛点：戴耳机等餐与候车为什么容易漏号/烦躁？"])
set_tf_lines(s2.shapes[2], ["不拼大而全硬件噱头，集中打穿“只听与我相关的叫号，听过漏字能一键倒带核对”"])
set_tf_lines(s2.shapes[5], [
    "痛点 1：普通通透全频灌噪与无关打断",
    "• 戴降噪怕漏听 A38 叫号或检票口变更，开普通通透又混入大量杂音",
    "• 若听见“A380 / B38”或“二号窗口”错误切低音乐，极度破坏体验"
])
set_tf_lines(s2.shapes[7], [
    "痛点 2：切通透无法找回已经念过的前半句",
    "• 端侧语音识别确认与系统路由切换均存在客观时序开销（实机时延待测）",
    "• 等常规通透打开时“请 A38 号”早已念过，没有原声切片无法人耳拍板"
])
set_tf_lines(s2.shapes[9], [
    "痛点 3：系统转写与官方免摘缺少临时任务逻辑",
    "• AirPods 对话感知与自适应音频侧重声学混合，静坐等餐不理解小票 A38",
    "• Google Live Transcribe 支持词振动，但无拍票设 TTL、边界拦截与事件回放"
])
set_tf_lines(s2.shapes[11], [
    "痛点 4：双向通话链路音质下降与生态割裂",
    "• 调用蓝牙麦会退出高码率媒体播音模式（HFP 1.9 超宽带亦受设备协商限制）",
    "• 日常学生跨手机自习与电脑桌面学习切换频繁，缺少轻量任务协同"
])

# Slide 3: 现有方案能力边界真实对比（删除虚设“往届排重”）
s3 = prs.slides[2]
set_tf_lines(s3.shapes[0], ["二、已有软件与系统能力客观定位对比"])
set_tf_lines(s3.shapes[2], ["诚实承认系统无障碍与旗舰耳机的真实能力，精准补齐“临时任务 + 边界决策 + 事件原声倒带”"])
tbl3 = s3.shapes[4].table
rows3 = [
    ["能力维度", "官方免摘/自适应音频 (AirPods等)", "Google Live Transcribe 等系统转写", "《听界 EchoGuard》V2.1.0"],
    ["临时任务来源", "无（仅声学降噪与环境通透混音）", "可设固定指定词与姓名振动提醒", "OCR 拍票 + 分享抽取排号/车次，人工确认后设 TTL 到期销毁"],
    ["错误打断抑制", "无号牌语义筛选，邻近号等权进入", "缺少前缀与长号位数边界过滤", "QueueNumberMatcher 边界 + 流式撤回，49 条评测实现 0/16 误打断"],
    ["漏字倒带核对", "仅当前声场通透，不可回看前 3 秒", "历史文字滚动记录，无事件音切片", "15s RAM 环回 + 句首自适应裁剪重播 + STFT 增强原声比对"],
    ["强噪与变更接力", "无强噪二级复核或任务变动建议", "需用户自行人工翻看持续字幕", "句尾 Wiener 复核限推核对；语音识别检票口变更后一键改绑"],
    ["链路与协同边界", "高度绑定同品牌软硬件生态", "主端单机辅助界面", "默认本机麦保媒体模式（待实机兼容）；局域网 UDP 加密联手表/PC"],
]
for r_i, row in enumerate(rows3):
    for c_i, val in enumerate(row):
        set_cell_text(tbl3.rows[r_i].cells[c_i], val)

# Slide 4: 架构全景与数据流边界
s4 = prs.slides[3]
set_tf_lines(s4.shapes[0], ["三、V2.1.0 端侧离线技术架构与多端局域网协同边界"])
set_tf_lines(s4.shapes[2], ["单机离线核心链路闭环；穿戴协同基于同一局域网 AES-256 + HMAC UDP，无外网、零写盘"])
set_tf_lines(s4.shapes[5], [
    "1. 任务入口与确认",
    "• 手机 ML Kit / Win OCR",
    "• ACTION_SEND 系统分享",
    "• 取餐号 / 车次 / 检票口",
    "• 须人工点选确认才生效",
    "• 支持随时核销与 TTL 销毁"
])
set_tf_lines(s4.shapes[7], [
    "2. 内存环回与门控",
    "• 15s RAM 环回 (468.75 KB)",
    "• 全程零音频文件写盘",
    "• 两级自适应 VAD 跳静默帧",
    "• 进兜开 200Hz 高通去低频",
    "• 默认本机麦保媒体模式"
])
set_tf_lines(s4.shapes[9], [
    "3. 双轨解码与复核",
    "• Vosk 主全词表流式识别",
    "• 动态 Grammar 偏置辅助",
    "• SpeechMatchPolicy 禁越权",
    "• 句尾 512 点 Wiener 复核",
    "• 手机端辅以 YAMNet 警报"
])
set_tf_lines(s4.shapes[11], [
    "4. 决策回溯与接力",
    "• 同音语境归一化与防陷阱",
    "• 句首自适应裁剪省去空等",
    "• 合法焦点闪避重播整句",
    "• 疑似与复核只推静态核对",
    "• 广播变更感知一键改绑"
])
set_tf_lines(s4.shapes[13], [
    "5. 多端实现与约束",
    "• Android + Windows 独立端",
    "• WearOS + 伴侣屏双 APK",
    "• 局域网 UDP（非蓝牙直连）",
    "• AES-256 + HMAC v2 协议",
    "• 无网络时仅手机单机工作"
])

# Slide 5: 同音泛化与广播变更改绑实证
s5 = prs.slides[4]
set_tf_lines(s5.shapes[0], ["四、核心机制 1：排号同音泛化、防过拟合守卫与广播变更接力"])
set_tf_lines(s5.shapes[2], ["基于普通话声韵规律修复陌生同音漏检，并用真实语音走通 G7012 → 8A检票口 改绑闭环"])
set_tf_lines(s5.shapes[5], [
    "语境同音映射与日常口语零误报",
    "• 通用规则覆盖必→B、陵→零、把→八、淋巴→零八及流式重复尾组",
    "• 严格呼叫与尾缀守卫：“的”仅在“请的十二号顾客”中映射 D",
    "• 防过拟合单测与探针验证：“请把零钱收好 / 我的十二个 / 西陵峡 / 八号餐才”全部 0 误触发",
    "• 评审 8 条陌生同音诊断集由 3 自动+4 核对+1 漏检提升至 8/8 自动提醒"
])
set_tf_lines(s5.shapes[7], [
    "真实语音驱动的广播变更改绑接力",
    "• 语音喂入 Vosk：“乘坐 G7012 列车…检票口变更至 8A 检票口”",
    "• BroadcastChangeDetector 结合最近车次归属并剔除“改到 8A 不属实”等辟谣",
    "• 建议确认后暂停旧 G7012 并切入 8A检票口，后续语音“请到 8A 检票口”准确命中",
    "• 全程保留用户确认控制权，不未经核对私自替换行程目标"
])

# Slide 6: 15s 内存环回 + STFT 增强 + 自适应句首裁剪 (嵌入更新后 fig2)
s6 = prs.slides[5]
set_tf_lines(s6.shapes[0], ["五、核心机制 2：15s 内存环回、STFT 增强与句首自适应裁剪"])
set_tf_lines(s6.shapes[2], ["对比固定回退 2.65s 的前置空白等待与完整性收益，实测 STFT 静音抑噪（不含夸大时延）"])
set_tf_lines(find_right_textbox(s6), [
    "原声倒带的等待权衡与实测数据",
    "• 内存区仅 468.75 KB，15s 后覆写清零",
    "• STFT 对 a38_noisy.wav 最低 20% 底噪电平实际降 10.6 dB",
    "• SpeechEventTracker 锚定本句首帧高能点自适应裁剪：",
    "• 5 条清晰首段样本前置空白由 1055~1276ms 降至 0~176ms，既保句首又减死等"
])
replace_slide_picture(s6, figures_dir / "fig2_stft_enhancement.png")

# Slide 7: 本机拾音路由与进兜 200Hz 高通 (嵌入更新后 fig1)
s7 = prs.slides[6]
set_tf_lines(s7.shapes[0], ["六、核心机制 3：本机拾音保留媒体模式与进兜 200Hz 高通"])
set_tf_lines(s7.shapes[2], ["诚实界定高通滤波器物理能力边界与蓝牙通道差异，实际耳机兼容与遮挡仍须真机验证"])
set_tf_lines(find_right_textbox(s7), [
    "路由透明设计与工程局限说明",
    "• 默认手机拾音 + 蓝牙媒体播音，蓝牙耳机麦兜底默认关闭",
    "• 200Hz 二阶高通实算将 60Hz 低频抑低 21.0 dB，1kHz 主频近 0 衰减",
    "• 诚实边界：高通仅削减低频成分，裤兜复杂衣物摩擦与物理遮挡仍待真机测明"
])
replace_slide_picture(s7, figures_dir / "fig1_biquad_filter.png")

# Slide 8: 5级策略消融实验与保留集实测 (嵌入新增 fig5!)
s8 = prs.slides[7]
set_tf_lines(s8.shapes[0], ["七、实证：49 条跨声线 5 级策略消融与独立保留集评估"])
set_tf_lines(s8.shapes[2], ["跨 Huihui / Kangkang男声 / Yaoyao女声实测；严格分列 AUTO / REVIEW / MISS / 误打断"])
set_tf_lines(find_right_textbox(s8), [
    "每一步机制可量化的独立收益",
    "• 仅靠子串基线(S1)：16 条负样本误打断 9 次（56.2%）",
    "• 加边界与撤回(S2)：误打断直接清零（0/16），绝不乱切歌",
    "• 加偏置与门控(S3)：未调参保留集 AUTO 从 3 增至 5（0 误打断）",
    "• 加句尾 Wiener(S4)：强噪再捞回 1 条核对；仍如实存在 5/9 强噪漏检待实机优化"
])
replace_slide_picture(s8, figures_dir / "fig5_ablation_evaluation.png")

# Slide 9: 两级 VAD 门控与 YAMNet 边界 (嵌入修正后 fig3)
s9 = prs.slides[8]
set_tf_lines(s9.shapes[0], ["八、两级自适应 VAD 门控统计与环境警报辅助定位边界"])
set_tf_lines(s9.shapes[2], ["严格区分“静默帧跳过唤醒比例”与“整机电池省电率”，YAMNet 警报诚实居中提示"])
set_tf_lines(find_right_textbox(s9), [
    "门控机制与严谨声明",
    "• 稳态底噪追踪 + 1200ms Hangover，休眠收尾主动冲刷缓冲尾字",
    "• 图中 69.3% 仅代表该演示序列未唤醒识别帧占比，不可等效为整机电池省电率",
    "• 手机端 YAMNet 仅作为辅助危险音检测；单手机麦无法判断左右来车，恒居中提示"
])
replace_slide_picture(s9, figures_dir / "fig3_vad_power_funnel.png")

# Slide 10: 跨端协同边界与局域网协议
s10 = prs.slides[9]
set_tf_lines(s10.shapes[0], ["九、四端协同实现细节与局域网 UDP 通信边界披露"])
set_tf_lines(s10.shapes[2], ["明确区当局域网热点 UDP 与蓝牙直连，确保无网环境下核心手机单机独立可靠运行"])
set_tf_lines(s10.shapes[5], [
    "手机主端 & Windows 桌面端",
    "• 手机支持悬浮胶囊与快捷磁贴，78 项 JUnit 零失败",
    "• Windows EXE 含 50ms WinMM 采集、常驻 OCR (热态 26.9ms) 与 WebView2",
    "• Core Audio 实测 1.0→0.2→1.0 恢复，780×600 小窗紧凑显示"
])
set_tf_lines(s10.shapes[7], [
    "WearOS 手表 & 安卓第二屏",
    "• :wear 模块同时产出手表 Watch 与伴侣 Companion 安装包",
    "• 局域网通畅时同步加密字幕、分级震动与遥控重听 5 秒",
    "• 诚实边界：依赖同 Wi-Fi/热点 UDP；校园隔离或纯蓝牙无网时手表不联动"
])
set_tf_lines(s10.shapes[9], [
    "AES-256 + HMAC 安全设计",
    "• 16 位随机码派生双密钥，先认证后解密 + 30s 时间窗/Nonce 防重放",
    "• 同步默认关闭，硬校验仅放行 RFC1918/CGNAT 私网地址",
    "• 已通过 Kotlin/C# 双向加密互通与防伪造包实跑测试"
])

# Slide 11: 诚实总结验证数据与明确未测项
s11 = prs.slides[10]
set_tf_lines(s11.shapes[0], ["十、本机验证收据、技术贡献清单与真机未测边界"])
set_tf_lines(s11.shapes[2], ["78 项 Android + 57 项 Windows + 11 项 UI + 49 条消融评测全部可复现；5 项真机指标保持未测"])
tbl11 = s11.shapes[4].table
rows11 = [
    ["维度", "真实工程实现、本机实证与未测边界坦诚说明"],
    ["1. 已验证完整链", "78 项 JUnit + 3 Lint + 5 APK；57 项桌面测试（含真实 TTS G7012→8A 接力、-18.4dB 远场提前 1.90s 唤醒与 26.9ms 热态 OCR）+ 11 项 UI 全过。"],
    ["2. 消融与泛化成果", "49 条跨声线实测：Diag8 8/8 自动；保留集 S3 热词偏置带来 +2 AUTO、S4 复核多捞回 1 条；误打断从基线 9/16 压至 0/16。"],
    ["3. 贡献明确划分", "复用 Vosk/YAMNet/ML Kit/WinOCR；团队自研集中在动态任务边界匹配、流式撤回、自适应句首切片回放、Wiener 复核及变更接力状态机。"],
    ["4. 坦诚未测边界", "当前未连物理手机/手表：真机后台保活、蓝牙路由兼容、真实食堂现场准确率、2 小时续航及三段实机延迟均诚实保持 false 未测。"],
    ["5. 真机对照试验", "已备好新版《校园真实场景试用验证表》与分析脚本，待接真机后按 ≥2 机型/耳机矩阵补齐实采对照数据。"],
]
for r_i, row in enumerate(rows11):
    for c_i, val in enumerate(row):
        set_cell_text(tbl11.rows[r_i].cells[c_i], val)

# Slide 12: 演示路线与下一步实机攻关计划
s12 = prs.slides[11]
set_tf_lines(s12.shapes[0], ["十一、答辩实操演示流程与真机实地测试推进计划"])
set_tf_lines(s12.shapes[2], ["展示真实离线引擎与音频实验室表现，明确区分演示范围与下一阶段实机实采计划"])
set_tf_lines(s12.shapes[5], [
    "桌面 / 手机实机演示步骤",
    "• Step 1：导入或粘贴取餐/高铁文本，演示离线 OCR 抽词与人工点击确认挂载",
    "• Step 2：运行真实 Vosk 流式音频：对比 A38 自动重播、A380 静默拦截与强噪 A38 仅推核对",
    "• Step 3：播放 G7012 检票口变更广播音频，展示识别归属 → 一键改绑 → 继续命中 8A",
    "• Step 4：展示 49 条跨声线消融 JSON、WebView2 UI 与零本地录音隐私擦除验证"
])
set_tf_lines(s12.shapes[7], [
    "下一阶段实地验证与交付物",
    "• 真机实采计划：在两款品牌手机与蓝牙耳机上实测食堂点餐、锁屏进兜、断连重连、来电中断",
    "• 定量指标清单：分别测量 AUTO/REVIEW/MISS/误打断、三段端到端延迟与 2 小时实机耗电",
    "• 本机可核验包：5 个签名 APK + Windows 独立 EXE + 源码 ZIP + SHA256SUMS 零误差清单",
    "• 工程收据：evidence/verification-summary.json 与 speech-ablation-evaluation.json"
])

finalize_deck(prs)
prs.save(pptx_path)
print("UPDATED_PPTX:", pptx_path, pptx_path.stat().st_size, "bytes")
