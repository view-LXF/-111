# 第三方组件与模型

本工程包含既有项目的模型和运行库，本轮没有重新训练这些模型。各组件版权及授权归各自作者；应用自身代码的授权由项目所有者决定。

| 组件 | 工程内用途 / 版本 | 原始来源 |
| --- | --- | --- |
| Vosk | Android 0.3.47；Windows libvosk 离线语音识别 | https://github.com/alphacep/vosk-api （Apache-2.0） |
| vosk-model-small-cn-0.22 | Android 与 Windows 的中文模型 | https://alphacephei.com/vosk/models （官方模型表列为 Apache-2.0） |
| sherpa-onnx | Android 2.0.2 AAR；Windows `org.k2fsa.sherpa.onnx` + `runtime.win-x64` 2.0.2 | https://github.com/k2-fsa/sherpa-onnx （Apache-2.0） |
| Dolphin CTC (`model.int8.onnx`) | Android 与 Windows 离线方言辅助识别模型 | https://github.com/DataoceanAI/Dolphin （Apache-2.0） |
| TensorFlow Lite | Android 2.14.0 环境声音推理 | https://github.com/tensorflow/tensorflow （Apache-2.0） |
| YAMNet | 工程既有 yamnet.tflite、521 类标签，未重新训练 | https://github.com/tensorflow/models/tree/master/research/audioset/yamnet |
| AndroidX / Compose / Material | 手机和伴侣界面、生命周期与权限 | https://developer.android.com/jetpack/androidx |
| ML Kit Chinese Text Recognition | 16.0.1，随 APK 打包的中文 OCR | https://developers.google.com/ml-kit/vision/text-recognition/v2/android |
| JNA | 5.13.0，Android 原生桥接 | https://github.com/java-native-access/jna |
| pinyin4j | 2.5.1，汉字拼音转换 | https://pinyin4j.sourceforge.net/ |
| Microsoft WebView2 SDK | 1.0.2792.45，桌面 HTML 宿主；DLL 沿用原项目 | https://www.nuget.org/packages/Microsoft.Web.WebView2/1.0.2792.45 |
| ONNX Runtime | 本次 Android arm64 的 `libonnxruntime.so` 和 Windows x64 的 `onnxruntime.dll` 均标识为 1.28.2 | 随本工程既有 sherpa-onnx 运行库提供 |
| MinGW 运行库 | Windows 语音依赖 `libstdc++-6.dll`、`libgcc_s_seh-1.dll`、`libwinpthread-1.dll`，具体工具链版本待核实 | 工程既有 `runtime_bundle.zip` |
| Windows OCR / Core Audio / WinMM | 操作系统提供的接口，未打包操作系统组件 | https://learn.microsoft.com/windows/ |

Apache-2.0 许可证副本见 licenses/Apache-2.0.txt；WebView2 SDK 条款见 licenses/WebView2-LICENSE.txt 与 licenses/WebView2-NOTICE.txt。其他依赖的原始 POM、AAR、JAR 与 LICENSE 随其 Maven 包分发，构建使用版本见 app/build.gradle.kts、wear/build.gradle.kts。

内置 demo_clips 包含原项目已有的带噪 TTS 音频，以及本轮用 Microsoft Huihui Desktop 生成的四条清晰对照音频（见 CONTROLS.txt 与 scripts/generate-controls.ps1），用于功能诊断，不是真实场景试验集；不能据此宣称现场正确率或漏报率。现有 TFLite 二进制未附导出脚本，本轮仅校验张量和标签接口，尚未重建其导出链路。

本次构建材料没有单列 ONNX Runtime 和上述 MinGW 运行库的完整许可与通知文件。上表记录实际打包内容。对外分发前，请按所用二进制版本核对来源、原始条款和随包文件。

## 排号实验单独使用的素材

- [DEMAND 录音库](https://doi.org/10.5281/zenodo.1227121)由 Joachim Thiemann、Nobutaka Ito、Emmanuel Vincent 等提供。实验取 PCAFETER、PSTATION 和 PRESTO 的第 8 通道。仓库记录来源、文件摘要、起点和目标信噪比，不随公开包附上这些原音及其混合音频。
- [MAGICDATA Mandarin Chinese Read Speech Corpus](https://www.openslr.org/68/) 来自 MAGIC DATA Technology Co., Ltd.，数据页标注 CC BY-NC-ND 4.0。仅在本机使用开发集。公开记录不含录音、朗读文本、识别文本或原说话人编号。
- [sherpa-onnx 的 VITS 预训练语音资料](https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html)与 [AISHELL-3 语料说明](https://www.openslr.org/93/)用于明确第二个合成器的来源。四个预设均属于同一个合成器，不能作为四名真实参与者。模型、语料与生成波形不随本次实验记录再分发。
- Windows 开发对照使用本地系统提供的 Huihui、Yaoyao、Kangkang 等语音。合成的测试口令用于比较，未复制操作系统或其语音库。演示视频如使用合成讲解，会在材料中标注。
- 模型和第三方库的许可与项目代码许可分开。完整构建包内的项目源代码、安卓运行模型和固定实验记录各有对应来源。涉及再分发、商业用途或替换语音包时，需复核权利人的原始条款。
