# EchoGuard 2.6（方言增强版）工程说明

## 目录

| 目录 | 职责 |
| --- | --- |
| app | Kotlin / Compose 手机端，Vosk、sherpa-onnx Dolphin 方言、TFLite、ML Kit、本地服务和音频 |
| wear | 共享 Compose 界面与连接服务；watch / companion 两种 flavor |
| shared | 手机、伴侣共用的加密协议与严格 JSON 编解码 |
| desktop/src | .NET Framework WinForms / WebView2 宿主、本地 Vosk + sherpa-onnx Dolphin、OCR、Core Audio |
| desktop/assets | 离线 HTML、Windows OCR helper、桌面 Vosk/Dolphin 模型与原生运行库 |
| desktop/tests | 桌面核心、受控音量、麦克风生命周期检查 |
| scripts | 可重复的构建与验证入口 |

## 处理链

采集线程（50ms 低延迟帧） → 15 秒原始 PCM 环形区 → 有界推理队列（16 帧） → FarFieldAudioBooster（85Hz 只作能量估计；识别样本线性增益，接近满幅才限幅） → VAD（默认 -52 dBFS） / Vosk → 号码及方言增强拼音策略（含 `n/l` 鼻边音、`hu/fu` 晓非合口、撮口呼展唇化与 `r/l` 音系容差、数字夹心 `林/洞→零` 与 `拐→七` 同音归一化） → 流式事件跟踪（Stage-1 锁界即刻先导水滴唤醒 + Stage-2 原声区间快照） → 提醒、AGC 增强回放及同步；若句尾或 VAD 休眠收尾结束且本段存在有效语音，则由有界串行队列 `BoundedReviewQueue` 异步执行：`DialectSpeechEngine`（Dolphin `model.int8.onnx`，含 20ms 能量帧首尾静音裁剪与 10s 窗口封顶，通过 `DialectReviewPolicy` 仅产出 `FUZZY_SUSPECT` 人工核对提醒与参考字幕，不自动打断媒体播放）以及可选 `NoiseReviewFilter`（512 点 Wiener 谱减）+ `NoiseReviewPolicy` 二次全词表复核。Android 端通过 `AssetModelInstaller.ensureDialectModelReady` 将压缩打包的 Dolphin 模型流式部署到私有目录映射加载，兼顾体积瘦身与端侧零联网推理。

手机另用 YAMNet 检查环境声音，独立于语音 VAD。真实方向固定 CENTER。队列过载时丢弃旧帧并重置识别连续性；界面显示丢帧计数。停止、清空或重启时更换代次，迟到帧不应写入新会话或派发旧提醒。

数字任务走 QueueNumberMatcher，避免普通字符串包含和拼音近似跨越号码边界。SpeechMatchPolicy 限制偏置解码的单独证据。SpeechEventTracker 聚合同一轮流式命中，保留前段并等待结束/静音，防止部分结果提前占用冷却。

## 存储与生命周期

Android LocalStateStore、Windows settings_v2.json 保存任务、阈值和连接码。Android 备份规则排除本地状态。音频和字幕不通过这些配置存储。

Android 使用麦克风前台服务持续监听，Wear 使用 connectedDevice 前台服务维持连接。两端仍受系统权限、电量和网络限制。桌面原生录音使用事件通知和独立线程，停止后等待采集线程退出再释放 native buffer。

## 同步协议 v2

UDP 45820 / 45821；16 位随机连接码；从连接码确定性派生独立 AES 与 HMAC 密钥。消息先认证后解密，检查时间窗口及 nonce；代码旋转会清除旧配对。连接码保存在当前用户私有配置中，应按凭证对待。

协议发送提醒文本和控制命令，不发送声音。心跳间隔约 4 秒，15 秒无心跳显示断线。加密互通测试使用实际 Kotlin 和 C# 实现。它与 WearOS Data Layer 不互通，也不接受旧明文协议。

## 构建

Android：JDK 17 或 21、Android SDK 35、Gradle Wrapper 8.9、AGP 8.7.3。在 local.properties 中填写 sdk.dir，或配置 ANDROID_HOME；源码包不包含本机绝对 SDK 路径。首次构建需要联网下载 Gradle/Maven 依赖。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :wear:lintWatchDebug :wear:lintCompanionDebug :app:assembleRelease :wear:assembleRelease --no-daemon
```

Windows 端使用 .NET Framework C# 编译器。请先按[源码构建说明](../README.md)还原 WebView2 SDK、ONNX Runtime 和 sherpa-onnx 依赖，再执行以下命令。

```powershell
.\desktop\build.ps1 -OutputDirectory .\artifacts\desktop -RunTests -OcrTest
```

统一验证并附桌面交互与硬件检查：

```powershell
.\scripts\verify.ps1 -OcrTest -SpeechTest -UiCheck -HardwareChecks
```

`-Offline` 仅适用于依赖已缓存的环境；`-SkipAndroid` / `-SkipDesktop` 可分平台运行。硬件检查只获取并立即丢弃短时麦克风采样，音量检查只操作自己创建的测试进程。验证输出写入 artifacts 下，不纳入源码。

当前安卓 release 沿用本地 debug 签名配置以便侧载，正式发布需配置发布证书及版本管理。

## 本轮先导策略

裸号与姓名等待完整事件；目标号码必须自身具有明确结束语境才提前提醒。纯数字须排除尚未说完的窗口/餐台语境。先导音最终撤回仍计打断。只有实际提醒会抑制句尾复核，短暂匹配撤回不抑制。原声与降噪全词表候选同时支持完整号码且边界明确时，仅生成核对事件。候选不跨语段拼接，不用任务约束识别器。
