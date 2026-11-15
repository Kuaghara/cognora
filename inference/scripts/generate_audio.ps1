Add-Type -AssemblyName System.Speech

$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$out = Join-Path $root "inference\samples\recite_zh.wav"
$encoded = "55+l6Ze05piv5LiA5qy+6Z2i5ZCR6ICD56CU5ZKM6Iux6K+t5Zub5YWt57qn55qE5a2m5Lmg5bqU55So44CC55So5oi35Y+v5Lul6YCa6L+H5a2m5Lmg56m66Ze05Yi25a6a6K6h5YiS77yM5a6M5oiQ5ouN54Wn5Yik6aKY5ZKM6IOM6K+15qOA5p+l77yM5YaN5oqK6ZSZ6aKY5rKJ5reA5LiL5p2l44CC"
$text = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
$synth.SelectVoice("Microsoft Huihui Desktop")
$format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
$synth.SetOutputToWaveFile($out, $format)
$synth.Speak($text)
$synth.Dispose()
Write-Output $out
