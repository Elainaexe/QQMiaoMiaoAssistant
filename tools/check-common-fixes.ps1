param([string]$WorkspacePath = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)))
$ErrorActionPreference = 'Stop'
$sourceRoot = Join-Path $WorkspacePath 'QQMiaomiaoAssistant'
$copyRoot = Join-Path $WorkspacePath 'QQMiaomiaoAssistant-Basic'
$prefix = 'app/src/main/java/com/miaomiao/assistant'
$testPrefix = 'app/src/test/java/com/miaomiao/assistant'
function Read-Normalized([string]$FilePath) {
    return [IO.File]::ReadAllText($FilePath).Replace("`r`n", "`n")
}
function ConvertTo-Map([object]$Value) {
    if ($Value -is [System.Management.Automation.PSCustomObject]) {
        $map = @{}
        foreach ($property in $Value.PSObject.Properties) { $map[$property.Name] = ConvertTo-Map $property.Value }
        return ,$map
    }
    if ($Value -is [System.Array]) { return ,@($Value | ForEach-Object { ConvertTo-Map $_ }) }
    return $Value
}
$manifestText = Read-Normalized (Join-Path $PSScriptRoot 'edition-differences.json')
if ($manifestText -cne (Read-Normalized (Join-Path $sourceRoot 'tools/edition-differences.json')) -or
    $manifestText -cne (Read-Normalized (Join-Path $copyRoot 'tools/edition-differences.json'))) { throw 'Difference inventories disagree.' }
$rules = ConvertTo-Map ($manifestText | ConvertFrom-Json)
$paths = @{}
foreach ($root in @($sourceRoot,$copyRoot)) {
    $base = Join-Path $root $prefix
    $basePrefix = $base.TrimEnd('\') + '\'
    foreach ($file in Get-ChildItem -LiteralPath $base -Recurse -Filter '*.kt' -File) {
        $relative = $file.FullName.Substring($basePrefix.Length).Replace('\','/')
        $paths[$relative] = $true
    }
}
$exact = 0
$allowed = 0
foreach ($relative in ($paths.Keys | Sort-Object)) {
    $source = Join-Path $sourceRoot "$prefix/$relative"
    $copy = Join-Path $copyRoot "$prefix/$relative"
    if (-not (Test-Path -LiteralPath $source)) {
        if (-not $rules.basicOnly.ContainsKey($relative)) { throw "Unlisted Basic-only file: $relative" }
        $allowed++; continue
    }
    if (-not (Test-Path -LiteralPath $copy)) {
        if (-not $rules.fullOnly.ContainsKey($relative)) { throw "Unlisted full-only file: $relative" }
        $allowed++; continue
    }
    if ($rules.fullOnly.ContainsKey($relative) -or $rules.basicOnly.ContainsKey($relative)) { throw "File is now shared; review old single-edition exception: $relative" }
    if ((Read-Normalized $source) -cne (Read-Normalized $copy)) {
        if (-not $rules.differences.ContainsKey($relative)) { throw "Shared behavior differs: $relative" }
        $allowed++
    } else { $exact++ }
}
foreach ($group in @('differences','fullOnly','basicOnly')) {
    foreach ($relative in $rules[$group].Keys) {
        if (-not $paths.ContainsKey($relative) -or [string]::IsNullOrWhiteSpace($rules[$group][$relative])) { throw "Invalid/stale exception: $relative" }
    }
}
$testPaths = @{}
foreach ($root in @($sourceRoot,$copyRoot)) {
    $base = Join-Path $root $testPrefix
    $basePrefix = $base.TrimEnd('\') + '\'
    foreach ($file in Get-ChildItem -LiteralPath $base -Recurse -Filter '*.kt' -File) {
        $relative = $file.FullName.Substring($basePrefix.Length).Replace('\','/')
        $testPaths[$relative] = $true
    }
}
$sharedTests = 0
$allowedTests = 0
foreach ($relative in ($testPaths.Keys | Sort-Object)) {
    $source = Join-Path $sourceRoot "$testPrefix/$relative"
    $copy = Join-Path $copyRoot "$testPrefix/$relative"
    if (-not (Test-Path -LiteralPath $source)) {
        if (-not $rules.testBasicOnly.ContainsKey($relative)) { throw "Unlisted Basic-only test: $relative" }
        $allowedTests++; continue
    }
    if (-not (Test-Path -LiteralPath $copy)) {
        if (-not $rules.testFullOnly.ContainsKey($relative)) { throw "Unlisted full-only test: $relative" }
        $allowedTests++; continue
    }
    if ($rules.testBasicOnly.ContainsKey($relative) -or $rules.testFullOnly.ContainsKey($relative)) { throw "Test now exists in both editions: $relative" }
    if ((Read-Normalized $source) -cne (Read-Normalized $copy)) {
        if (-not $rules.testDifferences.ContainsKey($relative)) { throw "Shared test differs: $relative" }
        $allowedTests++
    } else { $sharedTests++ }
}
foreach ($group in @('testDifferences','testFullOnly','testBasicOnly')) {
    foreach ($relative in $rules[$group].Keys) {
        if (-not $testPaths.ContainsKey($relative) -or [string]::IsNullOrWhiteSpace($rules[$group][$relative])) { throw "Invalid/stale test exception: $relative" }
    }
}
$blocks = 0
foreach ($relative in $rules.sharedBlocks.Keys) {
    $source = Read-Normalized (Join-Path $sourceRoot "$prefix/$relative")
    $copy = Read-Normalized (Join-Path $copyRoot "$prefix/$relative")
    foreach ($id in $rules.sharedBlocks[$relative]) {
        $begin = '(?m)^    // COMMON-BEGIN: ' + [regex]::Escape($id) + '\n'
        $end = '(?m)^    // COMMON-END: ' + [regex]::Escape($id) + '\n'
        foreach ($contents in @($source,$copy)) {
            if ([regex]::Matches($contents,$begin).Count -ne 1 -or [regex]::Matches($contents,$end).Count -ne 1) { throw "Missing/duplicate common marker: $relative / $id" }
        }
        $pattern = $begin + '([\s\S]*?)' + $end
        $left = [regex]::Match($source,$pattern)
        $right = [regex]::Match($copy,$pattern)
        if (-not $left.Success -or -not $right.Success -or $left.Groups[1].Value -cne $right.Groups[1].Value) { throw "Shared region differs: $relative / $id" }
        $blocks++
    }
}
foreach ($relative in $rules.extraExactFiles) {
    if ((Get-FileHash -LiteralPath (Join-Path $sourceRoot $relative) -Algorithm SHA256).Hash -cne
        (Get-FileHash -LiteralPath (Join-Path $copyRoot $relative) -Algorithm SHA256).Hash) { throw "Shared test/resource differs: $relative" }
}
$petPrefix = 'app/src/main/assets/dsh_pet'
$petCatalog = (Read-Normalized (Join-Path $copyRoot "$petPrefix/catalog.json")) | ConvertFrom-Json
$petAssets = @($petCatalog.animations)
if ($petAssets.Count -eq 0) { throw 'Pet animation catalog is empty.' }
foreach ($entry in $petAssets) {
    if ($entry.file -notmatch '^[a-f0-9]{20}\.mp4$') { throw 'Invalid pet animation filename.' }
    foreach ($root in @($sourceRoot, $copyRoot)) {
        $file = Join-Path $root "$petPrefix/$($entry.file)"
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ine $entry.sha256) {
            throw "Pet animation missing/corrupt: $($entry.name) in $root"
        }
    }
}
Write-Output "PASS: $($petAssets.Count) pet animations match their SHA-256 in both editions."
Write-Output "PASS: $exact identical Kotlin files; $blocks shared regions; $sharedTests identical tests; $($rules.extraExactFiles.Count) exact tests/resources/tools; $($allowed + $allowedTests) documented edition boundaries."
