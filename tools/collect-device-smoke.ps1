param(
    [ValidateSet('com.miaomiao.assistant', 'com.miaomiao.assistant.basic')]
    [string]$Package = 'com.miaomiao.assistant.basic',
    [string]$Serial,
    [string]$Adb = 'D:\githubproject\AndroidstudioSdk\platform-tools\adb.exe',
    [string]$OutputDirectory
)
$ErrorActionPreference = 'Stop'
if (-not $OutputDirectory) {
    $project = Split-Path -Parent $PSScriptRoot
    $OutputDirectory = Join-Path $project ("verification/device-smoke-" + (Get-Date -Format yyyyMMdd-HHmmss))
}
$devices = @(& $Adb devices -l)
if ($LASTEXITCODE -ne 0) { throw 'ADB device discovery failed.' }
$ready = @($devices | Where-Object { $_ -match '^\S+\s+device(?:\s|$)' })
if ($Serial) {
    if (-not ($ready | Where-Object { ($_ -split '\s+')[0] -eq $Serial })) { throw 'Selected device is not ready.' }
} elseif ($ready.Count -eq 1) {
    $Serial = ($ready[0] -split '\s+')[0]
} else { throw 'Connect exactly one authorized device, or specify -Serial.' }
$null = New-Item -ItemType Directory -Path $OutputDirectory -Force
$info = @(& $Adb -s $Serial shell dumpsys package $Package)
if ($LASTEXITCODE -ne 0 -or -not ($info | Where-Object { $_ -match 'versionName=' })) { throw 'App is not installed or package metadata is unavailable.' }
$info | Where-Object { $_ -match 'versionName=|versionCode=|firstInstallTime=|lastUpdateTime=' } |
    Set-Content -LiteralPath (Join-Path $OutputDirectory 'installed-version.txt') -Encoding utf8
$lines = @(& $Adb -s $Serial shell run-as $Package cat files/miaomiao.log)
if ($LASTEXITCODE -ne 0) { throw 'Cannot read the app diagnostic log; export it from the app instead.' }
# Keep diagnostic counts only, without writing nicknames or message bodies.
$summary = [ordered]@{
    Package=$Package
    CapturedAt=(Get-Date -Format o)
    Lines=$lines.Count
    ReplyClicks=@($lines | Select-String '自动回复已点击发送').Count
    RequestSummaries=@($lines | Select-String 'AI 请求汇总').Count
    DraftContinuation=@($lines | Select-String 'AI 续接').Count
    DraftDiscards=@($lines | Select-String 'AI 草稿清理').Count
    UnreadableRetries=@($lines | Select-String 'INCOMING_UNREADABLE|PREVIOUS_REPLY_UNREADABLE|毫秒后重').Count
    BudgetBlocks=@($lines | Select-String '预算不足|预算已用完').Count
    Recovery=@($lines | Select-String '后台恢复').Count
    Evidence='Counts indicate observed paths only; absence does not prove success, and no messages were sent by this script.'
}
$summary | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $OutputDirectory 'observations.json') -Encoding utf8
Write-Output "Collected installed version and diagnostic counts: $OutputDirectory"
