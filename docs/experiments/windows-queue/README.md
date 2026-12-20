# Windows 排号严格核对的收益与代价

在 [735042d](https://github.com/view-LXF/-111/commit/735042defef1af30cf1f22b0e4f100419f19e372) 上，使用同一份 Windows 程序的两种评测配置，按固定顺序各跑一次。49 个输入有 42 份不同的源 WAV。严格配置挡住了一个 D38 误核对，也少提示了三个真叫号。实际监听和内置演示使用严格排号规则。

| 第四阶段最终决定 | 兼容配置 | 严格配置 |
|---|---:|---:|
| 真叫号自动提醒 | 15 | 14 |
| 真叫号人工核对 | 12 | 10 |
| 真叫号漏报 | 6 | 9 |
| 干扰误自动 | 0 | 0 |
| 干扰误核对 | 1 | 0 |
| 干扰保持安静 | 15 | 16 |
| 进入补充复核 | 23 | 33 |
| 补充复核超过 6 秒 | 0 | 0 |

两次都使用 33 个正例和 16 个干扰。先导音已经打断用户时，即使后来撤销，也算自动提醒。两种配置在 9 个带噪正例中都只有 1 次自动和 2 次核对。

| 有变化的样本 | 监听目标 | 兼容配置 → 严格配置 |
|---|---|---|
| `diag_d12` | D12 | 自动 → 核对 |
| `ho_y_e47` | E47 | 核对 → 漏报 |
| `ho_y_h15` | H15 | 核对 → 漏报 |
| `ho_y_b205` | B205 | 核对 → 漏报 |
| `neg_ord_b38` | D38 | 误核对 → 未提示 |

最后一条合成原句读的是“比三十八号”，主识别读成“第三十八号”。两个配置的原声文件和监听目标相同，每次都重新解码。`hn_k_6048` 的主转写有一处差异，最终决定都是自动。其余 48 条主转写逐字相同。门诊称呼修正之前的 [4d4ec77](https://github.com/view-LXF/-111/commit/4d4ec77c84b1a4329224fb1afd81beeeecc5f5d5) 上也执行过一组配对，逐项最终决定与上表相同。两次使用同一批输入，不能相加当成新样本。

## 怎么解释

- 兼容配置使用当前构建中的旧式跟踪和补充判定。严格配置在第 2、3 阶段使用严格的任务跟踪，并在第 4 阶段检查方言、降噪和候选读法。两种配置的程序版本相同，不代表两个已发布版本。
- 手机[顾客与窗口对照](../counter-check/README.md)在整句转写上比较不同 Android 版本。这里是 Windows 的文件流式回放，使用独立的输入、规则和分母。
- Windows 评测先降噪再尝试方言，合用 6 秒复核预算。实际监听先考虑方言，另有队列、失效时间和限频。早期单独运行兼容配置时，受复核超时影响，33 个真叫号中有提示的次数在 25 到 27 之间。请同时报告超时。此次文件回放未测现场麦克风、蓝牙播放或用户反应时间。

## 怎样复跑

从仓库根目录在 64 位 Windows PowerShell 中执行。先按[依赖说明](../../../desktop/dependencies/README.md)还原模型、离线库和内置样音。需要本机的中文语音 Huihui Desktop、Kangkang、Yaoyao、本机中文 OCR、.NET Framework 4.x 编译器和 Python 3.10 或更高版本。使用新目录，避免混用旧运行库和结果。

~~~powershell
$out = Join-Path $PWD ("build/windows-queue-" + [guid]::NewGuid())
powershell.exe -NoProfile -File desktop/build.ps1 -OutputDirectory $out -RunTests -OcrTest -SpeechTest
if ($LASTEXITCODE -ne 0) { throw "Windows 构建或常规回放失败" }
& "$out/SpeechAblationProbe.exe" $PWD.Path "$out/speech-runtime/bin" "$out/evaluation-audio/manifest.tsv" "$out/strict-replay.json" --strict-queue
if ($LASTEXITCODE -ne 0) { throw "严格规则回放失败" }
python -X utf8 scripts/queue_eval/windows_pair.py "$out/speech-ablation-evaluation.json" "$out/strict-replay.json" --audio-dir "$out/evaluation-audio"
~~~

[配对程序](../../../scripts/queue_eval/windows_pair.py)检查配置、输入顺序、目标、源文件摘要、先导音、补充提醒、超时及分组汇总。加噪种子与顺序有关。不要对清单重新排序。不同系统音色和机器负载可能改变结果。生成的清单含本机路径，原始目录不适合放进公开仓库。
