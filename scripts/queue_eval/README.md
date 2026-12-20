# 如何复核听界的叫号实验

从工程根目录运行。最快的核验只依赖 Python 3.10 或更新版本和仓库中的文件，不访问手机、扬声器、麦克风或网络。请选择与需求对应的层次。表格校验能发现缺项、错位及汇总错误，无法独立重建已经过去的现场。

新增的[顾客与窗口对照](../../docs/experiments/counter-check/README.md)单独保留三个批次。运行 `python -X utf8 scripts/queue_eval/counter_report.py --folder build/mobile` 后打开 `build/mobile/叫号对照.html`。它先校验数据，再生成可筛选的单文件页面。无需音频文件和浏览器插件。

若要回归测试离线页面，可按[浏览器测试说明](../field/tests/README.md)设置 `FIELD_CHROME` 和 Node.js 依赖，然后运行 `node --test scripts/queue_eval/counter_report.test.cjs`。页面不在默认位置时，用 `COUNTER_REPORT` 指向生成的 HTML 文件。

## 一、校验公开记录

~~~powershell
python -X utf8 -m unittest discover -s scripts/queue_eval
python -X utf8 scripts/queue_eval/verify_all.py
python -X utf8 scripts/queue_eval/platforms.py
python -X utf8 scripts/queue_eval/report.py --output build/desktop.html
python -X utf8 scripts/queue_eval/field_report.py --folder build/mobile
~~~

第一行使用程序构造的样例和已有公开数据检查校验器。第二行核对样本摘要与关联、两轮 Android 文件配对、首轮外放、开发集去重、反向复验、资源计数以及公开朗读库的逐条计数。第三行在相同 324 个输入上对照首轮手机流式路径和 Windows 整句路径。第四行生成桌面报告。若有源码整包的冻结合成音频，给第四行加上参数 `--dev benchmark-audio --challenge benchmark-audio/clean` 可试听原声，带背景的样本播放同一条无混音原句。

最后一行生成首轮、复测两份离线页面和 6 份 CSV。打开 `build/mobile/从这里开始.html`，从首轮结果跳转到复测。仅查看第二轮的 4 张表时，可以单独运行以下命令，再打开 `build/mobile/真机复测.html`。

~~~powershell
python -X utf8 scripts/queue_eval/phone_repeat.py --verify
python -X utf8 scripts/queue_eval/repeat_report.py --folder build/mobile
~~~

`phone_repeat.py` 只校验已登记的第二轮文件实验。它按清单和 WAV 摘要校对同一输入，重算版本差异、分组、重抽、重复记录和进程开销。第二轮没有外放，页面仅引用并复核首轮外放的设备、APK、音频、顺序、测量和汇总。主测 CSV 的 previous 列指首轮，反向 CSV 的 previous 列指同版主测。合成原句来自清单。

## 二、用生产规则重新判定合成样本

在 64 位 Windows 上设置 JAVA_HOME 为 JDK 17，设置 ANDROID_HOME 或在 local.properties 写入 SDK 路径。需要 Android SDK 35 和构建依赖，首次构建可能下载 Gradle 8.9 及依赖。完成以下步骤不需要桌面语音引擎、音频文件或手机。

~~~powershell
.\gradlew.bat -PnationalInstall=true :app:compileDebugUnitTestKotlin
python -X utf8 scripts/queue_eval/verify_all.py --kotlin
~~~

脚本从 Gradle 的缓存和编译结果启动 JVM。使用仓库中的模型输出重放匹配、辅助识别核对、候选、固定词表及受限重读，逐项比对输出文件的结构和内容。基准另编译一次 6254cf4 的 9 个文件，验证 493 条上版决定与路径。源码整包附 comparison/6254cf4，Git 工作树默认使用历史提交，也可用 --source 指向该版已解出的源码根目录。只在 app/build 临时目录写入重算结果。

| 要核实的问题 | 先看哪份材料 | 对应的复算程序 |
|---|---|---|
| Windows 如何查出提示减少的样本 | [Windows 两种回放配置](../../docs/experiments/windows-queue/README.md) | windows_pair.py，可同时核对 WAV |
| 顾客号与同号服务窗口会混淆吗 | [三组 492 个目标配对](../../docs/experiments/counter-check/README.md) | counter_check.py、counter_report.py |
| 换号码能否消除近号干扰 | [324 条独立号码](../../docs/experiments/queue-guard/README.md) | score.py、verify_baseline.py |
| 相同语音换字母，结果是否随任务变化 | [读音诊断](../../docs/experiments/pronunciation/README.md) | cross_score.py、letter_check.py |
| 增加字母识别是否值得默认开启 | [672 条餐厅组](../../docs/experiments/restaurant/README.md) | letter_check.py |
| 改完窗口和 D 的歧义后还能否复现 | [576 条新合成组](../../docs/experiments/roles/PROTOCOL.md) | score.py、delivery.py |
| 旁人念数字会不会触发 | [480 段公开朗读](../../docs/experiments/ordinary-speech/README.md) | ordinary.py verify，只复算去标识结果 |
| 一台真机处理相同录音会怎样 | [Android 对照](../../docs/experiments/android-pairs/PROTOCOL.md) | android_score.py、platforms.py |
| 换版或交换开关次序，判定是否变化 | [第二轮真机复测](../../docs/experiments/android-repeat/README.md) | phone_repeat.py、repeat_report.py |
| 某个号码是否决定了结果 | [36 个号码敏感性分析](../../docs/experiments/paired-robustness/README.md) | paired_robustness.py --verify，按音色分层、整组重抽和逐一剔除 |
| 按晚了，或一次有两个排号怎么办 | [读号窗口](../../docs/experiments/recall/README.md) | recall.py、shared_display.py、back_to_back.py |
| 能否停麦、隔离旧通知、清除回放 | [模拟器回归](../../docs/experiments/emulator/README.md) | emulator.py |
| 扬声器到麦克风之间是否还有效 | [20 次外放](../../docs/experiments/android-pairs/AIR.md) | nearfield.py verify，仅核查导出记录 |

不同清单使用不同目的、样本结构和版本。注意区分自动提醒、提醒本人核对、无提示。不要把多个版本、相同原句的衍生录音或同一输入上的多次任务判定合并成独立真人样本。

验算单独保留原规则、冻结严格规则、1f86a5f 的发出前检查和新版语境判断。两轮手机实验分别对应 9d5f64d 和 8f00cdd。检查器还会从 25 份固定解码记录重新计算输入电平对照。用以下命令可单独比较最新语境判断与 1f86a5f。

~~~powershell
python -X utf8 scripts/queue_eval/delivery.py --current --output build/current.json
~~~

## 三、从声音重新解码

此层需要另行准备素材和 Windows 原生库。请遵从各来源的使用许可。若引擎、线程、声音或模型发生变化，应保留新的清单及摘要，另列重复实验。不要覆盖仓库中固定的观察记录。

- 复制 [DEMAND](https://doi.org/10.5281/zenodo.1227121) 16 kHz 单声道第 8 通道原始 WAV。把 PCAFETER、PSTATION、PRESTO 三份原文件分别命名为 pcafe.wav、pstation.wav、presto.wav 放入 data/noise。保留原 WAV 头，脚本按字节校验。源码包不分发这三段录音、混音或含混音的实验 APK。
- benchmark-audio/clean 保存 108 条未混音原句。下列第一行在新目录生成相同的 324 个文件，并对照原清单逐条校验。只有在另行合成时才省略 --clean，届时需安装 Microsoft Yaoyao、Kangkang 及相应语音组件。餐厅组和读音组还需要 Huihui。
- 如需重复第二合成器实验，见[生成检查](../../docs/experiments/roles/PROTOCOL.md)，需要 NumPy、SciPy、VITS 预训练文件与兼容的 sherpa-onnx 运行时。相同参数重复合成的文件可能不同，不能据此要求旧文件摘要完全相同。

~~~powershell
python -X utf8 scripts/queue_eval/build_holdout.py --source data/noise --clean benchmark-audio/clean --folder data/holdout
python -X utf8 scripts/queue_eval/crossed.py --folder data/crossed
python -X utf8 scripts/queue_eval/build_restaurant.py --restaurant data/noise/presto.wav --folder data/restaurant
python -X utf8 scripts/queue_eval/build_roles.py --runtime benchmark-runtime --model data/vits-icefall-zh-aishell3 --presto data/noise/presto.wav --folder data/roles
~~~

Windows 整句识别需要 libvosk.dll 和依赖、sherpa-onnx.dll、sherpa-onnx-c-api.dll、onnxruntime.dll 放在 benchmark-runtime 下。使用工程内的 Vosk、Dolphin 模型。库与主要模型文件的 SHA-256 随 observations.json 或 unseen.json 保存。以下命令编译批处理入口及上一段的 VITS 生成入口，后者只在重新合成时需要。默认四个进程，机器内存不足时减少 --workers 并标注实验差异。

~~~powershell
$csc="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
& $csc /nologo /platform:x64 /codepage:65001 /out:benchmark-runtime\dolphin.exe /r:benchmark-runtime\sherpa-onnx.dll desktop\src\DialectSpeechEngine.cs scripts\queue_eval\DolphinBatch.cs
& $csc /nologo /platform:x64 /codepage:65001 /out:benchmark-runtime\rolespeech.exe /r:benchmark-runtime\sherpa-onnx.dll scripts\queue_eval\RoleSpeech.cs
python -X utf8 scripts/queue_eval/capture.py --runtime benchmark-runtime --corpus data/holdout --manifest data/holdout/holdout.json --output data/observations.json --workers 4
python -X utf8 scripts/queue_eval/score.py --observations data/observations.json --manifest data/holdout/holdout.json --output data/decisions.json
~~~

若已按[公开朗读筛选方法](../../docs/experiments/ordinary-speech/PROTOCOL.md)获得开发集，以下命令只在本机提取文件并测试主动读号。单句对照对公开朗读仅记录各窗口是否出现号码。使用 2 个工作进程以及新的中间目录。

~~~powershell
python -X utf8 scripts/queue_eval/ordinary.py prepare --archive data/dev_set.tar.gz --folder data/ordinary
python -X utf8 scripts/queue_eval/recall.py --runtime benchmark-runtime --holdout data/holdout --ordinary data/ordinary --cache data/recall-cache --output data/readings.json
python -X utf8 scripts/queue_eval/shared_display.py --readings data/readings.json --output data/shared.json
python -X utf8 scripts/queue_eval/back_to_back.py --runtime benchmark-runtime --clean benchmark-audio/clean --output data/two-calls.json
python -X utf8 scripts/queue_eval/recall_window.py --holdout data/holdout --ordinary data/ordinary --output data/adaptive.json
~~~

最后一行对照仓库冻结的原始解码输入摘要。它在本地把 7 秒窗口的原始 PCM 交给 Kotlin 判断应取多长，再使用相应的已冻结解码结果。没有原始音频时，verify_all.py 只复核已记录的选窗和计数。加 --kotlin 会另外重放合成样音已保存的文字识别结果。

## 四、重新跑手机

真机负责流式测试，桌面端的解码结果不会送入手机。先准备好第三节的 324 个文件。重跑完整流程还需把 113 和 56 个开发文件放在 benchmark-audio，其摘要须与两份清单匹配。只跑主测时可省略两行开发音频准备以及 development、reverse 两个阶段。以下命令只操作独立实验版。普通演示版不需要这些音频，也不需要实验参数。

~~~powershell
python -X utf8 scripts/queue_eval/android_assets.py --suite holdout --corpus data/holdout
python -X utf8 scripts/queue_eval/android_assets.py --suite legacy --corpus benchmark-audio
python -X utf8 scripts/queue_eval/android_assets.py --suite extra --corpus benchmark-audio
.\gradlew.bat -PnationalInstall=true -PexperimentAssets=true :app:assembleDebug
$apk="app/build/outputs/apk/debug/app-arm64-v8a-debug.apk"
adb -s $serial install -r $apk
python -X utf8 scripts/queue_eval/paired_phone.py --stage smoke --serial $serial --apk $apk --folder field-data/paired
python -X utf8 scripts/queue_eval/paired_phone.py --stage holdout --serial $serial --apk $apk --folder field-data/paired
python -X utf8 scripts/queue_eval/android_score.py --folder field-data/paired --output field-data/paired.json
python -X utf8 scripts/queue_eval/paired_phone.py --stage development --serial $serial --apk $apk --folder field-data/paired
python -X utf8 scripts/queue_eval/android_score.py --stage development --folder field-data/paired --output field-data/development.json
python -X utf8 scripts/queue_eval/paired_phone.py --stage reverse --serial $serial --apk $apk --folder field-data/paired
python -X utf8 scripts/queue_eval/android_score.py --stage reverse --folder field-data/paired --output field-data/reverse.json
~~~

请先把 $serial 设为获准用于测试的设备标识。ADB 不在 PATH 时为 Python 脚本补 --adb 参数。内置样本不需麦克风权限。打包音频在 app/build 下，执行 clean 后需重新准备。安装实验版前确认已有同名包及签名是否适合更新。保留每轮的独立目录与校验值，设备、版本或 APK 改变后换新目录。当前工程含后续改动，重新跑得到的是新版数据，使用上述 android_score.py 分阶段导出。不要将新的 APK 摘要替换到历史方案。

外放另需知情同意和临时授予实验版麦克风权限，收尾时撤权并核验。详见[外放流程](../../docs/experiments/android-pairs/AIR.md)。不要公开原始设备日志或参与者的可识别信息。无实测数据时可阅读方案，不能把空表或软件测试样例写成试用结论。

直接调用 `run-phone-experiments.py` 的 nearfield、quiet-wait、locked-service 时，也需要指定 `--package com.echoguard.app.experiment` 并在子命令后确认 `--consent`。只在所有相关人员已同意本次收音后确认。参数不负责授予权限。文件复测走 offline，不需要也不应临时授权。
