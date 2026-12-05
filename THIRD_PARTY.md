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
| Windows OCR / Core Audio / WinMM | 操作系统提供的接口，未打包操作系统组件 | https://learn.microsoft.com/windows/ |

Apache-2.0 许可证副本见 licenses/Apache-2.0.txt；WebView2 SDK 条款见 licenses/WebView2-LICENSE.txt 与 licenses/WebView2-NOTICE.txt。其他依赖的原始 POM、AAR、JAR 与 LICENSE 随其 Maven 包分发，构建使用版本见 app/build.gradle.kts、wear/build.gradle.kts。

内置 demo_clips 包含原项目已有的带噪 TTS 音频，以及本轮用 Microsoft Huihui Desktop 生成的四条清晰对照音频（见 CONTROLS.txt 与 scripts/generate-controls.ps1），用于功能诊断，不是真实场景试验集；不能据此宣称现场正确率或漏报率。现有 TFLite 二进制未附导出脚本，本轮仅校验张量和标签接口，尚未重建其导出链路。
