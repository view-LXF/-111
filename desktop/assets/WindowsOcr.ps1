$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$stream = $null
$bitmap = $null
try {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    [Windows.Storage.StorageFile,Windows.Storage,ContentType=WindowsRuntime] | Out-Null
    [Windows.Graphics.Imaging.BitmapDecoder,Windows.Graphics,ContentType=WindowsRuntime] | Out-Null
    [Windows.Graphics.Imaging.SoftwareBitmap,Windows.Graphics,ContentType=WindowsRuntime] | Out-Null
    [Windows.Media.Ocr.OcrEngine,Windows.Foundation,ContentType=WindowsRuntime] | Out-Null
    [Windows.Media.Ocr.OcrResult,Windows.Foundation,ContentType=WindowsRuntime] | Out-Null
    [Windows.Globalization.Language,Windows.Globalization,ContentType=WindowsRuntime] | Out-Null
    $script:asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetGenericArguments().Count -eq 1 -and
        $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name.StartsWith('IAsyncOperation')
    } | Select-Object -First 1
    function Await-Operation($Operation, [Type]$ResultType) {
        $task = $script:asTask.MakeGenericMethod($ResultType).Invoke($null, @($Operation))
        $task.GetAwaiter().GetResult()
    }
    $language = [Windows.Globalization.Language]::new('zh-Hans-CN')
    $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($language)
    if ($null -eq $engine) { $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages() }
    if ($null -eq $engine) { throw 'Windows 尚未安装 OCR 语言，请在系统语言设置中添加中文 OCR 功能' }

    function Invoke-SingleOcr([string]$imgPath) {
        $stream = $null
        $bitmap = $null
        try {
            if (-not [IO.File]::Exists($imgPath)) { throw '找不到票据图片' }
            $file = Await-Operation ([Windows.Storage.StorageFile]::GetFileFromPathAsync($imgPath)) ([Windows.Storage.StorageFile])
            $stream = Await-Operation ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
            $decoder = Await-Operation ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
            $transform = [Windows.Graphics.Imaging.BitmapTransform]::new()
            $scale = [Math]::Min(1.0, [Windows.Media.Ocr.OcrEngine]::MaxImageDimension / [double][Math]::Max($decoder.PixelWidth,$decoder.PixelHeight))
            $transform.ScaledWidth = [uint32][Math]::Max(1,[Math]::Floor($decoder.PixelWidth * $scale))
            $transform.ScaledHeight = [uint32][Math]::Max(1,[Math]::Floor($decoder.PixelHeight * $scale))
            $bitmap = Await-Operation ($decoder.GetSoftwareBitmapAsync(
                [Windows.Graphics.Imaging.BitmapPixelFormat]::Bgra8,
                [Windows.Graphics.Imaging.BitmapAlphaMode]::Ignore,
                $transform,
                [Windows.Graphics.Imaging.ExifOrientationMode]::RespectExifOrientation,
                [Windows.Graphics.Imaging.ColorManagementMode]::ColorManageToSRgb)) ([Windows.Graphics.Imaging.SoftwareBitmap])
            $result = Await-Operation ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult])
            $text = ($result.Lines | ForEach-Object { $_.Text }) -join [Environment]::NewLine
            return (@{ok=$true;text=$text;language=$engine.RecognizerLanguage.LanguageTag} | ConvertTo-Json -Compress)
        } catch {
            $message = $_.Exception.Message
            if ($_.Exception.InnerException) { $message = $_.Exception.InnerException.Message }
            return (@{ok=$false;error=$message} | ConvertTo-Json -Compress)
        } finally {
            if ($null -ne $bitmap) { try { $bitmap.Dispose() } catch {} }
            if ($null -ne $stream) { try { $stream.Dispose() } catch {} }
        }
    }

    if ($args.Count -gt 0 -and $args[0] -eq '--daemon') {
        [Console]::Out.WriteLine('READY')
        [Console]::Out.Flush()
        while ($null -ne ($line = [Console]::In.ReadLine())) {
            $trimmed = $line.Trim()
            if ($trimmed.Length -eq 0) { continue }
            if ($trimmed -eq '__EXIT__') { break }
            $imgPath = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($trimmed))
            $jsonLine = Invoke-SingleOcr $imgPath
            [Console]::Out.WriteLine($jsonLine)
            [Console]::Out.Flush()
        }
    } else {
        $imagePath = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String([Console]::In.ReadToEnd()))
        [Console]::Out.WriteLine((Invoke-SingleOcr $imagePath))
        [Console]::Out.Flush()
    }
} catch {
    $message = $_.Exception.Message
    if ($_.Exception.InnerException) { $message = $_.Exception.InnerException.Message }
    [Console]::Out.WriteLine((@{ok=$false;error=$message} | ConvertTo-Json -Compress))
    [Console]::Out.Flush()
}
