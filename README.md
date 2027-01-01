# Ignore Connectivity Check Patches

Custom Morphe patch bundle for YouTube Music (`com.google.android.apps.youtube.music`) to bypass offline connectivity checks in routing-based reverse tethering environments where Android `ConnectivityManager` has no active `Network` object.

## About

In kernel-routing-based reverse tethering environments, TCP/UDP traffic works normally over the OS default routing table, but Android's `ConnectivityManager.getActiveNetwork()` / `getActiveNetworkInfo()` returns `null`. YouTube Music interprets this as offline and blocks feed loading and streaming.

This patch bypasses YouTube Music's internal `NetworkStatus` wrapper methods at the bytecode level—without spoofing global `android.net.Network` objects—so Cronet/ExoPlayer sockets continue using the OS routing table without `bindSocket()` failures while YouTube Music recognizes the device as online on an unmetered Wi-Fi connection.

### How to use these patches

Click the button below, or manually add this repository URL to Morphe Manager: https://github.com/carotinoid/ignore-connectivity-check

<a href="https://morphe.software/add-source?github=carotinoid/ignore-connectivity-check">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

To apply this patch alongside official Morphe Patches, enable **Expert mode** in Morphe Manager (`Settings -> Patching -> Expert mode`), select YouTube Music, and enable **Bypass reverse tethering offline check** under this source tab.

## Patches list

<!-- PATCHES_START -->

<!-- Do not modify this section by hand. The patch list is generated when release.yml creates a new release. -->

#### A list of your patches will automatically be shown here after your first patches release is created.

<!-- PATCHES_END -->

### Building locally

- Run `./gradlew buildAndroid`
- The built patch bundle `.mpp` file is output to `patches/build/libs/patches-*.mpp`
- Validate against an APK using [Morphe Desktop](https://github.com/MorpheApp/morphe-desktop):

```bash
java -jar morphe-desktop.jar patch --validate -p patches/build/libs/patches-*.mpp target-ytm.apk
```

See the [Morphe documentation](https://github.com/MorpheApp/morphe-documentation) for more information.

## License

Ignore Connectivity Check Patches are licensed under the [GNU General Public License v3.0](LICENSE).
