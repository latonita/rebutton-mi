#!/usr/bin/env bash
# Builds the RebuttonMi APK without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Linux/macOS counterpart of build.ps1 (also runs under Git Bash on Windows). Used by CI.
#
# Usage: ./build.sh [options]
#   --sdk DIR            Android SDK (default: $ANDROID_HOME, then $ANDROID_SDK_ROOT)
#   --build-tools VER    build-tools version (default: $BUILD_TOOLS_VERSION or 36.0.0)
#   --platform NAME      platform to compile against (default: $ANDROID_PLATFORM or android-36)
#   --out DIR            output directory (default: $REBUTTON_BUILD_DIR or build), wiped first
#   --debug-key          sign with a throwaway debug key even if other signing material exists
#   --require-release    fail unless the REBUTTON_* release signing variables are set
#   -h, --help           show this help
#
# Signing, first match wins:
#   1. Release: REBUTTON_KEYSTORE (path), REBUTTON_KEYSTORE_PASSWORD, REBUTTON_KEY_ALIAS and
#      REBUTTON_KEY_PASSWORD are all set.
#   2. Local: rebuttonmi.jks + signing.local next to this script, the same files build.ps1 uses
#      (alias "rebuttonmi", PKCS12, one password for store and key). If neither file exists and
#      this is not a CI run ($CI unset), they are created on the first build, like build.ps1 does.
#   3. Debug: on CI without secrets, or with --debug-key, a throwaway key is generated in the
#      output directory and the APK is named rebuttonmi-<version>-debug.apk.
#
# Environment overrides:
#   VERSION_NAME, VERSION_CODE   replace the manifest's versionName/versionCode at link time
#   REBUTTON_CERT_SHA256         if set, the signing certificate's SHA-256 must match it
#   GITHUB_OUTPUT                if set, apk=<path> and related values are appended to it
set -euo pipefail

die() { echo "build.sh: error: $*" >&2; exit 1; }
log() { echo "==> $*"; }

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
build_tools="${BUILD_TOOLS_VERSION:-36.0.0}"
platform="${ANDROID_PLATFORM:-android-36}"
out="${REBUTTON_BUILD_DIR:-build}"
force_debug=0
require_release=0

while [ $# -gt 0 ]; do
    case "$1" in
        --sdk) [ $# -ge 2 ] || die "$1 needs a value"; sdk="$2"; shift 2 ;;
        --build-tools) [ $# -ge 2 ] || die "$1 needs a value"; build_tools="$2"; shift 2 ;;
        --platform) [ $# -ge 2 ] || die "$1 needs a value"; platform="$2"; shift 2 ;;
        --out) [ $# -ge 2 ] || die "$1 needs a value"; out="$2"; shift 2 ;;
        --debug-key) force_debug=1; shift ;;
        --require-release) require_release=1; shift ;;
        -h|--help) sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d; s/^# \{0,1\}//'; exit 0 ;;
        *) die "unknown option: $1 (see --help)" ;;
    esac
done

# Same SDK levels as build.ps1.
MIN_SDK=30
TARGET_SDK=30

[ -n "$sdk" ] || die "Android SDK not found: set ANDROID_HOME or ANDROID_SDK_ROOT, or pass --sdk"
[ -d "$sdk" ] || die "Android SDK not found at $sdk"
case "$platform" in android-*) ;; *) platform="android-$platform" ;; esac
bt="$sdk/build-tools/$build_tools"
jar_android="$sdk/platforms/$platform/android.jar"
[ -d "$bt" ] || die "build-tools $build_tools not installed (missing $bt); install with: sdkmanager \"build-tools;$build_tools\""
[ -f "$jar_android" ] || die "platform $platform not installed (missing $jar_android); install with: sdkmanager \"platforms;$platform\""

# Resolve an SDK tool as tool, tool.exe or tool.bat (the last two for Git Bash on Windows).
sdk_tool() {
    local name="$1" c
    for c in "$bt/$name" "$bt/$name.exe" "$bt/$name.bat"; do
        if [ -f "$c" ]; then echo "$c"; return 0; fi
    done
    die "$name not found in $bt"
}
# Resolve a JDK tool from JAVA_HOME first, then PATH.
jdk_tool() {
    local name="$1" c
    if [ -n "${JAVA_HOME:-}" ]; then
        for c in "$JAVA_HOME/bin/$name" "$JAVA_HOME/bin/$name.exe"; do
            if [ -f "$c" ]; then echo "$c"; return 0; fi
        done
    fi
    command -v "$name" 2>/dev/null || command -v "$name.exe" 2>/dev/null || die "$name not found (install a JDK 17+ and put it on PATH or set JAVA_HOME)"
}

AAPT2="$(sdk_tool aapt2)"
D8="$(sdk_tool d8)"
ZIPALIGN="$(sdk_tool zipalign)"
APKSIGNER="$(sdk_tool apksigner)"
JAVAC="$(jdk_tool javac)"
JAR="$(jdk_tool jar)"
KEYTOOL="$(jdk_tool keytool)"

run() {
    local rc=0
    "$@" || rc=$?
    [ "$rc" = 0 ] || die "$(basename "$1") failed (exit $rc)"
}

# ---- signing mode -------------------------------------------------------------------------
release_vars="REBUTTON_KEYSTORE REBUTTON_KEYSTORE_PASSWORD REBUTTON_KEY_ALIAS REBUTTON_KEY_PASSWORD"
set_count=0
missing=""
for v in $release_vars; do
    if [ -n "${!v:-}" ]; then set_count=$((set_count + 1)); else missing="$missing $v"; fi
done
ks_local="$here/rebuttonmi.jks"
pw_local="$here/signing.local"

if [ "$force_debug" = 1 ]; then
    sign_mode=debug
elif [ "$set_count" = 4 ]; then
    sign_mode=release
    [ -f "$REBUTTON_KEYSTORE" ] || die "REBUTTON_KEYSTORE points to a missing file: $REBUTTON_KEYSTORE"
elif [ "$set_count" -gt 0 ]; then
    die "release signing is partly configured; missing:$missing"
elif [ -f "$ks_local" ] || [ -f "$pw_local" ]; then
    sign_mode=local
elif [ -n "${CI:-}" ]; then
    sign_mode=debug
else
    sign_mode=local
fi
if [ "$require_release" = 1 ] && [ "$sign_mode" != release ]; then
    die "--require-release: release signing variables not set; missing:$missing"
fi

# ---- build --------------------------------------------------------------------------------
case "$out" in /*|[A-Za-z]:*) ;; *) out="$here/$out" ;; esac
[ "$out" != "$here" ] && [ "$out" != "/" ] || die "refusing to use $out as the output directory"

log "SDK $sdk, build-tools $build_tools, $platform, signing: $sign_mode"
rm -rf "$out"
mkdir -p "$out/gen" "$out/classes" "$out/dex"

version_args=()
if [ -n "${VERSION_CODE:-}" ] || [ -n "${VERSION_NAME:-}" ]; then
    if [ -n "${VERSION_CODE:-}" ]; then
        case "$VERSION_CODE" in ''|*[!0-9]*) die "VERSION_CODE must be a positive integer, got '$VERSION_CODE'" ;; esac
        version_args+=(--version-code "$VERSION_CODE")
    fi
    [ -z "${VERSION_NAME:-}" ] || version_args+=(--version-name "$VERSION_NAME")
    version_args+=(--replace-version)
fi

log "aapt2 compile + link"
run "$AAPT2" compile --dir "$here/res" -o "$out/res.zip"
run "$AAPT2" link -I "$jar_android" --manifest "$here/AndroidManifest.xml" \
    --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
    ${version_args[@]+"${version_args[@]}"} \
    --java "$out/gen" -o "$out/unsigned.apk" "$out/res.zip"

# App, adb client (net.latonita.rebuttonmi.adb) and shell helper (net.latonita.rebuttonmi.shell) compile together;
# ShellMain must be in classes.dex because app_process loads it straight from the APK.
log "javac"
srcs=()
while IFS= read -r -d '' f; do srcs+=("$f"); done < <(find "$here/src" "$out/gen" -name '*.java' -print0)
[ ${#srcs[@]} -gt 0 ] || die "no Java sources found under $here/src"
run "$JAVAC" --release 11 -encoding UTF-8 -classpath "$jar_android" -d "$out/classes" -Xlint:-options "${srcs[@]}"

log "d8"
classes=()
while IFS= read -r -d '' f; do classes+=("$f"); done < <(find "$out/classes" -name '*.class' -print0)
run "$D8" --release --min-api "$MIN_SDK" --lib "$jar_android" --output "$out/dex" "${classes[@]}"

(cd "$out/dex" && "$JAR" uf "$out/unsigned.apk" classes.dex) || die "adding classes.dex to the APK failed"

log "zipalign"
run "$ZIPALIGN" -f -p 4 "$out/unsigned.apk" "$out/aligned.apk"

# Version as it ended up in the APK (after any override); used for the file name.
badging="$("$AAPT2" dump badging "$out/aligned.apk" 2>/dev/null | head -n 1)" || true
apk_version_name="$(printf '%s\n' "$badging" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p")"
apk_version_code="$(printf '%s\n' "$badging" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p")"
[ -n "$apk_version_name" ] || die "could not read versionName from the built APK"
if [ -n "${VERSION_NAME:-}" ] && [ "$apk_version_name" != "$VERSION_NAME" ]; then
    die "versionName is '$apk_version_name', expected '$VERSION_NAME'"
fi
if [ -n "${VERSION_CODE:-}" ] && [ "$apk_version_code" != "$VERSION_CODE" ]; then
    die "versionCode is '$apk_version_code', expected '$VERSION_CODE'"
fi
safe_version="$(printf '%s' "$apk_version_name" | tr -c 'A-Za-z0-9._-' '_')"

# ---- sign ---------------------------------------------------------------------------------
# Passwords reach keytool/apksigner through environment variables, never on the command line.
case "$sign_mode" in
    release)
        apk="$out/rebuttonmi-$safe_version.apk"
        export REBUTTON_SIGN_KS_PASS="$REBUTTON_KEYSTORE_PASSWORD"
        export REBUTTON_SIGN_KEY_PASS="$REBUTTON_KEY_PASSWORD"
        sign_ks="$REBUTTON_KEYSTORE"
        sign_alias="$REBUTTON_KEY_ALIAS"
        ;;
    local)
        apk="$out/rebuttonmi-$safe_version.apk"
        if [ ! -f "$pw_local" ]; then
            [ ! -f "$ks_local" ] || die "$ks_local exists but $pw_local is missing; restore it or delete the keystore"
            # Same format as build.ps1: 24 random bytes, base64, with + / = replaced by x, no newline.
            pw_new="$(head -c 24 /dev/urandom | base64 | tr -d '\r\n' | tr '+/=' 'xxx')"
            (umask 077 && printf '%s' "$pw_new" > "$pw_local")
            unset pw_new
            log "Generated signing password in $pw_local"
        fi
        pw="$(tr -d '\r\n' < "$pw_local")"
        pw="${pw#"${pw%%[![:space:]]*}"}"; pw="${pw%"${pw##*[![:space:]]}"}"
        [ -n "$pw" ] || die "$pw_local is empty"
        export REBUTTON_SIGN_KS_PASS="$pw" REBUTTON_SIGN_KEY_PASS="$pw"
        unset pw
        if [ ! -f "$ks_local" ]; then
            run "$KEYTOOL" -genkeypair -keystore "$ks_local" -storetype PKCS12 -alias rebuttonmi -keyalg RSA \
                -keysize 2048 -validity 10000 -storepass:env REBUTTON_SIGN_KS_PASS -keypass:env REBUTTON_SIGN_KEY_PASS \
                -dname "CN=RebuttonMi latonita"
        fi
        sign_ks="$ks_local"
        sign_alias=rebuttonmi
        ;;
    debug)
        apk="$out/rebuttonmi-$safe_version-debug.apk"
        sign_ks="$out/debug.jks"
        sign_alias=debug
        # Throwaway key, regenerated on every build; the password protects nothing.
        export REBUTTON_SIGN_KS_PASS=android REBUTTON_SIGN_KEY_PASS=android
        run "$KEYTOOL" -genkeypair -keystore "$sign_ks" -storetype PKCS12 -alias "$sign_alias" -keyalg RSA \
            -keysize 2048 -validity 10000 -storepass:env REBUTTON_SIGN_KS_PASS -keypass:env REBUTTON_SIGN_KEY_PASS \
            -dname "CN=RebuttonMi Debug (not for release)" -noprompt
        ;;
esac

log "apksigner sign ($sign_mode)"
run "$APKSIGNER" sign --ks "$sign_ks" --ks-key-alias "$sign_alias" \
    --ks-pass env:REBUTTON_SIGN_KS_PASS --key-pass env:REBUTTON_SIGN_KEY_PASS \
    --out "$apk" "$out/aligned.apk"
unset REBUTTON_SIGN_KS_PASS REBUTTON_SIGN_KEY_PASS

# ---- verify -------------------------------------------------------------------------------
log "apksigner verify"
certs="$("$APKSIGNER" verify --print-certs "$apk" 2>&1)" || { printf '%s\n' "$certs" >&2; die "signature verification failed"; }
printf '%s\n' "$certs" | grep -v '^WARNING' || true
cert_sha256="$(printf '%s\n' "$certs" | sed -n 's/^Signer #1 certificate SHA-256 digest: *//p' | head -n 1 | tr -d ' :\r' | tr 'A-F' 'a-f')"
[ -n "$cert_sha256" ] || die "could not read the signer certificate SHA-256 digest"

if [ -n "${REBUTTON_CERT_SHA256:-}" ]; then
    want="$(printf '%s' "$REBUTTON_CERT_SHA256" | tr -d ' :\r\n' | tr 'A-F' 'a-f')"
    [ "$cert_sha256" = "$want" ] || die "signing certificate SHA-256 $cert_sha256 does not match REBUTTON_CERT_SHA256 $want"
    log "Certificate SHA-256 matches REBUTTON_CERT_SHA256"
fi

# ShellMain is started by app_process straight from the APK, so it must be in classes.dex.
if ! "$JAR" tf "$apk" | grep -qx 'classes.dex'; then die "classes.dex missing from $apk"; fi
grep -q 'Lnet/latonita/rebuttonmi/shell/ShellMain;' "$out/dex/classes.dex" || die "net.latonita.rebuttonmi.shell.ShellMain is not in classes.dex"

if [ -n "${GITHUB_OUTPUT:-}" ]; then
    {
        echo "apk=$apk"
        echo "apk_name=$(basename "$apk")"
        echo "version_name=$apk_version_name"
        echo "version_code=$apk_version_code"
        echo "signing=$sign_mode"
        echo "cert_sha256=$cert_sha256"
    } >> "$GITHUB_OUTPUT"
fi

size="$(wc -c < "$apk" | tr -d ' ')"
log "Built $apk ($size bytes, version $apk_version_name/$apk_version_code, $sign_mode-signed)"
[ "$sign_mode" != debug ] || echo "NOTE: debug-signed with a throwaway key; it cannot update a release install."
echo "$apk"
