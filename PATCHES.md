# Patches

> Generated from `patches-list.json` — **v1.1.2** (`main`) · **1 patch** across **1 app** · back to [README](README.md)

---

## YouTube Music (com.google.android.apps.youtube.music)

**Supported versions:** `9.51.51` `9.50.51` `experimental 9.44.56` `experimental 9.40.51` `9.35.54` `experimental 9.15.51`

| Patch | Details |
|---|---|
| **Bypass reverse tethering offline check** | Forces YouTube Music, bundled Cronet, Media3, and official Morphe extension connectivity checks to report an online unmetered Wi-Fi state when ConnectivityManager has no active Network, resolving offline blocks and ~10-second playback stalls. Toggleable under Morphe -&gt; Advanced -&gt; Bypass streaming offline check. |

---
