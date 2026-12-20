# 顾客叫号还是窗口指引

等 B53 时，“请前往 B53 号取件窗口领取包裹”说的是地点。原版把这段合成语音自动报给了顾客，本版未提示。可在第三组中查找 `v2_53_desk_B`，对照[原句](challenge/manifest.json)、[转写](challenge/observations.json)、[原版决定](challenge/bd7644a.json)和[本版决定](challenge/current.json)。

**本轮最明确的变化是减少窗口误提示。** 第三组 120 个干扰中，误提示从 20 个降到 0 个。54 个真叫号中，有提示的从 18 个增至 24 个。新增的 6 个全是“轮到”开头的纯数字叫号，全部需要人工核对。带字母的 48 个真叫号仍只提示 18 个，自动提醒仍只有 2 个。结果只适用于本次合成语音和整句判定。

## 第三组结果

在[固定方案](https://github.com/view-LXF/-111/blob/396107721b87aa15952dfd120c915cc02b5bbc53/docs/experiments/counter-check/PROTOCOL.md)后合成并解码。原版是 [bd7644a](https://github.com/view-LXF/-111/commit/bd7644a6c6cd7ba2d6b95d490f0457b10a89e746)，本版的 Android 叫号规则是 [5e4f0c5](https://github.com/view-LXF/-111/commit/5e4f0c5121dc9a3067f7b035921a45fae63d4270)。两版均开启严格核对，关闭额外字母复核。此组没有用于调整本轮 Android 叫号规则。

| 真叫号 | 配对数 | 原版自动 / 核对 / 漏报 | 本版自动 / 核对 / 漏报 |
|---|---:|---:|---:|
| 字母号顾客前往柜台取件 | 24 | 2 / 8 / 14 | 2 / 8 / 14 |
| 字母号去窗口办理 | 24 | 0 / 8 / 16 | 0 / 8 / 16 |
| 轮到数字号顾客 | 6 | 0 / 0 / 6 | 0 / 6 / 0 |
| 合计 | 54 | 2 / 16 / 36 | 2 / 22 / 30 |

| 干扰 | 配对数 | 原版误自动 / 误核对 / 未提示 | 本版误自动 / 误核对 / 未提示 |
|---|---:|---:|---:|
| 号码标识取件窗口 | 24 | 1 / 8 / 15 | 0 / 0 / 24 |
| 号码标识自助取号窗口 | 24 | 0 / 11 / 13 | 0 / 0 / 24 |
| 同尾号换字母 | 24 | 0 / 0 / 24 | 0 / 0 / 24 |
| 只有数字，监听字母号 | 24 | 0 / 0 / 24 | 0 / 0 / 24 |
| 用“第”代替字母 | 24 | 0 / 0 / 24 | 0 / 0 / 24 |
| 合计 | 120 | 1 / 19 / 100 | 0 / 0 / 120 |

**字母仍是瓶颈。** 分别按 A、B、D、H 计算，两个版本有提示的数量都是 1/12、9/12、6/12、2/12。`v3_482_A` 和 `v3_482_H` 的主识别结果彼此相同，降噪结果也彼此相同。两路都没有提供能区分 A 和 H 的可靠前缀，不宜根据监听目标猜测。

直接输入完整原句时，原版有 24 次自动、24 次核对、6 次漏报，干扰中出现 24 次误自动和 24 次误核对。本版 54 个正例都自动命中，120 个干扰都未提示。原句只有 38 种，和目标组合后有 58 种。为便于逐行核对，表格仍按三个音色展开到 174 行。文字结果只能说明这些句子在完整输入时的表现。

## 参与调试的前两组

[首轮](initial)使用 32、71、274、615 和两个音色，共 44 句、88 份语音、168 个目标配对。[补充组](followup)使用 79、356 和三个音色，共 30 句、90 份语音、150 个配对。下表使用各组内完全相同的转写。中间两列版本分别对应[首次角色区分](https://github.com/view-LXF/-111/commit/ac2159eefa5bd16f0124313eb78a09cb61c6e1b7)和[窗口名称与序数检查](https://github.com/view-LXF/-111/commit/93c68c91385d7925e3253ab90faa63b38ea9fa6c)。

| 组别 | 真叫号与干扰 | bd7644a | ac2159e | 93c68c9 | 本版 |
|---|---|---:|---:|---:|---:|
| 首轮 | 真叫号 40 个，自动 / 核对 / 漏报 | 4 / 9 / 27 | 8 / 12 / 20 | 8 / 10 / 22 | 8 / 10 / 22 |
| 首轮 | 干扰 128 个，误自动 / 误核对 / 未提示 | 0 / 18 / 110 | 0 / 9 / 119 | 0 / 2 / 126 | 0 / 0 / 128 |
| 补充 | 真叫号 30 个，自动 / 核对 / 漏报 | 2 / 7 / 21 | 6 / 9 / 15 | 6 / 9 / 15 | 6 / 9 / 15 |
| 补充 | 干扰 120 个，误自动 / 误核对 / 未提示 | 0 / 25 / 95 | 0 / 21 / 99 | 0 / 4 / 116 | 0 / 0 / 120 |

收紧规则也会漏掉真正的顾客。首轮 `v1_274_D` 与 `v1_274_ordinal`、对应的 v2 两条在监听 D274 时，主路均读为“请第二期四号顾客聚餐”，固定词表均读为“请弟二七四号顾客聚餐”。ac2159e 对四条都要求核对。本版挡住了两条序数干扰，也失去两次 D274 的核对。

## 怎样核对

- 三组共 292 份哈希不同的合成语音，对应 492 个“语音与监听目标”配对。第三组为 53、482 两种尾号和三个音色，产生 114 份语音。相同文件更换目标时复用同一份转写。三组共用模型，句式和音色也会重复。
- Windows 用本地语音合成器按正常语速生成清晰朗读。首轮使用 Yaoyao、Kangkang，其余两组加入 Huihui。Vosk、Dolphin 和固定词表在分配监听目标前完成解码，使用两个工作进程。归档包含合成脚本、文件摘要、模型摘要、转写和逐项判定。没有上传 WAV、模型或参与者资料。
- `audio` 把冻结转写交给 Android Kotlin 整句判定，`text` 只传入脚本文字。每行的 `result` 是自动、核对或未提示，`path` 是判定路径，`retried` 表示是否尝试慢读。核对也算提示，辅助路径不能自动提醒。这里只比较判定，未测真实收音、流式切分、先导音、时延或硬件。
- 从工程根目录执行以下命令。Python 3.10 及以上即可检查归档和生成页面。打开 `build/mobile/叫号对照.html`，可切换组别和输入，按目标号、句式、判定、音色筛查。CSV 包含筛选后的全部页。上方图表始终保留全组分母。

~~~powershell
python -X utf8 scripts/queue_eval/counter_check.py --challenge --verify
python -X utf8 scripts/queue_eval/counter_report.py --folder build/mobile
~~~

在[复核说明](../../../scripts/queue_eval/README.md)中准备好 Android 编译环境后，可以对三组转写重新跑当前 Kotlin 规则。历史版只核对归档摘要。要重新计算某个历史版，可另向 `counter_check.py` 传 `--classes` 并指定该版已编译的 `kotlin-classes` 目录，其中应有 `debug` 和 `debugUnitTest`。用 `--output` 指向归档之外的新文件。

~~~powershell
.\gradlew.bat -PnationalInstall=true :app:compileDebugUnitTestKotlin
python -X utf8 scripts/queue_eval/verify_all.py --kotlin
~~~

如需从声音重新生成，请先按复核说明备好 Windows 系统音色、工程内两种模型和 `benchmark-runtime` 下的离线依赖及 `dolphin.exe`。下面的目标目录必须尚不存在。省略 `--challenge` 生成首轮，改用 `--followup` 生成补充组，每组使用独立目录。系统音色或运行库变化可能改变波形和转写。新实验保存在独立目录，比较前先核对摘要。

~~~powershell
python -X utf8 scripts/queue_eval/counter_check.py --challenge --synthesize --folder data/counter-new
python -X utf8 scripts/queue_eval/capture.py --manifest data/counter-new/manifest.json --corpus data/counter-new --runtime benchmark-runtime --workers 2 --output data/counter-new/observations.json
python -X utf8 scripts/queue_eval/counter_check.py --challenge --folder data/counter-new --output data/counter-new/current.json
~~~

下一步可用[单人 16 句短表](../../../scripts/field/LETTERS.md)检查真实读法。短表在同一部手机、同一版本上关闭和开启严格核对，与本页的跨版本比较分开计分。
