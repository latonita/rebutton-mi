# Builds rebuttonmi.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Usage: powershell -File build.ps1 [-Install] [-Sdk <path>] [-BuildTools <version>] [-Platform <android-NN>] [-Device <serial>]
#   -Install   also installs the APK over adb (no permission grants are needed).
# The signing key rebuttonmi.jks is created on the first build. Its password is generated once
# and kept in signing.local. Keep both: updates must be signed with the same key.
param(
    [switch]$Install,
    [string]$Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "D:\SDK\android" }),
    [string]$BuildTools = "",
    [string]$Platform = "",
    [string]$Device = $env:ANDROID_SERIAL
)
$ErrorActionPreference = "Stop"

function Latest($dir) {
    $d = Get-ChildItem -Directory $dir -ErrorAction SilentlyContinue | Sort-Object { [version]($_.Name -replace '[^0-9.]', '' -replace '^$', '0') } | Select-Object -Last 1
    if (-not $d) { throw "Nothing found in $dir" }
    return $d.Name
}
if (-not (Test-Path $Sdk)) { throw "Android SDK not found at $Sdk (pass -Sdk or set ANDROID_HOME)" }
if (-not $BuildTools) { $BuildTools = Latest "$Sdk\build-tools" }
if (-not $Platform) {
    $Platform = Get-ChildItem -Directory "$Sdk\platforms" | Sort-Object { [int]($_.Name -replace '\D', '') } | Select-Object -Last 1 | ForEach-Object Name
}

$bt    = "$Sdk\build-tools\$BuildTools"
$jar   = "$Sdk\platforms\$Platform\android.jar"
$here  = $PSScriptRoot
$out   = "$here\build"
$apk   = "$here\rebuttonmi.apk"
$ks    = "$here\rebuttonmi.jks"
$pwFile = "$here\signing.local"
foreach ($p in @("$bt\aapt2.exe", $jar)) { if (-not (Test-Path $p)) { throw "Missing $p" } }
Write-Host "SDK $Sdk, build-tools $BuildTools, $Platform"

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

function Run($exe, [string[]]$a) {
    & $exe @a
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

Run "$bt\aapt2.exe" @("compile", "--dir", "$here\res", "-o", "$out\res.zip")
Run "$bt\aapt2.exe" @("link", "-I", $jar, "--manifest", "$here\AndroidManifest.xml",
    "--min-sdk-version", "30", "--target-sdk-version", "30",
    "--java", "$out\gen", "-o", "$out\unsigned.apk", "$out\res.zip")

# App, adb client (net.latonita.rebuttonmi.adb) and shell helper (net.latonita.rebuttonmi.shell) compile together;
# ShellMain must be in classes.dex because app_process loads it straight from the APK.
$srcs = @(Get-ChildItem -Recurse "$here\src", "$out\gen" -Filter *.java | ForEach-Object FullName)
Run "javac" (@("--release", "11", "-encoding", "UTF-8", "-classpath", $jar, "-d", "$out\classes", "-Xlint:-options") + $srcs)

$classes = @(Get-ChildItem -Recurse "$out\classes" -Filter *.class | ForEach-Object FullName)
Run "$bt\d8.bat" (@("--release", "--min-api", "30", "--lib", $jar, "--output", "$out\dex") + $classes)

Push-Location "$out\dex"
Run "jar" @("uf", "$out\unsigned.apk", "classes.dex")
Pop-Location

Run "$bt\zipalign.exe" @("-f", "-p", "4", "$out\unsigned.apk", "$out\aligned.apk")

if (-not (Test-Path $pwFile)) {
    if (Test-Path $ks) { throw "$ks exists but $pwFile is missing; restore it or delete the keystore" }
    $bytes = New-Object byte[] 24
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $pw = [Convert]::ToBase64String($bytes) -replace '[+/=]', 'x'
    Set-Content -Path $pwFile -Value $pw -Encoding ascii -NoNewline
    Write-Host "Generated signing password in $pwFile"
}
# The password goes through an environment variable, never the command line.
$env:REBUTTON_KS_PASS = (Get-Content $pwFile -Raw).Trim()
try {
    if (-not (Test-Path $ks)) {
        Run "keytool" @("-genkeypair", "-keystore", $ks, "-storetype", "PKCS12", "-alias", "rebuttonmi", "-keyalg", "RSA",
            "-keysize", "4096", "-validity", "10000", "-storepass:env", "REBUTTON_KS_PASS", "-keypass:env", "REBUTTON_KS_PASS",
            "-dname", "CN=RebuttonMi latonita")
    }
    Run "$bt\apksigner.bat" @("sign", "--ks", $ks, "--ks-key-alias", "rebuttonmi", "--ks-pass", "env:REBUTTON_KS_PASS",
        "--key-pass", "env:REBUTTON_KS_PASS", "--out", $apk, "$out\aligned.apk")
} finally {
    Remove-Item Env:REBUTTON_KS_PASS -ErrorAction SilentlyContinue
}
Write-Host "Built $apk ($((Get-Item $apk).Length) bytes)"

if ($Install) {
    $adb = "$Sdk\platform-tools\adb.exe"
    $sel = if ($Device) { @("-s", $Device) } else { @() }
    Run $adb ($sel + @("install", "-r", $apk))
    Write-Host "Installed."
}
