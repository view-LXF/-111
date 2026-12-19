# 真人对照工具离线回归

测试需要 Python 3.10 或更高版本、Node.js 20 或更高版本、可由 Node.js 加载的 `playwright-core` 和本机 Chrome。可用 `NODE_PATH` 指向已有的 `node_modules` 目录。以下 PowerShell 命令从仓库根目录运行，并为每次测试创建独立的空目录。

```powershell
$env:FIELD_KIT = Join-Path $env:TEMP ("field-kit-" + [guid]::NewGuid())
$env:FIELD_CHROME = "C:\Program Files\Google\Chrome\Application\chrome.exe"
python -B -X utf8 scripts/field/build.py --folder $env:FIELD_KIT
node --test scripts/field/tests/field.test.cjs
```

浏览器采用独立的离线上下文、无头模式和静音参数。测试在临时目录中运行 Python 评分，随后移除临时输入。生成的工具目录仍保留 144 行空白记录。测试数据只用于校验程序，不能用于报告真人试验结果。
