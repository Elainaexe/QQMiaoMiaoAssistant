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
if (Test-Path $gradlew) {
    & $gradlew -p $root assembleRelease
} else {
    Write-Host "[*] 未找到 gradlew，改用系统 gradle 命令..."
    & gradle -p $root assembleRelease
}

New-Item -ItemType Directory -Force -Path (Join-Path $root "dist") | Out-Null
Get-ChildItem "$root\app\build\outputs\apk\release\*.apk" | Copy-Item -Destination (Join-Path $root "dist")
Write-Host "[√] 打包完成，正式 APK 在 dist/ 目录"