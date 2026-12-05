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
    'app\src\main\assets\vosk-model-cn\am\final.mdl',
    'app\libs\sherpa-onnx-2.0.2.aar',
    'desktop\assets\dialect_bundle.zip',
    'desktop\assets\runtime_bundle.zip',
    'desktop\dependencies\onnxruntime.dll'
)

foreach ($rel in $required) {
    $full = Join-Path $repoRoot $rel
    if (-not (Test-Path -LiteralPath $full)) {
        throw "模型还原不完整，缺少关键文件：$rel"
    }
}

Write-Host "MODELS_RESTORED_OK: 全部 6 项离线模型与原生依赖已就绪，现在可以执行 .\scripts\verify.ps1 进行构建与验证。"
