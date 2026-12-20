# CI and releases

`.github/workflows/build.yml` builds the APK with `build.sh` (the Linux/macOS counterpart of
`build.ps1`, no Gradle) on `ubuntu-latest` with JDK 21, `platforms;android-36` and
`build-tools;36.0.0`.

| Trigger | Job | Signed with | Output |
|---|---|---|---|
| manual run ("Run workflow" button) | `build` | throwaway debug key, made fresh on every run | workflow artifact `rebuttonmi-<version>-debug.apk` |
| tag `vX.Y.Z` | `release` | release key from secrets | GitHub Release with `rebuttonmi-X.Y.Z.apk` and `SHA256SUMS` |

The `build` job never reads secrets. A debug-signed APK
cannot be installed over a release install; uninstall first or use it on a test device.

> **Warning: one key for life.** Android only installs an update if it is signed with the same
> certificate as the installed app. If the release key is lost or replaced, every user has to
> uninstall (and lose their settings) before the next version installs. Back the keystore and its
> passwords up **outside the repository**: a password manager plus an offline copy. Never commit
> `*.jks`, `*.keystore` or `signing.local`.

## 1. The release keystore

Either create a new one:

```sh
keytool -genkeypair -keystore release.jks -storetype PKCS12 \
  -alias rebuttonmi -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=RebuttonMi latonita"
```

keytool asks for the password. With PKCS12 the key password is the same as the store password.

Or reuse the local key that `build.ps1` / `build.sh` created on the first local build:
`rebuttonmi.jks`, alias `rebuttonmi`, with the password in `signing.local` (the same password for the
store and the key). Reuse it if devices already run an APK signed with it, so they keep updating.

## 2. Secrets

Encode the keystore as base64:

```sh
base64 -w0 release.jks > release.jks.b64      # Linux
base64 -i release.jks | tr -d '\n' > release.jks.b64   # macOS
```

On Windows PowerShell, use `[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks"))`.

Under the repository's *Settings > Secrets and variables > Actions*, add these **repository secrets**:

| Secret | Value |
|---|---|
| `REBUTTON_KEYSTORE_BASE64` | content of `release.jks.b64` |
| `REBUTTON_KEYSTORE_PASSWORD` | store password (for `rebuttonmi.jks`: the content of `signing.local`) |
| `REBUTTON_KEY_ALIAS` | key alias, e.g. `rebuttonmi` |
| `REBUTTON_KEY_PASSWORD` | key password (same as the store password for PKCS12) |
| `REBUTTON_CERT_SHA256` | *optional*: expected signing certificate SHA-256, see below |

Delete `release.jks.b64` afterwards. A tag build fails with a clear error if any of the first four
secrets is missing.

With the GitHub CLI you can set them without the file:
`base64 -w0 release.jks | gh secret set REBUTTON_KEYSTORE_BASE64`.

## 3. Certificate SHA-256 pin (recommended)

When `REBUTTON_CERT_SHA256` is set, the release job checks that the APK's signing certificate
has exactly this digest before publishing, so a wrong key can never publish an update that fails
to install. Get the digest from the keystore:

```sh
keytool -list -v -keystore release.jks -alias rebuttonmi | grep SHA256
```

or from an APK that is already released:

```sh
apksigner verify --print-certs rebuttonmi-1.0.0.apk | grep SHA-256
```

Either format works: colons, spaces and letter case are ignored.

## 4. Cutting a release

```sh
git tag v1.0.0
git push origin v1.0.0        # or: git push --tags
```

The tag `vX.Y.Z` sets `versionName = X.Y.Z` and `versionCode = X*10000 + Y*100 + Z`, so `v1.2.3`
gives `10203`. Y and Z must be 0 to 99. These values are applied when `aapt2 link` runs; the
source manifest is not edited. Release notes are generated from the merged pull requests.
Version codes must keep increasing, so never reuse or move a published tag.

## 5. Building locally

```sh
./build.sh                    # signs with rebuttonmi.jks + signing.local, created on first run
./build.sh --debug-key        # throwaway debug key
./build.sh --out build-sh     # different output dir (it is wiped first)
VERSION_NAME=1.2.3 VERSION_CODE=10203 ./build.sh
```

The SDK comes from `ANDROID_HOME` or `ANDROID_SDK_ROOT` (or `--sdk`). Build-tools and platform
default to `36.0.0` and `android-36`; override with `BUILD_TOOLS_VERSION` / `ANDROID_PLATFORM`
or `--build-tools` / `--platform`. Set the four `REBUTTON_KEYSTORE*` / `REBUTTON_KEY_*` variables
(`REBUTTON_KEYSTORE` is a file path) to sign with the release key. `build.sh` also runs in Git Bash
on Windows, where it uses `aapt2.exe`, `d8.bat` and the other Windows tools.
