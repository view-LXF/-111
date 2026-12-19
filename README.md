# 听界 EchoGuard v2.6.0（手机多风格版）

手机端默认直接进入极简首页，可切换像素电玩、少女樱粉和长辈大字模式。调试包使用独立应用 ID `com.echoguard.app.pixel`，可与正式版同时安装，任务和偏好设置相互独立。

> 请使用当前分支的源码。仓库根目录里的 v2.6.0 历史压缩包不含后续修复。离线模型和部分原生依赖需要按下方构建说明另行还原。

## 叫号复核与参赛演示

在「设置 → 打开音频实验室」运行两段合成样音，查看 F36 和相似号的实际读号结果。新增的固定词表复核只会提示人工判断。用 `gradlew.bat -PcompetitionInstall=true :app:assembleDebug` 生成「听界·复核」（`com.echoguard.app.competition`），可与上版「听界·像素」并存。普通调试构建仍使用原包名。使用真机评测脚本时，按实际安装包设置全局参数 `--package com.echoguard.app.competition`。

- [两组可复现的合成音频实验](docs/experiments/queue-review/README.md)分别列出 113 条历史录音的模拟增量和 56 条新合成压力测试，保留漏检及误命中。
- [演示流程和真人对照测试方案](docs/experiments/queue-review/答辩与实测.md)配套 [生成与统计脚本](scripts/field-trials.py)。新版尚未完成真人场景验证。

## 2026-12-12 手机真机五维综合实验与评测套件

[五维真机实验报告](docs/experiments/2026-12-12/REPORT.txt)记录了在实体 iQOO 13（Android 16）上基于 PR #2 代码的扩展实测结果，并配套合入 `debug` 真机评测探针（[PhoneExperimentInstrumentation.kt](app/src/debug/java/com/echoguard/app/testing/PhoneExperimentInstrumentation.kt)）与主机控制脚本（[run-phone-experiments.py](scripts/run-phone-experiments.py)）：

- **113 条端侧离线回归**：`Core_49 + Fresh_52 + Fresh_20261204_12` 共 77 条正样本 `33 自动 / 23 核对 / 21 漏检`，36 条负样本 `0 误打断 / 5 误核对 / 31 拒绝`，流式耗时中位数 `309ms`。
- **34 次近场外放实测**：覆盖单目标 `A38`（10次）、跨场景 `F12/208/B24/B25`（8次）、5 任务并发防串扰（8次）与 `-9.1 dB` 弱信号衰减（8次），34/34 通过 6 dB 送达筛查（0 削波、0 自动误打断）。
- **核心子系统与 4-Tab UI**：3 类样票 ML Kit 中文 OCR 全命中（32~128 ms），QR + `AES-256-CBC/HMAC` 50 次往返全通且拦截重放/篡改/过期，200Hz 高通滤波 60Hz 衰减 `-20.96 dB`，15s 内存环回零落盘，`MainActivity` 4 页面切换零崩溃。
- **180 秒真实前台服务息屏稳定性**：`EchoGuardAudioService` 在 `mWakefulness=Asleep` 下稳定运行 180 秒（13 次心跳同进程 0 崩溃、0 文件落盘、VAD 静默比 `49.48%`），息屏期间 8 次外放实测唤醒 3 次后台核对通知并附带回放快照。
- **客观边界**：既有 `DialectProbeInstrumentation` 在真机超时未退出已单列记录；仍缺真实嘈杂食堂盲测、蓝牙耳机出声延迟与 2 小时整机续航实测。可在仓库根目录运行 `python docs/experiments/2026-12-12/verify_data.py` 离线复核。

## 2026-12-07 候选构建平板实验

[实验报告与数据](docs/experiments/2026-12-07/REPORT.txt)记录了本地 `2.7.0-rc1/rc2` 候选构建的平板实验：27次播放仅18段不同合成音频，rc1完整目标播报观察到2次自动提醒、4次核对和6次无提醒，另有原生闪退；rc2的605秒锁屏短测未复现退出。送达不确定、重复语料和未计分真人项目均单列，现有证据不足以宣称国赛验收达标。

本次归档只补充数据，候选源码和APK未随本次提交发布，不能将候选构建的122项测试结果视为仓库v2.6.0源码的CI结果。可在仓库根目录运行 `python docs/experiments/2026-12-07/verify_data.py` 离线复核文件哈希及统计。

![Version](https://img.shields.io/badge/Version-v2.6.0-08808a?style=flat-square)
![License](https://img.shields.io/badge/License-Apache--2.0-10b981?style=flat-square)
![Offline Engines](https://img.shields.io/badge/Offline_ASR-Vosk_%2B_Dolphin_CTC-0284c7?style=flat-square)
![Platforms](https://img.shields.io/badge/Platforms-Android_%7C_WearOS_%7C_Windows-334155?style=flat-square)

面向耳机佩戴者的**任务感知叫号提醒与原声回溯**全端离线原型系统，覆盖 **Android 手机主端（`:app`）**、**WearOS 手表 / 安卓伴侣屏（`:wear`）** 与 **Windows 独立桌面客户端（`desktop/`）**。

聚焦戴耳机等餐、门诊取药与车站候车时“降噪漏号 vs 通透吵杂”以及“听到尾词却错过前半句叫号”的高频场景，在 **100% 端侧离线推理、15 秒内存环形缓冲零落盘** 的约束下，实现从票据抽取、号牌严苛边界守护、Dolphin 方言句尾辅诊到跨端加密同步的完整闭环。

---

## 一、Acoustic Studio V2.6 全端界面实景

| 浅色声学座舱（Windows 桌面端） | 深色极光座舱（Windows 桌面端） |
| :---: | :---: |
| ![浅色声学座舱](docs/figures/desktop-home-light.png) | ![深色声学座舱](docs/figures/desktop-home-dark.png) |

| 跨端加密同步与离线配对二维码 | 无边框可拖拽灵动小窗（560×92） |
| :---: | :---: |
| ![连接手表与二维码](docs/figures/desktop-devices.png) | ![迷你悬浮岛](docs/figures/desktop-mini-island.png) |

### Android 手机端快速上手

[旧版昼夜启动动画存档](docs/figures/android-river-opening.mp4)

<p>
  <img src="docs/figures/android-first.png" width="30%" alt="添加排号与快捷时长">
  <img src="docs/figures/android-multi.png" width="30%" alt="同时监听多个号码">
  <img src="docs/figures/android-active.png" width="30%" alt="夜间监听与重听">
</p>

以上截图是旧版界面示例。新版可通过 [Compose 预览](app/src/debug/java/com/echoguard/app/ui/screens/ListeningPreviews.kt) 查看不同风格和长辈模式。

1. 开始监听前，在首页选择模式。「持续守护」需要手动停止。「定时 30 分钟」从麦克风服务启动时计时。「命中 1 次即停」在真实麦克风首次高置信度命中监听词、播完提醒后停止。疑似近音、环境警报和演示音频不会触发自动停止。切换模式前请先停止监听。
2. 输入号码后点「+」快速添加，或点场景卡填写真实内容。场景中的号码仅作示例。「高级」可选排号、车站、姓名或自定义，分别设置监听词有效期。姓名长期保留。也可以拍照或从相册导入票据，核对识别结果后再保存。模型就绪且类别已开启时，添加监听词会尝试启动麦克风。
3. 点监听词可修改、暂停、重新启用，或将仅核对的词恢复为自动提醒。点「×」删除单个词，点「清空」需确认，可一次撤销整批删除。暂停或清空全部词后，麦克风仍可能在监听环境声。需要结束时请点「停止」。
4. 首页顶部可重听最近最多 5 秒。「最近提醒」和「提醒」页可重听指定事件的片段，最多保留 5 条音频快照，每条最长保留 15 秒。自动或手动停止监听都会清空本次提醒和回放，不会提前删除仍在有效期内的监听词。
5. 「设备」用于连接手表或伴侣屏。「设置」可调整界面风格、提醒类别、识别灵敏度及隐私选项。示例票据位于「设置 → 打开音频实验室」。不需要方言参考时，可关闭「方言与口音辅助识别」，下次冷启动会跳过方言模型。

### V2.6.0 核心亮点
- **双引擎离线方言辅诊对齐**：Vosk 实时流式主引擎搭配 Dolphin (`model.int8.onnx` / `sherpa-onnx 2.0.2`) 句尾方言辅助解码器；支持 `n/l`、`hu/fu`、撮口呼展唇化与 `r/l` 音系容差、数字夹心归一化以及 `比武→比五` / `务实→五十` 等排号切词修复。通过 `DialectReviewPolicy` 强制将方言辅诊输出封顶为 `FUZZY_SUSPECT` 人工核对提醒，绝不擅自打断媒体播放。
- **15 秒内存原声倒带与自适应裁剪**：仅保留 `468.75 KB`（16kHz / 15s）RAM 环形缓冲，零音频文件落盘；命中使用高能语音帧锚点自适应裁剪句首静音，同屏对比“听增强版”与“听原声”，快照到期自动覆写归零。
- **纯离线 QR 配对与伴侣一键粘贴**：内置零外部依赖 ISO/IEC 18004 QR 生成器（`PairingQrCodec.kt` + 桌面同构 Canvas），主端同屏展示 16 位连接码与配对二维码，WearOS / 伴侣屏支持剪贴板智能一键拆分填入，并通过 `AES-256-CBC + HMAC-SHA256` 在同一局域网/热点安全同步。
- **全端声学界面重塑**：Windows 桌面端新增系统托盘常驻、无边框圆角可拖拽灵动小窗与 780×600 窄窗自适应；Android 提供监听、提醒、设备、设置四个入口。

---

## 二、声学处理与非对称安全决策流水线

```mermaid
flowchart LR
    A["50ms 拾音帧<br/>(15s RAM 环回零落盘)"] --> B["FarFieldBooster + 两级 VAD<br/>(弱音线性增益 + 静默门控)"]
    B --> C["Vosk 实时流式主识别<br/>+ QueueNumberMatcher"]
    C -->|高把握完整号牌与封闭边界| D["AudioFocus 压低媒体音<br/>+ 句首自适应裁剪重播原声"]
    C -->|流式扩展为长号或异姓名| E["SpeechEventTracker<br/>立即撤回并降级"]
    C -->|句尾存在有效语音但未命中| F["BoundedReviewQueue<br/>Dolphin 方言 + Wiener 谱减"]
    F -->|仅当边界明确且无主识别冲突| G["FUZZY_SUSPECT 人工核对<br/>胶囊通知 / 伴侣震动（绝不打断音乐）"]
```

---

<!-- validation:start -->
## 三、v2.6.0 开发主机验证记录（2026-12-04）

以下数据对应[原始验证记录](docs/latest-validation.json)中的构建，后续源码改动需另行验证。详见[验证说明](docs/VALIDATION-v2.1.md)和[回归自检报告](docs/REDTEAM-AUDIT-v2.1.md)。

本轮自动化验证：111 项 Android 单元测试、74 项 Windows 核心/OCR/Vosk 测试、16 项 UI 检查通过；5 个 APK 已校验，双向加密互通、本机音量恢复与麦克风启停通过。实体手机/手表、现场准确率、续航与端到端延迟未测。 arm64-v8a 安装包为 156.68 MiB。

**49 条固定合成样本的四级策略对照**

| 策略 | 诊断集 AUTO/核对/漏检 | 清晰固定集 AUTO/核对/漏检 | 噪声固定集 AUTO/核对/漏检 | 全部正样本 AUTO/核对/漏检 | 负样本误打断/误核对/拒绝 |
| --- | --- | --- | --- | --- | --- |
| S1 子串基线 | 8 / 0 / 0 | 13 / 0 / 3 | 4 / 0 / 5 | 25 / 0 / 8 | 9 / 0 / 7 |
| S2 边界与撤回 | 7 / 1 / 0 | 7 / 7 / 2 | 1 / 2 / 6 | 15 / 10 / 8 | 0 / 1 / 15 |
| S3 偏置与先导 | 7 / 1 / 0 | 7 / 7 / 2 | 1 / 2 / 6 | 15 / 10 / 8 | 0 / 1 / 15 |
| S4 句尾复核 | 7 / 1 / 0 | 7 / 9 / 0 | 1 / 2 / 6 | 15 / 12 / 6 | 0 / 1 / 15 |

本轮 33 条正样本：15 自动提醒、12 人工核对、6 漏检。16 条负样本误打断 0 次、误核对 1 次，统计包含已发出的先导音。评测使用 50ms 帧、远场增强与 300ms 预卷；先导音后续被撤回仍计入打断。这些固定合成样本用于开发回归，不能替代真人现场识别率，也不能证明音箱级远场能力。
<!-- validation:end -->

### 客观边界声明
- 以下为 v2.6.0 历史开发主机记录；该记录的 **5 项实机指标保留当时的未测状态（`false`）**：`android_hardware_tested`、`wear_hardware_tested`、`field_accuracy_measured`、`battery_measured`、`end_to_end_latency_measured`。
- 上述 49 条固定合成样本已用于开发回归调试，不能直接等同于真实嘈杂食堂/候车厅现场准确率；穿戴联动依赖同一局域网/热点 UDP 通信，并非蓝牙直连。真机实测流程见 [docs/手机真机验收步骤.txt](docs/手机真机验收步骤.txt)。

---

## 四、安装使用与从源码构建

### 方式 1：直接下载安装包（开箱即用）
当前仓库尚未发布 Release。以下是计划提供的成品文件名；发布后可在仓库 Releases 中下载：
- Windows 10/11 (x64)：`EchoGuard-Desktop-v2.6.0.exe`（双击运行，自动部署离线引擎）
- Android 手机（首选）：`EchoGuard-v2.6.0-arm64-v8a.apk`
- WearOS 手表 / 安卓第二屏：`EchoGuard-WearOS-v2.6.0.apk` / `EchoGuard-Companion-v2.6.0.apk`

### 方式 2：从源码完整还原模型与编译
> 为遵守 GitHub 单文件上传规范，离线语音模型与原生运行库单独打包为 `EchoGuard-Offline-Models-v2.6.0.zip`，目前尚未作为 Release 附件发布。

1. 克隆或下载本仓库源码后，向项目维护者取得 **`EchoGuard-Offline-Models-v2.6.0.zip`**（或待 Release 发布后下载），放到仓库根目录（或上级目录）。
2. 运行离线模型一键还原脚本（PowerShell）：
   ```powershell
   .\scripts\restore-models.ps1
   ```
3. 复制 `local.properties.example` 为 `local.properties` 并填写您的 `Android SDK 35` 路径（`sdk.dir=...`）。
4. 运行双端全量构建与自动化校验（Windows PowerShell 5.1）：
   ```powershell
   powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1 -OutputDirectory .\artifacts\verified-v260 -Offline -OcrTest -SpeechTest -UiCheck -HardwareChecks
   ```

---

## 五、目录结构与开源许可

| 目录 / 文件 | 说明 |
| :--- | :--- |
| `app/` | Android 手机主端源码（Kotlin + Jetpack Compose + Vosk + sherpa-onnx + ML Kit） |
| `wear/` | WearOS 手表端与 Companion 安卓伴侣端 |
| `shared/` | 双端共享 `AES-256-CBC + HMAC-SHA256` 协议、严谨 JSON 编解码与离线 QR 矩阵生成 |
| `desktop/` | Windows .NET 4.x WinForms / WebView2 客户端源码、声学引擎与桌面测试套件 |
| `scripts/` | 还原模型（`restore-models.ps1`）、全量验证（`verify.ps1`）、自检（`audit-redteam.py`）与打包脚本 |
| `docs/` | 技术申报书、路演交互大屏、架构说明、消融数据及真机实测模板 |

- 本项目源码基于 [Apache License 2.0](LICENSE) 发布；第三方开源模型与运行库许可清单请参阅 [THIRD_PARTY.md](THIRD_PARTY.md) 与 [licenses/](licenses/)。
