# Releasing

Every change that lands on `main` is tested, built as a signed APK and published on the
Releases page by `.github/workflows/release.yml`. The release is named after `versionName` in
`app/build.gradle.kts`.

## Publishing a new version

1. In `app/build.gradle.kts`, raise `versionCode` by one and set `appVersion` to the new version. The built files take their name from it.
2. Merge to `main`.

A push to `main` without a version change rebuilds and replaces the files of the current
release.

## The signing key

Android only installs an update over an existing app when both are signed with the same key.
The key is therefore the one thing that must never be lost and never be published.

- It is not in this repository, and `.gitignore` keeps `*.jks`, `*.keystore` and
  `keystore.properties` out.
- The maintainer keeps the keystore file and its password somewhere safe, with a backup.
- If it is lost, a new key has to be made and everyone has to uninstall the app before
  installing the next version, which erases their settings.

## Setting up the automatic build

The workflow reads the key from four repository secrets
(GitHub: Settings, Secrets and variables, Actions, New repository secret):

| Secret | Value |
|---|---|
| `KINDLY_KEYSTORE_BASE64` | The keystore file, base64-encoded: `base64 -i kindly-release.jks` |
| `KINDLY_KEYSTORE_PASSWORD` | The keystore password |
| `KINDLY_KEY_ALIAS` | The key's alias |
| `KINDLY_KEY_PASSWORD` | The key's password |

Without them the release job stops with a message saying so; nothing unsigned is published.

## Building a release on your own machine

Create `keystore.properties` in the project folder (it is ignored by git):

```properties
storeFile=/absolute/path/to/kindly-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Then:

```bash
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/kindly-0.3.0-release.apk`. Without
`keystore.properties` the release build is left unsigned and cannot be installed.

## Checking a published APK

```bash
apksigner verify --print-certs kindly-<version>.apk
```

The signer's SHA-256 certificate digest for official builds is:

```
3b33e8361dc5b5d0e6693e82be23a6db2e92532bd5a3d7e3639efbca05efd2e7
```

## Size

Release builds are shrunk: unused code and resources are stripped, which brings the APK to about
27 MB. Most of what remains is the on-phone model runtime (about 18 MB) and the keyword model
(about 5 MB). The rules that keep what native code needs are in `app/proguard-rules.pro`. A
shrunk build can fail in ways a debug build does not, so try a release build on a phone before
publishing it.

## Raising targetSdk to 37 or higher: the home-computer model needs a new permission

The "model on your own computer" feature (`llm/LanHttp.kt`) opens a plain socket to an address on
the home network. Android 17 (API 37) puts the local network behind a new runtime permission,
`android.permission.ACCESS_LOCAL_NETWORK` (in the Nearby devices group), and enforces it only for
apps that **target** API 37 or higher. Checked against the Android developer documentation
("Local network permission", updated December 2026):

- At targetSdk 35 (today) and up to 36, an app with `INTERNET` keeps local network access, and the
  documentation says not to add `ACCESS_LOCAL_NETWORK` to the manifest for those targets. Nothing
  in the app needs changing now. Android 16's opt-in version of this used `NEARBY_WIFI_DEVICES`
  and is deprecated, so do not add that either.
- The installed SDK (platform 35) has no such constant: `Manifest.permission` there holds only
  `NEARBY_WIFI_DEVICES`. Before compileSdk reaches 37, use the string
  `"android.permission.ACCESS_LOCAL_NETWORK"`.

When targetSdk is raised to 37, before releasing:

1. Declare `<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK" />` in the manifest.
2. In Settings, Custom provider, ask for it when an `http://` home address is saved (the
   `ActivityResultContracts.RequestPermission` pattern used by the notification row in
   `ui/ReminderPanel.kt`), with one line saying why: "Android needs your say-so before Kindly
   can reach a computer on your home network."
3. When it is denied, the "not reachable" error from `LanHttp` must say so. Without the
   permission a TCP connection times out, which looks the same as a computer that is switched off.
4. Test on an Android 17 phone against a real computer on the home network, with the permission
   granted, denied, and revoked in system settings while the app is open.

Until then, to see how the app behaves when the permission is missing, use an Android 16 device or
emulator: `adb shell am compat enable RESTRICT_LOCAL_NETWORK dev.kindly.assistant`, then reboot.
