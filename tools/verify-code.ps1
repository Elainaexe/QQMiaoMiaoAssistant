param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$SdkPath = $env:ANDROID_HOME,
    [string]$GradleHome,
    [switch]$SkipCommonCheck,
    [switch]$IncludeLint # Compatibility alias: release lint is now required for both editions.
)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$workspace = Split-Path -Parent $project
$projectName = Split-Path -Leaf $project
if (-not $JavaHome -and (Test-Path -LiteralPath 'D:/Andriod studio/jdk-21.0.2')) { $JavaHome = 'D:/Andriod studio/jdk-21.0.2' }
if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
if (-not $SdkPath -and (Test-Path -LiteralPath 'D:/githubproject/AndroidstudioSdk')) { $SdkPath = 'D:/githubproject/AndroidstudioSdk' }
if ($SdkPath) { $env:ANDROID_HOME = $SdkPath }
if (-not $GradleHome) { $GradleHome = Join-Path $workspace '.gradle-home' }
$env:GRADLE_USER_HOME = $GradleHome
$env:ANDROID_USER_HOME = Join-Path $workspace '.android-home'
Remove-Item Env:ANDROID_SDK_HOME -ErrorAction SilentlyContinue
$taskTemp = Join-Path $GradleHome 'tmp'
$null = New-Item -ItemType Directory -Path $taskTemp -Force
$env:TEMP = $taskTemp
$env:TMP = $taskTemp
$env:JAVA_TOOL_OPTIONS = '-Djava.io.tmpdir="' + $taskTemp + '"'
$output = Join-Path $project ('verification/code-checks/' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$null = New-Item -ItemType Directory -Path $output -Force
$commonChecked = $false
if (-not $SkipCommonCheck) {
    & (Join-Path $PSScriptRoot 'check-common-fixes.ps1') *> (Join-Path $output 'common-check.log')
    $commonChecked = $true
}
$lintChecked = $true
$tasks = @('testDebugUnitTest')
if ($lintChecked) { $tasks += 'lintRelease' }
$arguments = @('-p', $project, '--offline', '--no-daemon', '-Pkotlin.compiler.execution.strategy=in-process', '--console=plain')
if ($SdkPath) {
    $aapt = Join-Path $SdkPath 'build-tools/34.0.0/aapt2.exe'
    if (Test-Path -LiteralPath $aapt) { $arguments += "-Pandroid.aapt2FromMavenOverride=$aapt" }
}
$previousErrorAction = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& (Join-Path $project 'gradlew.bat') @arguments @tasks 2>&1 |
    ForEach-Object { $_.ToString() } |
    Out-File -LiteralPath (Join-Path $output 'checks.log') -Encoding utf8
$gradleExit = $LASTEXITCODE
$ErrorActionPreference = $previousErrorAction
Get-Content -LiteralPath (Join-Path $output 'checks.log') -Tail 15
if ($gradleExit -ne 0) { throw "Code checks failed; see $output" }
$reports = @(Get-ChildItem -LiteralPath (Join-Path $project 'app/build/test-results/testDebugUnitTest') -Filter 'TEST-*.xml')
$tests = 0; $failures = 0
foreach ($report in $reports) {
    $data = New-Object System.Xml.XmlDocument
    $data.Load($report.FullName)
    $tests += [int]$data.testsuite.tests
    $failures += [int]$data.testsuite.failures + [int]$data.testsuite.errors
}
if ($tests -eq 0 -or $failures -ne 0) { throw 'No passing test suite.' }
$issues = @()
$lintErrors = $null
if ($lintChecked) {
    $lint = New-Object System.Xml.XmlDocument
    $lint.Load((Join-Path $project 'app/build/reports/lint-results-release.xml'))
    $issues = @($lint.issues.issue)
    $lintErrors = @($issues | Where-Object { $_.severity -eq 'Error' -or $_.severity -eq 'Fatal' }).Count
    if ($lintErrors -ne 0) { throw 'Lint contains errors.' }
}
$runtimeIds = @('NewApi','InlinedApi','StaticFieldLeak','ExifInterface','ClickableViewAccessibility','SwitchIntDef','InternalInsetResource','DiscouragedApi','BatteryLife')
$warnings = @($issues | Where-Object { $_.severity -eq 'Warning' } | ForEach-Object {
    [ordered]@{ id=$_.id; category=if ($_.id -in $runtimeIds) { 'runtime-review' } else { 'maintenance' };
        message=$_.message; locations=@($_.location | ForEach-Object { [ordered]@{ file=$_.file; line=$_.line } }) }
})
$warnings | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $output 'lint-warnings.json') -Encoding utf8
[ordered]@{ project=$projectName; suites=$reports.Count; tests=$tests; failures=$failures; lintErrors=$lintErrors;
    lintChecked=$lintChecked; lintWarnings=$warnings.Count; commonChecked=$commonChecked; apkBuilt=$false } |
    ConvertTo-Json | Set-Content -LiteralPath (Join-Path $output 'verification.json') -Encoding utf8
Write-Output "PASS: $projectName; $tests tests; lint errors=$lintErrors; warnings=$($warnings.Count); no APK tasks. Reports: $output"
