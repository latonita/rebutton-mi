# Builds the stub launch targets test.target.one and test.target.two without Gradle
# (aapt2 -> javac -> d8 -> zipalign -> apksigner), sharing one Main activity and one debug key.
# Usage: powershell -File build.ps1 [-Install -Device <emulator serial>] [-Sdk <path>]
#   -Install requires an explicit -Device; it refuses anything that is not an emulator.
param(
    [switch]$Install,
    [string]$Device = "",
    [string]$Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "D:\SDK\android" })
)
$ErrorActionPreference = "Stop"
$here = $PSScriptRoot
$bt   = Get-ChildItem -Directory "$Sdk\build-tools" | Sort-Object { [version]$_.Name } | Select-Object -Last 1 | ForEach-Object FullName
$jar  = Get-ChildItem -Directory "$Sdk\platforms" | Sort-Object { [int]($_.Name -replace '\D', '') } | Select-Object -Last 1 | ForEach-Object { "$($_.FullName)\android.jar" }
$out  = "$here\build"
$ks   = "$here\targets-debug.jks"

function Run($exe, [string[]]$a) {
    & $exe @a
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null

$srcs = @(Get-ChildItem -Recurse "$here\src" -Filter *.java | ForEach-Object FullName)
Run "javac" (@("--release", "11", "-encoding", "UTF-8", "-classpath", $jar, "-d", "$out\classes", "-Xlint:-options") + $srcs)
$classes = @(Get-ChildItem -Recurse "$out\classes" -Filter *.class | ForEach-Object FullName)
Run "$bt\d8.bat" (@("--release", "--min-api", "30", "--lib", $jar, "--output", "$out\dex") + $classes)

if (-not (Test-Path $ks)) {
    # Test-only keystore for the stub targets; the "targets" password is not a secret.
    Run "keytool" @("-genkeypair", "-keystore", $ks, "-storetype", "PKCS12", "-alias", "targets", "-keyalg", "RSA",
        "-keysize", "2048", "-validity", "10000", "-storepass", "targets", "-keypass", "targets", "-dname", "CN=Test Targets")
}

foreach ($n in "one", "two") {
    $u = "$out\$n-unsigned.apk"
    Run "$bt\aapt2.exe" @("link", "-I", $jar, "--manifest", "$here\$n\AndroidManifest.xml",
        "--min-sdk-version", "30", "--target-sdk-version", "30", "-o", $u)
    Push-Location "$out\dex"
    Run "jar" @("uf", $u, "classes.dex")
    Pop-Location
    Run "$bt\zipalign.exe" @("-f", "-p", "4", $u, "$out\$n-aligned.apk")
    Run "$bt\apksigner.bat" @("sign", "--ks", $ks, "--ks-key-alias", "targets", "--ks-pass", "pass:targets",
        "--key-pass", "pass:targets", "--out", "$here\target-$n.apk", "$out\$n-aligned.apk")
    Write-Host "Built $here\target-$n.apk"
}

if ($Install) {
    if ($Device -notlike "emulator-*") { throw "-Install needs -Device emulator-NNNN (refusing '$Device')" }
    $adb = "$Sdk\platform-tools\adb.exe"
    foreach ($n in "one", "two") { Run $adb @("-s", $Device, "install", "-r", "$here\target-$n.apk") }
    Write-Host "Installed test.target.one and test.target.two on $Device."
}
