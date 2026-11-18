# 一键正式签名打包脚本（Windows PowerShell）
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path   # tools/
$root = Split-Path -Parent $root                          # 项目根

$ks = Join-Path $root "keystore.properties"
if (-not (Test-Path $ks)) {
    Write-Host "[!] 缺少 keystore.properties，请先："
    Write-Host "    1) 生成密钥：keytool -genkeypair -v -keystore $root\release.keystore -alias miaomiao -keyalg RSA -keysize 2048 -validity 10000"
    Write-Host "    2) 复制 keystore.properties.example 为 keystore.properties 并填好密码。"
    exit 1
}

$gradlew = Join-Path $root "gradlew.bat"
if (-not (Test-Path -LiteralPath $gradlew)) {
    throw "缺少 gradlew.bat，无法使用项目指定的 Gradle 版本。"
}
& $gradlew -p $root assembleRelease
if ($LASTEXITCODE -ne 0) {
    throw "Release 构建失败（退出码 $LASTEXITCODE），未复制任何 APK。"
}

$releaseDir = Join-Path $root "app\build\outputs\apk\release"
$metadata = Get-Content -LiteralPath (Join-Path $releaseDir "output-metadata.json") -Raw | ConvertFrom-Json
if ($metadata.variantName -ne "release" -or @($metadata.elements).Count -ne 1) {
    throw "Release 产物信息不符合预期，未复制任何 APK。"
}
$outputName = $metadata.elements[0].outputFile
if ([IO.Path]::GetFileName($outputName) -ne $outputName -or $outputName -notmatch '\.apk$' -or $outputName -match 'unsigned') {
    throw "没有生成正式签名 APK，请检查 keystore.properties。"
}
$apk = Join-Path $releaseDir $outputName
if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
    throw "构建输出的 APK 不存在，未复制任何文件。"
}

New-Item -ItemType Directory -Force -Path (Join-Path $root "dist") | Out-Null
Copy-Item -LiteralPath $apk -Destination (Join-Path $root "dist")
Write-Host "[√] 打包完成，正式 APK 在 dist/ 目录"
