# Sözleri Windows'un Türkçe sesiyle (Microsoft Tolga) WAV dosyalarına kaydeder.
# Kullanım: powershell -File tools\make_quotes.ps1 <çıktı klasörü>
param([string]$OutDir)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.DataReader, Windows.Storage.Streams, ContentType = WindowsRuntime]
$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
function Wait-Op($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); $task.Wait(); $task.Result }

$s = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer
$s.Voice = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object { $_.Language -like 'tr*' } | Select-Object -First 1

# Virgül ve noktalı virgüllerde kısa dramatik duraklar
$quotes = @(
    'Gece gökte doğar ay, <break time="350ms"/> yükselip batmak için.',
    'Rüzgâr susar, <break time="250ms"/> nefes durur; <break time="400ms"/> yalnızca kalp konuşur.',
    'Sabır, <break time="300ms"/> merminin en uzun yoludur.',
    'Bir nefes. <break time="350ms"/> Bir an. <break time="350ms"/> Bir karar.',
    'Karanlık ne kadar uzunsa, <break time="350ms"/> şafak o kadar yakındır.',
    'Zaman durur; <break time="400ms"/> geriye yalnızca nişan kalır.',
    'Sessizlik, <break time="350ms"/> en keskin sözdür.',
    'Şair neden gam çeker, <break time="350ms"/> şiir yaratmak için.',
    'Açılır tatlı güller, <break time="350ms"/> arılar tatmak için.',
    'Göğse çiçek takılır, <break time="350ms"/> solunca atmak için.',
    'Gerilir zorlu bir yay, <break time="350ms"/> oku fırlatmak için.',
    'Kahramanlar can verir, <break time="350ms"/> yurdu yaşatmak için.',
    'Dağda niçin bağırılır, <break time="350ms"/> feleğe çatmak için.',
    'İnsan büyür beşikte, <break time="350ms"/> mezarda yatmak için.'
)
New-Item -ItemType Directory -Force $OutDir | Out-Null
for ($i = 0; $i -lt $quotes.Count; $i++) {
    $ssml = '<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" xml:lang="tr-TR">' +
    '<prosody rate="-18%" pitch="-12%">' + $quotes[$i] + '</prosody></speak>'
    $st = Wait-Op ($s.SynthesizeSsmlToStreamAsync($ssml)) ([Windows.Media.SpeechSynthesis.SpeechSynthesisStream])
    $r = New-Object Windows.Storage.Streams.DataReader($st.GetInputStreamAt(0))
    $n = Wait-Op ($r.LoadAsync([uint32]$st.Size)) ([uint32])
    $b = New-Object byte[] $n
    $r.ReadBytes($b)
    [IO.File]::WriteAllBytes((Join-Path $OutDir "soz_$i.wav"), $b)
    "soz_$i $n bayt"
}
