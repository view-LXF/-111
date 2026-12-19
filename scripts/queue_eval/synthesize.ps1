param([string]$Table)
$ErrorActionPreference="Stop"
$null=[Windows.Media.SpeechSynthesis.SpeechSynthesizer,Windows.Media.SpeechSynthesis,ContentType=WindowsRuntime]
$null=[Windows.Media.SpeechSynthesis.SpeechSynthesisStream,Windows.Media.SpeechSynthesis,ContentType=WindowsRuntime]
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetParameters().Length -eq 1 -and $_.GetGenericArguments().Length -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
$reader = $asTask.MakeGenericMethod([Windows.Media.SpeechSynthesis.SpeechSynthesisStream])
$synth=[Windows.Media.SpeechSynthesis.SpeechSynthesizer]::new()
$voices=[Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices
try {
    foreach($row in Import-Csv -LiteralPath $Table -Encoding UTF8){
        $synth.Voice=($voices | Where-Object {$_.DisplayName -eq $row.voice} | Select-Object -First 1)
        $synth.Options.SpeakingRate=[double]$row.rate
        $job=$reader.Invoke($null,@($synth.SynthesizeTextToStreamAsync($row.line)))
        $job.Wait()
        $stream = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($job.Result)
        $file = [System.IO.File]::Create((Join-Path $PWD $row.wav))
        try { $stream.CopyTo($file) } finally { $file.Dispose();$stream.Dispose();$job.Result.Dispose() }
    }
} finally {$synth.Dispose()}
