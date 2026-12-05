param([string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
if (-not $OutputDirectory) { $OutputDirectory = Join-Path (Split-Path -Parent $PSScriptRoot) 'app/src/main/assets/demo_clips' }
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
Add-Type -AssemblyName System.Speech
$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
try {
    $synth.SelectVoice('Microsoft Huihui Desktop')
    $synth.Rate = 0
    $synth.Volume = 100
    $format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
    $controls = [ordered]@{
        'control_a38.wav' = '请爱三十八号顾客到前台取餐。'
        'control_a380.wav' = '请爱三百八十号顾客到前台取餐。'
        'control_b38.wav' = '请比三十八号顾客到前台取餐。'
        'control_38.wav' = '请三十八号顾客到前台取餐。'
    }
    foreach ($name in $controls.Keys) {
        $synth.SetOutputToWaveFile((Join-Path $OutputDirectory $name), $format)
        $synth.Speak($controls[$name])
        $synth.SetOutputToNull()
        Write-Output ('Generated TTS control: ' + $name)
    }
} finally { $synth.Dispose() }
