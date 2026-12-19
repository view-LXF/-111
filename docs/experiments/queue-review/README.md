# 听界叫号复核实验

目标是让戴耳机的用户少漏掉取餐叫号，同时把打断音乐的决定留给可靠的主路径。打开「设置 → 打开音频实验室 → 运行两段合成样音」，手机会对内置的 F36 和近似号录音重新解码，显示原始转写、两次读号、结论和耗时。这里单独运行复核步骤，无需真实叫号，不写入提醒。现场步骤见[答辩与实测](答辩与实测.md)。

## 决策路径

1. 启用「语句结束后降噪复核」时，沿用已有的句尾复核队列。常规降噪识别和候选一致性均未匹配，主转写还有叫号线索，才考虑新方法。
2. 使用同一套固定词表解码原声。词表仅含通用叫号短语、数字、字母读音与未知词标记，不写入任务号码。遇到多段转写、未知前缀、尾部残缺、多个号或不合语法的数字即退出。仅支持有效的排号任务，格式为可选单字母加 2 至 5 位数字。
3. 原声读出的号码能对应活跃任务时，再读降噪版。两次都读全且号码完全相同，主转写没有相冲突的明确编号或场景线索，且用户阈值允许，才提示人工核对。限定分数上限为 0.78，且低于用户的自动提醒阈值。保留原始转写供核对。
4. 两次读号共享同一个 Vosk 模型，可能同时出错。这一路不发自动提醒。若横向比较模型，必须另设模型对照组。

## 实验一　113 条历史录音的补充回放

沿用 [历史 iQOO 13 数据](../2026-12-12/phone-offline-113.json)的主转写和最终决定。对同一批合成 WAV 校验 SHA-256，在 Windows 上用 Vosk 和项目内 Kotlin 代码读取完整录音。只把原判未触发且新方法接受的样本计作新增核对。历史决定被冻结，无法反映新版对已有提示的影响。

| 正样本 | 样本数 | 原有提示 | 新增核对 | 合计提示 | 仍漏检 |
|---|---:|---:|---:|---:|---:|
| 清晰 | 40 | 37 | 3 | 40 | 0 |
| 弱音 | 12 | 8 | 3 | 11 | 1 |
| 带噪 | 25 | 11 | 9 | 20 | 5 |
| 合计 | 77 | 56 | 15 | 71 | 6 |

历史自动提醒 33 条，人工核对 23 条，模拟叠加后为 33 和 38 条。正样本提示覆盖从 56/77（72.7%）到 71/77（92.2%）。36 条负样本原有 5 条误核对、0 次误自动，补充步骤未增加误核对。该比例仅描述这批开发样本，既不能当作总体准确率，也不能外推为食堂现场效果。

对原先漏掉的 21 条正样本，固定词表原声单独匹配 17 条，要求降噪版也一致仍有 17 条，加上主转写检查后剩 15 条。这批样本没有证明第二次解码能减少误报。后续要对照单路和双路，量化额外耗时与收益。

## 实验二　56 条新增合成压力测试

使用 Microsoft Huihui Desktop 单一合成音色。12 个新目标分别配真叫号与干扰号，另有 4 句日常用语。每句各生成清晰版和 8 dB 合成有色噪声版。两版共享语音，不能当作独立说话人。数据已用于分析错误和调整规则，仍属于开发测试。

电脑端基线为全词表整句识别加当前号码匹配器，包含近似匹配。仅在文本未命中时统计新增复核。未经过手机流式服务。两组实验的基线和样本条件不同，请勿合并计算。

| 分组 | 样本数 | 文本命中 | 额外核对 | 合计 |
|---|---:|---:|---:|---:|
| 清晰正样本 | 12 | 9 | 2 | 11 |
| 带噪正样本 | 12 | 2 | 0 | 2 |
| 清晰负样本 | 16 | 2 | 0 | 2 |
| 带噪负样本 | 16 | 0 | 0 | 0 |

- 对照同一批转写，修复前有 4/32 个负样本文本误命中。修复后排除了窗口号误写为“好窗口”和温度单位丢失的两条，剩 D27 与 D29、4072 与 4073 两组一位差异的近似命中。这些文本命中并不等于自动打断。
- 12 条带噪正样本仍漏 10 条。例如 new_10_noise8 的降噪版读到 K96，原声未读全。该条保留为漏检。接下来优先检查远场收音、噪声类型和声学模型，再评估是否调整阈值。
- 两组均未实测新版手机端延迟、耗电、录音切分、限流和用户体验。hostMs 仅记录电脑端附加处理，包含进程通信和解码。试听页展示两路读数供分析，手机在原有路径已命中或原声不可能符合任务时会跳过额外处理。

## 复现

源码整包附带 benchmark-audio 目录中的 169 条冻结 WAV 与补充清单，以及 benchmark-runtime 中的 Windows x64 Vosk 运行库。单独 Git 补丁仅含演示用的两条 WAV，另需还原模型和测试资源。Python 3.10 或更高版本，JDK 17，Android SDK 35。命令在源码根目录执行，先配置 SDK 路径和 JAVA_HOME。

仅检查仓库结果的一致性及各阶段计数可运行第一行。其余命令另存复现实验，保留仓库原始结果。

~~~powershell
python -X utf8 scripts/report-review.py
.\gradlew.bat -PcompetitionInstall=true :app:compileDebugUnitTestKotlin
python -X utf8 scripts/replay-review.py --corpus benchmark-audio --runtime benchmark-runtime --out build/recheck/replay.json
python -X utf8 scripts/replay-review.py --corpus benchmark-audio --runtime benchmark-runtime --extra --out build/recheck/extra-replay.json
python -X utf8 scripts/report-review.py --results build/recheck --corpus benchmark-audio --html build/recheck/listening.html
~~~

试听原报告可省去解码步骤，运行下方命令。原始音频按字节校验，JSON 清单按统一 LF 换行校验。不同版本语音合成器可能产生不同字节，复现时请使用冻结 WAV。若需要检查合成方式，见 [生成器](../../../scripts/make-review-trials.py)。

~~~powershell
python -X utf8 scripts/report-review.py --corpus benchmark-audio --html listening.html
~~~

逐条结果见 [历史样本](replay.json) 和 [新增样本](extra-replay.json)。核心代码见 [QueueCallReview](../../../app/src/main/java/com/echoguard/app/core/domain/QueueCallReview.kt) 和 [NoiseReviewPipeline](../../../app/src/main/java/com/echoguard/app/core/domain/NoiseReviewPipeline.kt)。
