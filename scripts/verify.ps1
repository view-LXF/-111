param(
    [string]$OutputDirectory,
    [switch]$Offline,
    [switch]$SkipAndroid,
    [switch]$SkipDesktop,
    [switch]$OcrTest,
    [switch]$SpeechTest,
    [switch]$UiCheck,
    [switch]$HardwareChecks
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $projectRoot ('artifacts/verification-' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
& python (Join-Path $PSScriptRoot 'release.py') snapshot --verification $OutputDirectory
if ($LASTEXITCODE -ne 0) { throw 'Could not record the source manifest' }
$originalJavaOptions = $env:JAVA_TOOL_OPTIONS
Push-Location $projectRoot
try {
    if (-not $SkipAndroid) {
        # Keep Java's Unix-domain socket path short inside Codex's Windows environment.
        $env:JAVA_TOOL_OPTIONS = (($originalJavaOptions + ' -Djdk.net.unixdomain.tmpdir=' + ($env:WINDIR -replace '\\','/') + '/Temp').Trim())
        $gradleArguments = @(':app:testDebugUnitTest', ':app:lintDebug', ':wear:lintWatchDebug', ':wear:lintCompanionDebug', ':app:assembleRelease', ':wear:assembleRelease', '--no-daemon', '--console=plain')
        if ($Offline) { $gradleArguments += '--offline' }
        $previousErrorAction = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $androidLines = @(& .\gradlew.bat @gradleArguments 2>&1 | ForEach-Object { $_.ToString() })
            [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'android-build.log'), $androidLines, (New-Object System.Text.UTF8Encoding($false)))
            $androidLines | Write-Output
        } finally {
            $ErrorActionPreference = $previousErrorAction
        }
        if ($LASTEXITCODE -ne 0) { throw 'Android verification failed' }
    }
    if (-not $SkipDesktop) {
        $desktopOutput = Join-Path $OutputDirectory 'desktop'
        $desktopLog = & .\desktop\build.ps1 -OutputDirectory $desktopOutput -RunTests -OcrTest:$OcrTest -SpeechTest:$SpeechTest | ForEach-Object { $_.ToString() }
        [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'desktop-tests.log'), $desktopLog, (New-Object System.Text.UTF8Encoding($false)))
        $desktopLog | Write-Output
        $ablationSrc = Join-Path $desktopOutput 'speech-ablation-evaluation.json'
        if (Test-Path -LiteralPath $ablationSrc) {
            Copy-Item -LiteralPath $ablationSrc -Destination (Join-Path $OutputDirectory 'speech-ablation-evaluation.json') -Force
        }
        $testExe = Join-Path $desktopOutput 'EchoGuard-Desktop-Tests.exe'
        if (-not $SkipAndroid) {
            $stdlibRoot = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/1.9.24'
            $stdlib = Get-ChildItem -LiteralPath $stdlibRoot -Recurse -File -Filter '*.jar' | Select-Object -First 1
            if (-not $stdlib) { throw 'Kotlin standard library not found for protocol interoperability check' }
            $classes = Join-Path $projectRoot 'app/build/tmp/kotlin-classes/debug'
            $classPath = $classes + [IO.Path]::PathSeparator + $stdlib.FullName
            $probeOutput = Join-Path $OutputDirectory 'interop'
            New-Item -ItemType Directory -Path $probeOutput -Force | Out-Null
            & javac -encoding UTF-8 -cp $classPath -d $probeOutput (Join-Path $projectRoot 'shared/tests/SyncInteropProbe.java')
            if ($LASTEXITCODE -ne 0) { throw 'Interop probe compilation failed' }
            $packetLine = $desktopLog | Where-Object { $_.StartsWith('INTEROP_PACKET=') } | Select-Object -First 1
            if (-not $packetLine) { throw 'Desktop protocol test did not emit a packet' }
            $interopLines = @(& java -cp ($probeOutput + [IO.Path]::PathSeparator + $classPath) SyncInteropProbe $packetLine.Substring(15) | ForEach-Object { $_.ToString() })
            if ($LASTEXITCODE -ne 0) { throw 'Kotlin could not decode C# packet' }
            [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'interop-kotlin.log'), $interopLines, (New-Object System.Text.UTF8Encoding($false)))
            $interopLines | Write-Output
            $javaLine = $interopLines | Where-Object { $_.StartsWith('JAVA_PACKET=') } | Select-Object -First 1
            if (-not $javaLine) { throw 'Kotlin probe did not emit a packet' }
            $csharpInteropLines = @(& $testExe $projectRoot '--decode-token' $javaLine.Substring(12) | ForEach-Object { $_.ToString() })
            if ($LASTEXITCODE -ne 0) { throw 'C# could not decode Kotlin packet' }
            [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'interop-csharp.log'), $csharpInteropLines, (New-Object System.Text.UTF8Encoding($false)))
            $csharpInteropLines | Write-Output
        }
        if ($UiCheck) {
            $uiDirectory = Join-Path $OutputDirectory ('ui-' + [Guid]::NewGuid().ToString('N').Substring(0,8))
            New-Item -ItemType Directory -Path $uiDirectory -Force | Out-Null
            $capture = Join-Path $uiDirectory 'desktop-home.png'
            $uiProcess = Start-Process -FilePath (Join-Path $desktopOutput 'EchoGuard-Desktop-v2.6.0.exe') -ArgumentList ('--auto-ui-check "' + $capture + '"') -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $uiDirectory 'stdout.log') -RedirectStandardError (Join-Path $uiDirectory 'stderr.log')
            $null = $uiProcess.Handle
            if (-not $uiProcess.WaitForExit(120000)) { $uiProcess.Kill(); throw 'Desktop UI verification timed out' }
            $uiProcess.WaitForExit()
            if ($uiProcess.ExitCode -ne 0) { throw ('Desktop UI verification failed; see ' + $uiDirectory) }
            $uiResult = Get-Content -LiteralPath (Join-Path $uiDirectory 'desktop-ui-results.json') -Raw -Encoding UTF8 | ConvertFrom-Json
            if ($uiResult.failures.Count -gt 0 -or $uiResult.passed.Count -ne 16) { throw 'Desktop UI verification did not finish all checks' }
            Write-Output ('UI checks passed: ' + $uiResult.passed.Count)
        }
        if ($HardwareChecks) {
            $compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
            $audioTest = Join-Path $desktopOutput 'AudioSessionIntegration.exe'
            & $compiler /nologo /optimize+ /target:exe /platform:x64 ('/out:' + $audioTest) (Join-Path $projectRoot 'desktop/src/SystemAudioDucker.cs') (Join-Path $projectRoot 'desktop/tests/AudioSessionIntegration.cs')
            if ($LASTEXITCODE -ne 0) { throw 'Audio integration test compilation failed' }
            $audioLines = @(& $audioTest | ForEach-Object { $_.ToString() })
            if ($LASTEXITCODE -ne 0) { throw 'Audio session restoration failed' }
            [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'audio-session.log'), $audioLines, (New-Object System.Text.UTF8Encoding($false)))
            $audioLines | Write-Output
            $micTest = Join-Path $desktopOutput 'MicrophoneLifecycleIntegration.exe'
            & $compiler /nologo /optimize+ /target:exe /platform:x64 ('/out:' + $micTest) (Join-Path $projectRoot 'desktop/src/WinMmMicCapture.cs') (Join-Path $projectRoot 'desktop/tests/MicrophoneLifecycleIntegration.cs')
            if ($LASTEXITCODE -ne 0) { throw 'Microphone lifecycle test compilation failed' }
            $micLines = @(& $micTest | ForEach-Object { $_.ToString() })
            if ($LASTEXITCODE -ne 0) { throw 'Microphone lifecycle check failed or no input device is available' }
            [IO.File]::WriteAllLines((Join-Path $OutputDirectory 'microphone.log'), $micLines, (New-Object System.Text.UTF8Encoding($false)))
            $micLines | Write-Output
        }
    }
    $receiptArguments = @('finalize', '--verification', $OutputDirectory)
    if (-not $SkipAndroid) { $receiptArguments += '--android' }
    if (-not $SkipDesktop) { $receiptArguments += '--desktop' }
    if ($OcrTest) { $receiptArguments += '--ocr' }
    if ($SpeechTest) { $receiptArguments += '--speech' }
    if ($UiCheck) { $receiptArguments += '--ui' }
    if ($HardwareChecks) { $receiptArguments += '--hardware' }
    & python (Join-Path $PSScriptRoot 'release.py') @receiptArguments
    if ($LASTEXITCODE -ne 0) { throw 'Verification receipt or APK validation failed' }
    Write-Output ('Verification complete: ' + $OutputDirectory)
} finally {
    $env:JAVA_TOOL_OPTIONS = $originalJavaOptions
    Pop-Location
}
