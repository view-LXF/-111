# 弱信号与首尾静音诊断

在看到[外放结果](../android-pairs/README.md)后，选相同的 5 条合成原声，在 Windows 上做整句识别。使用当前交付规则，字母复核关闭。仅在内存和离线 WAV 中模拟幅度变化，未再次播放和采集。这是定位问题的对照，没有房间混响、扬声器频率响应、系统自动增益或现场声音。

| 逐步改变输入 | 清晰 A38 | 带噪 A38 | A380、B38、38 三条干扰 |
|---|---|---|---|
| 原合成文件 | 自动 | 漏检 | 0 条误提示 |
| 句前加 0.9 秒静音，句后补足 7 秒 | 自动 | 漏检 | 0 条误提示 |
| 将最高 100 毫秒均方根电平调到 −38 dBFS | 自动 | 漏检 | 0 条误提示 |
| 再叠加约 −65 dBFS 的固定均匀底噪 | 人工核对 | 漏检 | 0 条误提示 |
| 保持同一份底噪，语音信号改为 −50 dBFS | 漏检 | 漏检 | 0 条误提示 |

清晰 A38 的第二和第三种输入未改变提醒等级。第四种输入的辅助识别仍保留字母近音“爱”，第五种只得到数字。内置带噪 A38 在原始条件下就未能得到完整前缀。B38、缺字母的 38 也可能只剩同一串数字。扩大到“听见 38 就当 A38”会混淆这些干扰。

这是 5 个源文件各做 5 次处理，不能算 25 条独立叫号。数字底噪与实测环境的统计性质不同，未按此表反推某次实际漏检的唯一原因。模拟没有测手机耗时，也不能确认任何现场改进。

## 复查

[处理清单](probe.json)、[八路识别观察](observations.json)及[逐条决定](score.json)都可检查。按[实验脚本](../../../scripts/queue_eval/README.md)准备 JVM 和 Windows 依赖后，运行下列命令，新建输出目录，不改动原记录。

~~~powershell
python -X utf8 scripts/queue_eval/window_probe.py build data/digital
python -X utf8 scripts/queue_eval/capture.py --runtime benchmark-runtime --workers 1 --corpus data/digital --manifest data/digital/probe.json --output data/digital/observations.json
python -X utf8 scripts/queue_eval/window_probe.py score data/digital/probe.json data/digital/observations.json data/digital/score.json
~~~

重复合成的差异已通过使用内置 WAV 避免。若只核对决定，最后一行前两个参数可以改为本目录下记录的文件。
