# Ignore Connectivity Check Patches

Custom [Morphe](https://morphe.software/) patch bundle for **YouTube Music** (`com.google.android.apps.youtube.music`) that bypasses offline connectivity checks in routing-based reverse tethering environments.

## Problem

In Android reverse tethering setups based on kernel routing tables (where packets route over an external interface without registering a framework `Network`), TCP/UDP traffic works normally, yet Android's `ConnectivityManager.getActiveNetwork()` and `getActiveNetworkInfo()` return `null` (or a disconnected `NetworkInfo`).

This causes two distinct failures in YouTube Music:

1. **Initial offline blocking:** YouTube Music's app-level `NetworkStatus` reports offline and blocks home feed loading, search, and playback start.
2. **Playback stalling around ~10 seconds:** Even when the app-level check is bypassed so playback starts, three lower layers still query Android directly and see an offline state:
   - **Official Morphe extensions (`Utils.isNetworkConnected()`):** Official Morphe's `SpoofVideoStreamsPatch`, `StreamingDataRequest`, `PoTokenManager`, `BotGuardManager`, and `JavaScriptManager` call `ConnectivityManager.getActiveNetworkInfo()` directly. When it returns `null`, stream spoofing silently aborts and falls back to an unspoofed stream, which stalls around ~10 seconds.
   - **Cronet (`NetworkChangeNotifier` / `NetworkActiveNotifier` & provider selection):** Android OS `HttpEngine` and GMS Dynamite Cronet run outside the app's DEX and report `CONNECTION_NONE`, stalling mid-stream retries, QUIC→TCP fallbacks, and DNS re-resolution.
   - **Media3/ExoPlayer (`NetworkTypeObserver`):** Directly queries `ConnectivityManager` and publishes `NETWORK_TYPE_OFFLINE` to `DefaultBandwidthMeter` and `MediaMetricsListener`.

## What This Patch Fixes

- **Unblocks feeds, search, and streaming start:** Reports an active, unmetered Wi-Fi state across YouTube Music's `NetworkStatus` wrapper when Android reports no active network.
- **Keeps official Morphe stream spoofing working:** Patches Morphe's `Utils.getNetworkType()` (and `NetworkReconnect.isOnline()`) when combined with official Morphe Patches so `SpoofVideoStreamsPatch`, `PoTokenManager`, `BotGuardManager`, `JavaScriptManager`, and SponsorBlock stay online instead of silently aborting and stalling at ~10 seconds.
- **Forces bundled Cronet & patches lower streaming layers:** Prefers YouTube Music's bundled `libcronet.*.so` over OS `HttpEngine` / GMS Cronet when enabled, and extends the bypass to Cronet (`ConnectivityManagerWrapper$NetworkState`, `NetworkActiveNotifier`) and Media3/ExoPlayer (`NetworkTypeObserver`).
- **Keeps socket routing safe:** Never spoofs a fake `android.net.Network` object or `netId` (`getDefaultNetwork()` remains `null` and `getDefaultNetId()` stays `-1`), avoiding `network.bindSocket()` `ENETUNREACH` errors while sockets continue using the OS kernel default route.
- **Preserves normal network behavior:** When a real Wi-Fi or cellular network is connected, original connectivity and metered-network detection run untouched.
- **Runtime toggle in Morphe settings:** Can be enabled or disabled inside YouTube Music under **Settings → Morphe → Advanced → Bypass streaming offline check** (**스트리밍 오프라인 감지 우회**).

## Supported Versions

| YouTube Music version | Status |
| --- | --- |
| `9.51.51`, `9.50.51`, `9.35.54` | Verified (`9.35.54` matches current official Morphe Patches; all three validated with Morphe Desktop + SDK verification) |
| `9.44.56`, `9.40.51`, `9.15.51` | Experimental |
| Any other version | Experimental (fingerprints may not match) |

Always use an unmodified stock APK for the best results.

## How to Use

> [!TIP]
> **Recommended:** Apply this patch **together with the official [Morphe Patches](https://morphe.software/)** (using Expert mode in Morphe Manager) rather than standalone. Combining them provides the in-app runtime toggle (**Settings → Morphe → Advanced**) as well as official Morphe features such as GMSCore support, stream spoofing, ad blocking, and background playback.

### Option A: Add GitHub Source in Morphe Manager (Recommended)

Click the button below, or manually add `https://github.com/carotinoid/ignore-connectivity-check` in **Morphe Manager → Sources → `+`**:

<a href="https://morphe.software/add-source?github=carotinoid/ignore-connectivity-check">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

### Option B: Load a Locally Built `.mpp` Bundle

1. Build the bundle locally (see [Building Locally](#building-locally)) and copy `patches/build/libs/patches-*.mpp` to your Android device.
2. Open **Morphe Manager → Sources → `+`** and select the local `.mpp` file.

### Applying Alongside Official Morphe Patches (Recommended)

Using this patch alongside the official Morphe Patches is **strongly recommended**. Because Simple mode only allows one patch source per app, enable **Expert mode** to combine both sources in a single pass:

1. Open **Morphe Manager → Settings → Patching** and enable **Expert mode**.
2. Select **YouTube Music** and provide an unmodified stock APK matching a supported version.
3. Under the **Morphe Patches** tab, keep your desired official patches selected.
4. Switch to the **Ignore Connectivity Check Patches** tab and enable **Bypass reverse tethering offline check**.
5. Confirm the multi-source prompt and patch the APK.

### In-App Toggle

When applied alongside official Morphe Patches (including the Settings patch), you can turn the bypass on or off inside YouTube Music:

- **Settings → Morphe → Advanced → Bypass streaming offline check** (Korean: **스트리밍 오프라인 감지 우회**; enabled by default).
- The setting is stored in Morphe's `morphe_prefs` and read at app startup; **restart YouTube Music** after changing it so Cronet and Media3 also pick up the new state.
- When switched off, YouTube Music's default Android connectivity checks run across all layers.
- When applied standalone without official Morphe Patches (or if the Settings patch is missing), no toggle is shown and the bypass stays permanently enabled with no error.
- If the APK is already Morphe-patched, the toggle is merged directly into the existing Morphe settings.

## Patches List

<!-- PATCHES_START -->
> **[v1.1.2](https://github.com/carotinoid/ignore-connectivity-check/releases/tag/v1.1.2)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`main`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**1 patch** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**YouTube Music**](PATCHES.md#youtube-music-comgoogleandroidappsyoutubemusic) | 1 | `9.51.51`, `9.50.51`, `experimental 9.44.56`, `experimental 9.40.51`, `9.35.54`, `experimental 9.15.51` | [`com.google.android.apps.youtube.music`](https://play.google.com/store/apps/details?id=com.google.android.apps.youtube.music) |
<!-- PATCHES_END -->

## Architecture: Layer-Separated Bypass

Instead of spoofing a fake global `android.net.Network` object—which causes Cronet and ExoPlayer to fail with `ENETUNREACH` when calling `network.bindSocket()` against a non-existent kernel `netId`—this patch leaves Android framework APIs and Cronet's `Network` / `netId` binding (`getDefaultNetwork()`, `getDefaultNetId()`) untouched, and only overrides offline state reporting across the four layers below when enabled:

| Layer & Target | Patched Behavior When Offline (`Network` / `NetworkInfo` Missing or Disconnected) | Behavior When Normally Connected |
| --- | --- | --- |
| **App `NetworkStatus`**: `isConnected()` / `isConnectedOrConnecting()` | Returns `true` | Returns `true` |
| **App `NetworkStatus`**: `getConnectionType()` | Returns `3` (`CONNECTION_TYPE_WIFI`, unmetered) instead of `2` (`OFFLINE`) | Unchanged (preserves real Wi-Fi / cellular type) |
| **App `NetworkStatus`**: `getDetailedNetworkType(NetworkInfo)` | Returns `117` (`DETAILED_NETWORK_TYPE_WIFI`) instead of `123` (`DISCONNECTED`) | Unchanged |
| **App `NetworkStatus`**: `isActiveNetworkMetered()` | Returns `false` (unmetered, avoiding AOSP's `true` default when no network is active) | Unchanged (preserves real metered detection) |
| **App `NetworkStatus`**: `isNetworkType(int)` | Returns `true` for `TYPE_WIFI (1)` and `false` for other types | Unchanged |
| **Cronet Provider Selection**: `HttpEngineNativeProvider`, `PlayServicesCronetProvider`, GMS Cronet loader | Returns `false` when bypass is enabled so YouTube Music uses its bundled `libcronet.*.so` instead of out-of-DEX OS `HttpEngine` / GMS Dynamite Cronet | Uses bundled `libcronet.*.so` (falls back to OS/GMS when bypass is disabled) |
| **Cronet `ConnectivityManagerWrapper$NetworkState`**: `isConnected()`, `getConnectionType()`, `getConnectionSubtype()` | When raw `mConnected == false`, reports `true`, `2` (`CONNECTION_WIFI`), and `0` (`SUBTYPE_UNKNOWN`) while keeping `getDefaultNetwork() == null` / `getDefaultNetId() == -1` | Unchanged (preserves real connection type and subtype) |
| **Cronet `NetworkActiveNotifier`**: `isDefaultNetworkActive()` | Returns `true` when `getActiveNetwork() == null` so Cronet does not defer network work | Unchanged (preserves real radio-idle detection) |
| **Media3 `NetworkTypeObserver`**: `updateNetworkType(int)` | Remaps `1` (`NETWORK_TYPE_OFFLINE`) to `2` (`NETWORK_TYPE_WIFI`) before updating `DefaultBandwidthMeter` and `MediaMetricsListener` | Unchanged (preserves real Wi-Fi / cellular / Ethernet types) |
| **Official Morphe Extensions** *(optional, in `finalize`)*: `Utils.getNetworkType()`, `NetworkReconnect.isOnline()` | Returns `NetworkType.OTHER` (so `Utils.isNetworkConnected()` is `true` for `SpoofVideoStreamsPatch`, `PoTokenManager`, `BotGuardManager`, `JavaScriptManager`, and SponsorBlock) and `true` for `NetworkReconnect.isOnline()` | Unchanged (preserves real `MOBILE` / `OTHER` detection) |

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
| `PatchException: Failed to match the fingerprint` | Modified/repacked APK or major YouTube Music refactor | Use an unmodified stock APK matching a supported version, or re-inspect target classes with JADX |
| Feed loads, but playback still stalls or fails | DNS or kernel routing issue in the reverse tethering tunnel, or bypass toggle is off | Confirm **Settings → Morphe → Advanced → Bypass streaming offline check** is on, restart the app, and check `adb logcat` for `Cronet`, `UnknownHostException`, or `ENETUNREACH` |
| Package conflict during installation | Signature mismatch with Play Store YouTube Music | Uninstall the stock app first (or enable GMSCore/package-rename patch for non-root installs; use Root Mount on rooted devices) |

## Developer & Release Guide

For Morphe template development workflow, semantic-release setup, release signing keys, and issue triage instructions, see [guide.md](guide.md).

## License

Ignore Connectivity Check Patches is licensed under the [GNU General Public License v3.0](LICENSE). See [NOTICE](NOTICE) for Morphe project attribution and naming guidelines.
