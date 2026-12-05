param(
    [string]$OutputDirectory,
    [switch]$RunTests,
    [switch]$OcrTest,
    [switch]$SpeechTest
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $projectRoot 'release' }
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
$dependencies = Join-Path $PSScriptRoot 'dependencies'
New-Item -ItemType Directory -Path $dependencies,$OutputDirectory -Force | Out-Null
$legacy = Join-Path $projectRoot 'release/EchoGuard-Desktop-v2.0.1.exe'
$names = @('Microsoft.Web.WebView2.Core.dll','Microsoft.Web.WebView2.WinForms.dll','WebView2Loader.dll')
foreach ($name in $names) {
    $target = Join-Path $dependencies $name
    if (-not (Test-Path -LiteralPath $target)) {
        if (-not (Test-Path -LiteralPath $legacy)) { throw '缺少 WebView2 依赖，请保留原有 v2.0.1 安装包或将依赖放到 desktop/dependencies' }
        $assembly = [Reflection.Assembly]::LoadFile($legacy)
        $resource = $assembly.GetManifestResourceNames() | Where-Object { $_.EndsWith($name) } | Select-Object -First 1
        if (-not $resource) { throw "旧安装包中缺少 $name" }
        $inputStream = $assembly.GetManifestResourceStream($resource)
        $outputStream = [IO.File]::Create($target)
        try { $inputStream.CopyTo($outputStream) } finally { $inputStream.Dispose(); $outputStream.Dispose() }
    }
}
$compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
if (-not (Test-Path -LiteralPath $compiler)) { throw '构建需要 .NET Framework 4.x C# 编译器' }
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Filter '*.cs' -File | ForEach-Object { $_.FullName })
$common = @('/nologo','/utf8output','/optimize+','/platform:x64',
    '/r:System.dll','/r:System.Core.dll','/r:System.Drawing.dll','/r:System.Windows.Forms.dll',
    '/r:System.Web.Extensions.dll','/r:System.IO.Compression.dll','/r:System.IO.Compression.FileSystem.dll',
    ('/r:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.Core.dll')),
    ('/r:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.WinForms.dll')),
    ('/r:' + (Join-Path $dependencies 'sherpa-onnx.dll')),
    ('/resource:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.Core.dll') + ',Microsoft.Web.WebView2.Core.dll'),
    ('/resource:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.WinForms.dll') + ',Microsoft.Web.WebView2.WinForms.dll'),
    ('/resource:' + (Join-Path $dependencies 'sherpa-onnx.dll') + ',sherpa-onnx.dll'),
    ('/resource:' + (Join-Path $dependencies 'WebView2Loader.dll') + ',WebView2Loader.dll'),
    ('/resource:' + (Join-Path $PSScriptRoot 'assets/runtime_bundle.zip') + ',runtime_bundle.zip'),
    ('/resource:' + (Join-Path $PSScriptRoot 'assets/dialect_bundle.zip') + ',dialect_bundle.zip'),
    ('/resource:' + (Join-Path $PSScriptRoot 'assets/desktop.html') + ',desktop.html'),
    ('/resource:' + (Join-Path $PSScriptRoot 'assets/WindowsOcr.ps1') + ',WindowsOcr.ps1'))
$targetExe = Join-Path $OutputDirectory 'EchoGuard-Desktop-v2.6.0.exe'
& $compiler @common '/target:winexe' ('/out:'+$targetExe) ('/win32icon:'+(Join-Path $PSScriptRoot 'assets/echoguard.ico')) @sources
if ($LASTEXITCODE -ne 0) { throw '桌面版编译失败' }
Write-Output "Built: $targetExe"
if ($RunTests) {
    foreach ($dll in @('sherpa-onnx.dll','sherpa-onnx-c-api.dll','onnxruntime.dll')) {
        $srcDll = Join-Path $dependencies $dll
        if (Test-Path -LiteralPath $srcDll) { Copy-Item -LiteralPath $srcDll -Destination (Join-Path $OutputDirectory $dll) -Force }
    }
    $testExe = Join-Path $OutputDirectory 'EchoGuard-Desktop-Tests.exe'
    $testCommon = @('/nologo','/utf8output','/optimize+','/platform:x64',
        '/r:System.dll','/r:System.Core.dll','/r:System.Drawing.dll','/r:System.Windows.Forms.dll',
        '/r:System.Web.Extensions.dll','/r:System.IO.Compression.dll','/r:System.IO.Compression.FileSystem.dll',
        ('/r:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.Core.dll')),
        ('/r:' + (Join-Path $dependencies 'Microsoft.Web.WebView2.WinForms.dll')),
        ('/r:' + (Join-Path $dependencies 'sherpa-onnx.dll')),
        ('/resource:' + (Join-Path $PSScriptRoot 'assets/WindowsOcr.ps1') + ',WindowsOcr.ps1'))
    & $compiler @testCommon '/target:exe' '/main:EchoGuardDesktop.CoreRegressionTests' ('/out:'+$testExe) @sources (Join-Path $PSScriptRoot 'tests/CoreRegressionTests.cs')
    if ($LASTEXITCODE -ne 0) { throw '桌面回归测试编译失败' }
    $testArguments = @($projectRoot)
    if ($OcrTest) { $testArguments += '--ocr' }
    if ($SpeechTest) { $testArguments += '--speech' }
    & $testExe @testArguments
    if ($LASTEXITCODE -ne 0) { throw '桌面回归测试失败' }
    $performanceExe = Join-Path $OutputDirectory 'MatchingPerformanceProbe.exe'
    & $compiler /nologo /utf8output /optimize+ /target:exe /platform:x64 ('/out:' + $performanceExe) ('/r:' + $testExe) /r:System.Web.Extensions.dll (Join-Path $PSScriptRoot 'tests/MatchingPerformanceProbe.cs')
    if ($LASTEXITCODE -ne 0) { throw '匹配性能探针编译失败' }
    & $performanceExe $projectRoot (Join-Path $OutputDirectory 'matching-performance.json')
    if ($LASTEXITCODE -ne 0) { throw '匹配性能探针失败' }
    if ($SpeechTest) {
        $ablationExe = Join-Path $OutputDirectory 'SpeechAblationProbe.exe'
        & $compiler /nologo /utf8output /optimize+ /target:exe /platform:x64 ('/out:' + $ablationExe) ('/r:' + $testExe) ('/r:' + (Join-Path $dependencies 'sherpa-onnx.dll')) /r:System.Web.Extensions.dll (Join-Path $PSScriptRoot 'tests/SpeechAblationProbe.cs')
        if ($LASTEXITCODE -ne 0) { throw '消融评测探针编译失败' }
        $evalTempDir = Join-Path $OutputDirectory 'evaluation-audio'
        New-Item -ItemType Directory -Path $evalTempDir -Force | Out-Null
        try {
            Add-Type -AssemblyName System.Speech
            Add-Type -AssemblyName System.Runtime.WindowsRuntime
            [Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType=WindowsRuntime] | Out-Null
            [Windows.Storage.Streams.DataReader, Windows.Storage.Streams, ContentType=WindowsRuntime] | Out-Null
            $asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetParameters().Count -eq 1 })[0]
            $huihui = New-Object System.Speech.Synthesis.SpeechSynthesizer
            $huihui.SelectVoice('Microsoft Huihui Desktop')
            $fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
            $oneCoreVoices = @{}
            foreach ($vn in @('Microsoft Kangkang', 'Microsoft Yaoyao')) {
                $v = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object { $_.DisplayName -eq $vn } | Select-Object -First 1
                if ($v) { $oneCoreVoices[$vn] = $v }
            }
            $synthesize = {
                param([string]$voiceName, [string]$text, [string]$outWav)
                if ($oneCoreVoices.ContainsKey($voiceName)) {
                    $oc = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::new()
                    $oc.Voice = $oneCoreVoices[$voiceName]
                    $op = $oc.SynthesizeTextToStreamAsync($text)
                    $stream = $asTask.MakeGenericMethod([Windows.Media.SpeechSynthesis.SpeechSynthesisStream]).Invoke($null, @($op)).GetAwaiter().GetResult()
                    $reader = [Windows.Storage.Streams.DataReader]::new($stream.GetInputStreamAt(0))
                    $loadOp = $reader.LoadAsync([uint32]$stream.Size)
                    $nBytes = $asTask.MakeGenericMethod([uint32]).Invoke($null, @($loadOp)).GetAwaiter().GetResult()
                    $bytes = New-Object byte[] $nBytes
                    $reader.ReadBytes($bytes)
                    [IO.File]::WriteAllBytes($outWav, $bytes)
                    $reader.Dispose(); $stream.Dispose(); $oc.Dispose()
                } else {
                    $huihui.SetOutputToWaveFile($outWav, $fmt)
                    $huihui.Speak($text)
                    $huihui.SetOutputToNull()
                }
            }
            $specs = @(
                # Dataset 1: 评审同音诊断集 (8)
                @('diag_b26','Diag8_Review','Huihui','pos_clean','B26','QUEUE_NUMBER','请比二十六号顾客到前台取餐。','999'),
                @('diag_c09','Diag8_Review','Huihui','pos_clean','C09','QUEUE_NUMBER','请西零九号顾客到前台取餐。','999'),
                @('diag_d12','Diag8_Review','Huihui','pos_clean','D12','QUEUE_NUMBER','请弟十二号顾客到前台取餐。','999'),
                @('diag_a56','Diag8_Review','Huihui','pos_clean','A56','QUEUE_NUMBER','请爱五十六号顾客到前台取餐。','999'),
                @('diag_b106','Diag8_Review','Huihui','pos_clean','B106','QUEUE_NUMBER','请比一百零六号顾客到前台取餐。','999'),
                @('diag_a208','Diag8_Review','Huihui','pos_clean','A208','QUEUE_NUMBER','请爱二百零八号顾客到前台取餐。','999'),
                @('diag_8056','Diag8_Review','Huihui','pos_clean','8056','QUEUE_NUMBER','请八零五六号顾客到前台取餐。','999'),
                @('diag_3082','Diag8_Review','Huihui','pos_clean','3082','QUEUE_NUMBER','请三零八二号顾客到前台取餐。','999'),
                # Dataset 2: Hold-out 独立保留清晰正样本 (16, 跨 Kangkang 男声与 Yaoyao 女声)
                @('ho_k_b58','Holdout_Clean','Microsoft Kangkang','pos_clean','B58','QUEUE_NUMBER','请比五十八号顾客到前台取餐。','999'),
                @('ho_k_c16','Holdout_Clean','Microsoft Kangkang','pos_clean','C16','QUEUE_NUMBER','请西十六号顾客到前台取餐。','999'),
                @('ho_k_d05','Holdout_Clean','Microsoft Kangkang','pos_clean','D05','QUEUE_NUMBER','请弟零五号顾客到前台取餐。','999'),
                @('ho_k_f29','Holdout_Clean','Microsoft Kangkang','pos_clean','F29','QUEUE_NUMBER','请艾弗二十九号顾客到前台取餐。','999'),
                @('ho_k_g104','Holdout_Clean','Microsoft Kangkang','pos_clean','G104','QUEUE_NUMBER','请吉一百零四号顾客到前台取餐。','999'),
                @('ho_k_a309','Holdout_Clean','Microsoft Kangkang','pos_clean','A309','QUEUE_NUMBER','请爱三百零九号顾客到前台取餐。','999'),
                @('ho_k_6048','Holdout_Clean','Microsoft Kangkang','pos_clean','6048','QUEUE_NUMBER','请六零四八号顾客到前台取餐。','999'),
                @('ho_k_9207','Holdout_Clean','Microsoft Kangkang','pos_clean','9207','QUEUE_NUMBER','请九二零七号顾客到前台取餐。','999'),
                @('ho_y_e47','Holdout_Clean','Microsoft Yaoyao','pos_clean','E47','QUEUE_NUMBER','请伊四十七号顾客到前台取餐。','999'),
                @('ho_y_h15','Holdout_Clean','Microsoft Yaoyao','pos_clean','H15','QUEUE_NUMBER','请艾尺十五号顾客到前台取餐。','999'),
                @('ho_y_k83','Holdout_Clean','Microsoft Yaoyao','pos_clean','K83','QUEUE_NUMBER','请凯八十三号顾客到前台取餐。','999'),
                @('ho_y_l02','Holdout_Clean','Microsoft Yaoyao','pos_clean','L02','QUEUE_NUMBER','请艾尔零二号顾客到前台取餐。','999'),
                @('ho_y_b205','Holdout_Clean','Microsoft Yaoyao','pos_clean','B205','QUEUE_NUMBER','请比二百零五号顾客到前台取餐。','999'),
                @('ho_y_c312','Holdout_Clean','Microsoft Yaoyao','pos_clean','C312','QUEUE_NUMBER','请西三百一十二号顾客到前台取餐。','999'),
                @('ho_y_5074','Holdout_Clean','Microsoft Yaoyao','pos_clean','5074','QUEUE_NUMBER','请五零七四号顾客到前台取餐。','999'),
                @('ho_y_mu5101','Holdout_Clean','Microsoft Yaoyao','pos_clean','MU5101','STATION_GATE','乘坐艾姆优五幺零幺次航班的旅客请登机。','999'),
                # Dataset 3: Hold-out +8 dB 餐厅复合噪声样本 (8 条跨声线 + 1 条内置 a38_noisy.wav)
                @('hn_k_b58','Holdout_Noisy8dB','Microsoft Kangkang','pos_noisy','B58','QUEUE_NUMBER','请比五十八号顾客到前台取餐。','8.0'),
                @('hn_k_d05','Holdout_Noisy8dB','Microsoft Kangkang','pos_noisy','D05','QUEUE_NUMBER','请弟零五号顾客到前台取餐。','8.0'),
                @('hn_k_a309','Holdout_Noisy8dB','Microsoft Kangkang','pos_noisy','A309','QUEUE_NUMBER','请爱三百零九号顾客到前台取餐。','8.0'),
                @('hn_k_6048','Holdout_Noisy8dB','Microsoft Kangkang','pos_noisy','6048','QUEUE_NUMBER','请六零四八号顾客到前台取餐。','8.0'),
                @('hn_y_e47','Holdout_Noisy8dB','Microsoft Yaoyao','pos_noisy','E47','QUEUE_NUMBER','请伊四十七号顾客到前台取餐。','8.0'),
                @('hn_y_k83','Holdout_Noisy8dB','Microsoft Yaoyao','pos_noisy','K83','QUEUE_NUMBER','请凯八十三号顾客到前台取餐。','8.0'),
                @('hn_y_b205','Holdout_Noisy8dB','Microsoft Yaoyao','pos_noisy','B205','QUEUE_NUMBER','请比二百零五号顾客到前台取餐。','8.0'),
                @('hn_y_5074','Holdout_Noisy8dB','Microsoft Yaoyao','pos_noisy','5074','QUEUE_NUMBER','请五零七四号顾客到前台取餐。','8.0'),
                @('builtin_a38_noisy','Holdout_Noisy8dB','BuiltIn','pos_noisy','A38','QUEUE_NUMBER','__CLIP__:a38_noisy.wav','999'),
                # Dataset 4: Hold-out 困难混淆号与同音日常口语陷阱负样本 (16)
                @('neg_len_b580','Holdout_Negatives','Microsoft Kangkang','neg_confusion','B58','QUEUE_NUMBER','请比五百八十号顾客到前台取餐。','999'),
                @('neg_pre_c16','Holdout_Negatives','Microsoft Kangkang','neg_confusion','C16','QUEUE_NUMBER','请比十六号顾客到前台取餐。','999'),
                @('neg_dif_d05','Holdout_Negatives','Microsoft Yaoyao','neg_confusion','D05','QUEUE_NUMBER','请弟五十号顾客到前台取餐。','999'),
                @('neg_pre_f29','Holdout_Negatives','Microsoft Yaoyao','neg_confusion','F29','QUEUE_NUMBER','请爱二十九号顾客到前台取餐。','999'),
                @('neg_ord_b38','Holdout_Negatives','Huihui','neg_confusion','D38','QUEUE_NUMBER','请比三十八号顾客到前台取餐。','999'),
                @('neg_builtin_a30','Holdout_Negatives','BuiltIn','neg_confusion','A38','QUEUE_NUMBER','__CLIP__:a30_fuzzy.wav','999'),
                @('neg_builtin_b24','Holdout_Negatives','BuiltIn','neg_confusion','A38','QUEUE_NUMBER','__CLIP__:b24_noisy.wav','999'),
                @('neg_builtin_b25','Holdout_Negatives','BuiltIn','neg_confusion','A38','QUEUE_NUMBER','__CLIP__:b25_noisy.wav','999'),
                @('neg_win_2','Holdout_Negatives','Microsoft Kangkang','neg_confusion','2','QUEUE_NUMBER','请比五十八号顾客到二号窗口取餐。','999'),
                @('neg_win_8','Holdout_Negatives','Microsoft Yaoyao','neg_confusion','8','QUEUE_NUMBER','请一位顾客一会儿到八号餐台。','999'),
                @('neg_trap_80','Holdout_Negatives','Microsoft Kangkang','neg_everyday','80','QUEUE_NUMBER','请把零钱和雨伞收好。','999'),
                @('neg_trap_85','Holdout_Negatives','Microsoft Yaoyao','neg_everyday','85','QUEUE_NUMBER','请把五个餐盘端走。','999'),
                @('neg_trap_12a','Holdout_Negatives','Microsoft Kangkang','neg_everyday','12','QUEUE_NUMBER','我们走吧十二点吃饭。','999'),
                @('neg_trap_d12','Holdout_Negatives','Microsoft Yaoyao','neg_everyday','D12','QUEUE_NUMBER','我的十二个同学到了。','999'),
                @('neg_trap_c09','Holdout_Negatives','Microsoft Kangkang','neg_everyday','C09','QUEUE_NUMBER','欢迎来到西陵峡风景区。','999'),
                @('neg_trap_b26','Holdout_Negatives','Microsoft Yaoyao','neg_everyday','B26','QUEUE_NUMBER','他必二十六岁才毕业。','999')
            )
            $manifestLines = New-Object System.Collections.Generic.List[string]
            foreach ($sp in $specs) {
                $id,$ds,$voice,$kind,$target,$cat,$text,$snr = $sp
                if ($text.StartsWith('__CLIP__:')) {
                    $sourceClip = Join-Path $projectRoot ('app/src/main/assets/demo_clips/' + $text.Substring(9))
                    $wav = Join-Path $evalTempDir ($id + '.wav')
                    Copy-Item -LiteralPath $sourceClip -Destination $wav
                } else {
                    $wav = Join-Path $evalTempDir ($id + '.wav')
                    & $synthesize $voice $text $wav
                }
                $manifestLines.Add(($id,$ds,$voice,$kind,$target,$cat,$wav,$snr) -join "`t")
            }
            $huihui.Dispose()
            $manifestPath = Join-Path $evalTempDir 'manifest.tsv'
            [IO.File]::WriteAllLines($manifestPath, $manifestLines, (New-Object System.Text.UTF8Encoding($false)))
            $runtimeBin = Join-Path $OutputDirectory 'speech-runtime/bin'
            $ablationJson = Join-Path $OutputDirectory 'speech-ablation-evaluation.json'
            & $ablationExe $projectRoot $runtimeBin $manifestPath $ablationJson
            if ($LASTEXITCODE -ne 0) { throw '消融评测探针失败' }
        } finally {
            # Preserve generated evaluation audio and its manifest for exact replay.
            Write-Output ('Evaluation audio retained: ' + $evalTempDir)
        }
    }
}
