param(
    [string]$ArchivePath
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot

if (-not $ArchivePath) {
    $candidates = @(
        (Join-Path $repoRoot 'EchoGuard-Offline-Models-v2.6.0.zip'),
        (Join-Path (Split-Path -Parent $repoRoot) 'EchoGuard-Offline-Models-v2.6.0.zip'),
        (Join-Path (Split-Path -Parent $repoRoot) 'GitHub-Releases发行版附件\EchoGuard-Offline-Models-v2.6.0.zip')
    )
    $ArchivePath = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
}

if (-not $ArchivePath -or -not (Test-Path -LiteralPath $ArchivePath)) {
    throw "未找到离线模型压缩包 EchoGuard-Offline-Models-v2.6.0.zip。请先向项目维护者取得模型包（或待 Release 发布后下载），放到仓库根目录或通过 -ArchivePath 指定路径。"
}

Write-Host "正在解压离线模型与原生依赖：$ArchivePath -> $repoRoot"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead([IO.Path]::GetFullPath($ArchivePath))
try {
    foreach ($entry in $zip.Entries) {
        if ($entry.FullName.EndsWith('/')) { continue }
        $destPath = Join-Path $repoRoot ($entry.FullName -replace '/', '\')
        $destDir = Split-Path -Parent $destPath
        if (-not (Test-Path -LiteralPath $destDir)) {
            New-Item -ItemType Directory -Path $destDir -Force | Out-Null
        }
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destPath, $true)
    }
} finally {
    $zip.Dispose()
}

$required = @(
    'app\src\main\assets\dolphin-dialect\model.int8.onnx',
    'app\src\main\assets\dolphin-dialect\tokens.txt',
    'app\src\main\assets\vosk-model-cn\model_version.txt',
    'app\src\main\assets\vosk-model-cn\am\final.mdl',
    'app\src\main\assets\vosk-model-cn\graph\HCLr.fst',
    'app\src\main\assets\vosk-model-cn\graph\Gr.fst',
    'app\src\main\assets\vosk-model-cn\ivector\final.ie',
    'app\libs\sherpa-onnx-2.0.2.aar',
    'desktop\assets\dialect_bundle.zip',
    'desktop\assets\runtime_bundle.zip',
    'desktop\dependencies\onnxruntime.dll',
    'desktop\dependencies\sherpa-onnx.dll',
    'desktop\dependencies\sherpa-onnx-c-api.dll'
)

# desktop/build.ps1 can also extract these three files from the legacy executable.
if (-not (Test-Path -LiteralPath (Join-Path $repoRoot 'release\EchoGuard-Desktop-v2.0.1.exe') -PathType Leaf)) {
    $required += @(
        'desktop\dependencies\Microsoft.Web.WebView2.Core.dll',
        'desktop\dependencies\Microsoft.Web.WebView2.WinForms.dll',
        'desktop\dependencies\WebView2Loader.dll'
    )
}

foreach ($rel in $required) {
    $full = Join-Path $repoRoot $rel
    if (-not (Test-Path -LiteralPath $full -PathType Leaf) -or (Get-Item -LiteralPath $full).Length -eq 0) {
        throw "模型还原不完整，关键文件缺失或为空：$rel"
    }
}

Write-Host "MODELS_RESTORED_OK: 已检查 $($required.Count) 个关键文件存在且非空。请运行 .\scripts\verify.ps1 -SpeechTest 验证实际推理。"
