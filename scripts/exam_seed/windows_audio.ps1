# Offline audio worker. Each stdin line is a UTF-8 JSON request.
$ErrorActionPreference = 'Stop'
[Console]::InputEncoding = [Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

Add-Type -AssemblyName System.Speech
Add-Type -AssemblyName System.Runtime.WindowsRuntime

$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType=WindowsRuntime]
$null = [Windows.Media.Transcoding.MediaTranscoder, Windows.Media.Transcoding, ContentType=WindowsRuntime]
$null = [Windows.Media.Transcoding.PrepareTranscodeResult, Windows.Media.Transcoding, ContentType=WindowsRuntime]
$null = [Windows.Media.MediaProperties.MediaEncodingProfile, Windows.Media.MediaProperties, ContentType=WindowsRuntime]
$null = [Windows.Media.MediaProperties.AudioEncodingQuality, Windows.Media.MediaProperties, ContentType=WindowsRuntime]

$methods = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1
}
$asOperation = $methods | Where-Object {
    $_.IsGenericMethodDefinition -and $_.GetGenericArguments().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name.StartsWith('IAsyncOperation')
}
$asProgressAction = $methods | Where-Object {
    $_.IsGenericMethodDefinition -and $_.GetGenericArguments().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name.StartsWith('IAsyncActionWithProgress')
}

function Await-Operation($operation, [type] $resultType) {
    $task = $asOperation.MakeGenericMethod($resultType).Invoke($null, @($operation))
    $task.GetAwaiter().GetResult()
}

$profile = [Windows.Media.MediaProperties.MediaEncodingProfile]::CreateMp3(
    [Windows.Media.MediaProperties.AudioEncodingQuality]::Medium)
$profile.Audio.Bitrate = 80000
$profile.Audio.ChannelCount = 1
$profile.Audio.SampleRate = 44100
$transcoder = [Windows.Media.Transcoding.MediaTranscoder]::new()
$transcoder.AlwaysReencode = $true
$speech = [System.Speech.Synthesis.SpeechSynthesizer]::new()
$format = [System.Speech.AudioFormat.SpeechAudioFormatInfo]::new(
    22050, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,
    [System.Speech.AudioFormat.AudioChannel]::Mono)
$voices = $speech.GetInstalledVoices() | Where-Object Enabled | ForEach-Object { $_.VoiceInfo.Name }
$roles = @{
    M1 = @('Microsoft David Desktop', '-2st', '94%')
    M2 = @('Microsoft David Desktop', '+2st', '103%')
    W1 = @('Microsoft Zira Desktop', '-1st', '97%')
    W2 = @('Microsoft Zira Desktop', '+2st', '105%')
}

try {
    while ($null -ne ($requestLine = [Console]::ReadLine())) {
        try {
            $request = ConvertFrom-Json -InputObject $requestLine
            $response = switch ($request.action) {
                'info' {
                    foreach ($name in ($roles.Values | ForEach-Object { $_[0] } | Sort-Object -Unique)) {
                        if ($name -notin $voices) { throw "Voice unavailable: $name" }
                    }
                    @{windowsBuild = [Environment]::OSVersion.Version.ToString(); voices = @($voices)}
                }
                'synthesize' {
                    $ssml = [Text.StringBuilder]::new()
                    [void]$ssml.Append('<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" xml:lang="en-US"><break time="250ms"/>')
                    foreach ($segment in $request.segments) {
                        $role = $roles[[string]$segment.speaker]
                        $escaped = [Security.SecurityElement]::Escape($segment.text)
                        [void]$ssml.Append(('<voice name="{0}"><prosody pitch="{1}" rate="{2}">{3}</prosody></voice><break time="{4}ms"/>' -f
                            $role[0], $role[1], $role[2], $escaped, [int]$segment.pause))
                    }
                    [void]$ssml.Append('</speak>')
                    $speech.SetOutputToWaveFile([string]$request.wav, $format)
                    try { $speech.SpeakSsml($ssml.ToString()) }
                    finally { $speech.SetOutputToNull() }
                    @{ok = $true}
                }
                'encode' {
                    $source = Await-Operation ([Windows.Storage.StorageFile]::GetFileFromPathAsync([string]$request.wav)) ([Windows.Storage.StorageFile])
                    $dest = Await-Operation ([Windows.Storage.StorageFile]::GetFileFromPathAsync([string]$request.mp3)) ([Windows.Storage.StorageFile])
                    $prepared = Await-Operation ($transcoder.PrepareFileTranscodeAsync($source, $dest, $profile)) ([Windows.Media.Transcoding.PrepareTranscodeResult])
                    if (!$prepared.CanTranscode) { throw "Windows MP3 encoder unavailable: $($prepared.FailureReason)" }
                    $task = $asProgressAction.MakeGenericMethod([double]).Invoke($null, @($prepared.TranscodeAsync()))
                    [void]$task.GetAwaiter().GetResult()
                    @{ok = $true}
                }
                default { throw 'Unknown audio operation' }
            }
            [Console]::WriteLine((ConvertTo-Json -InputObject $response -Compress))
        } catch {
            [Console]::WriteLine((ConvertTo-Json -InputObject @{error = $_.Exception.Message} -Compress))
        }
    }
} finally {
    $speech.Dispose()
}
