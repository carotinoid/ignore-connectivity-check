# Ignore Connectivity Check Patches

Custom [Morphe](https://morphe.software/) patch bundle for **YouTube Music** (`com.google.android.apps.youtube.music`) that bypasses offline connectivity checks in routing-based reverse tethering environments.

## Problem

In Android reverse tethering setups based on kernel routing tables (where packets route over an external interface without registering a framework `Network`), TCP/UDP traffic works normally, yet Android's `ConnectivityManager.getActiveNetwork()` and `getActiveNetworkInfo()` return `null` (or a disconnected `NetworkInfo`). YouTube Music interprets this as an offline state and preemptively blocks feed loading, search, and audio streaming.

## Architecture: Layer-Separated Bypass

Instead of spoofing a fake global `android.net.Network` object—which causes Cronet and ExoPlayer to fail with `ENETUNREACH` when calling `network.bindSocket()` against a non-existent kernel `netId`—this patch leaves Android framework APIs and Cronet (`org.chromium.net.ConnectivityManagerWrapper`) completely untouched.

It patches only YouTube Music's internal `NetworkStatus` wrapper class at the bytecode level, ensuring sockets continue using the OS default routing table while the app recognizes the connection as an active, unmetered Wi-Fi network:

| Internal `NetworkStatus` Method | Patched Behavior When Offline (`NetworkInfo == null` or `!isConnected()`) | Behavior When Normally Connected |
| --- | --- | --- |
| `isConnectedOrConnecting()` | Returns `true` | Returns `true` |
| `isConnected()` | Returns `true` | Returns `true` |
| `getConnectionType()` | Returns `3` (`CONNECTION_TYPE_WIFI`, unmetered) instead of `2` (`OFFLINE`) | Unchanged (preserves real Wi-Fi / cellular type) |
| `getDetailedNetworkType(NetworkInfo)` | Returns `117` (`DETAILED_NETWORK_TYPE_WIFI`) instead of `123` (`DISCONNECTED`) | Unchanged |
| `isActiveNetworkMetered()` | Returns `false` (unmetered, avoiding AOSP's `true` default when no network is active) | Unchanged (preserves real metered detection) |
| `isNetworkType(int)` | Returns `true` for `TYPE_WIFI (1)` and `false` for other types | Unchanged |

## Supported Versions

| YouTube Music version | Status |
| --- | --- |
| 9.50.51 | Verified (validated with Morphe Desktop + SDK verification) |
| 9.35.54 | Verified (the version used by current Morphe Patches) |
| 9.51.51, 9.44.56, 9.40.51, 9.15.51 | Experimental (9.51.51 was validated on a Morphe-patched APK only) |
| Any other version | Experimental (fingerprints may not match) |

Always use an unmodified stock APK for the best results.

## How to Use

### Option A: Add GitHub Source in Morphe Manager (Recommended)

Click the button below, or manually add `https://github.com/carotinoid/ignore-connectivity-check` in **Morphe Manager → Sources → `+`**:

<a href="https://morphe.software/add-source?github=carotinoid/ignore-connectivity-check">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

### Option B: Load a Locally Built `.mpp` Bundle

1. Build the bundle locally (see [Building Locally](#building-locally)) and copy `patches/build/libs/patches-*.mpp` to your Android device.
2. Open **Morphe Manager → Sources → `+`** and select the local `.mpp` file.

### Applying Alongside Official Morphe Patches

Because Simple mode only allows one patch source per app, enable **Expert mode** to combine this patch with official Morphe Patches (ad blocking, background playback, GMSCore support, etc.):

1. Open **Morphe Manager → Settings → Patching** and enable **Expert mode**.
2. Select **YouTube Music** and provide an unmodified stock APK matching a supported version.
3. Under the **Morphe Patches** tab, keep your desired official patches selected.
4. Switch to the **Ignore Connectivity Check Patches** tab and enable **Bypass reverse tethering offline check**.
5. Confirm the multi-source prompt and patch the APK.

### In-App Toggle

When applied alongside official Morphe Patches (including the Settings patch), you can turn the bypass on or off at runtime inside YouTube Music:

- **Settings → Morphe → Advanced → Bypass reverse tethering offline check** (enabled by default; localized in English and Korean).
- The setting is stored in Morphe's `morphe_prefs` and read at app start, so **restart YouTube Music** after changing it.
- When switched off, the original, unpatched connectivity logic runs.
- When applied standalone without official Morphe Patches (or if the Settings patch is missing), no toggle is shown and the bypass stays permanently enabled, with no error.
- If the APK is already Morphe-patched, the toggle is merged directly into the existing Morphe settings.

## Patches List

<!-- PATCHES_START -->
> **[v1.1.0](https://github.com/carotinoid/ignore-connectivity-check/releases/tag/v1.1.0)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`main`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**1 patch** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**YouTube Music**](PATCHES.md#youtube-music-comgoogleandroidappsyoutubemusic) | 1 | `9.51.51`, `9.50.51`, `experimental 9.44.56`, `experimental 9.40.51`, `9.35.54`, `experimental 9.15.51` | [`com.google.android.apps.youtube.music`](https://play.google.com/store/apps/details?id=com.google.android.apps.youtube.music) |
<!-- PATCHES_END -->

## Building Locally

### Requirements

- **JDK 21**
- **Android SDK** (for `--verify-with-sdk` verification)

### Build the `.mpp` Bundle

```bash
./gradlew buildAndroid
```

The generated patch bundle is written to `patches/build/libs/patches-*.mpp`.

### Validate Against a Stock APK

Use [Morphe Desktop](https://github.com/MorpheApp/morphe-desktop) to verify fingerprint uniqueness and DEX/SDK integrity before installing on a device:

```bash
java -jar morphe-desktop.jar patch \
  --validate \
  --verify-with-sdk="$ANDROID_HOME" \
  -p patches/build/libs/patches-*.mpp \
  youtube-music-stock.apk
```

## Troubleshooting

| Symptom | Likely Cause | Resolution |
| --- | --- | --- |
| `PatchException: Failed to match the fingerprint` | Modified/repacked APK or major YouTube Music refactor | Use an unmodified stock APK matching a supported version, or re-inspect `NetworkStatus` with JADX |
| Feed loads, but playback hangs or fails | DNS or kernel routing issue in the reverse tethering tunnel | Check `adb logcat` for `Cronet`, `UnknownHostException`, or `ENETUNREACH` and verify DNS forwarding |
| Package conflict during installation | Signature mismatch with Play Store YouTube Music | Uninstall the stock app first (or enable GMSCore/package-rename patch for non-root installs; use Root Mount on rooted devices) |

## Developer & Release Guide

For Morphe template development workflow, semantic-release setup, release signing keys, and issue triage instructions, see [guide.md](guide.md).

## License

Ignore Connectivity Check Patches is licensed under the [GNU General Public License v3.0](LICENSE). See [NOTICE](NOTICE) for Morphe project attribution and naming guidelines.
