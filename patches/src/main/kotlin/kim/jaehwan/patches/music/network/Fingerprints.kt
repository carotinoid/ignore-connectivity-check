package kim.jaehwan.patches.music.network

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal const val CONNECTION_TYPE_NONE = 2
internal const val CONNECTION_TYPE_WIFI = 3
internal const val CONNECTION_TYPE_WIFI_METERED = 10

internal const val DETAILED_NETWORK_TYPE_WIFI = 117
internal const val DETAILED_NETWORK_TYPE_DISCONNECTED = 123

// Cronet org.chromium.net.ConnectionType / ConnectionSubtype constants
internal const val CRONET_CONNECTION_TYPE_WIFI = 2
internal const val CRONET_CONNECTION_TYPE_NONE = 6
internal const val CRONET_CONNECTION_SUBTYPE_UNKNOWN = 0
internal const val CRONET_CONNECTION_SUBTYPE_NONE = 1

// Media3 / ExoPlayer C.NETWORK_TYPE_* constants
internal const val MEDIA3_NETWORK_TYPE_OFFLINE = 1
internal const val MEDIA3_NETWORK_TYPE_WIFI = 2

/**
 * Matches YouTube Music's `Application.onCreate()` to initialize the runtime settings extension.
 */
internal object YouTubeMusicApplicationInitFingerprint : Fingerprint(
    name = "onCreate",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("activity"),
    )
)

/**
 * Matches YouTube Music's `NetworkStatus.getDetailedNetworkType(NetworkInfo)` method.
 *
 * This method uniquely anchors the obfuscated `NetworkStatus` implementation class across
 * YouTube Music versions, allowing all sibling connectivity check methods in the same class
 * to be matched directly via `Fingerprint.match(classDef)`.
 */
internal object DetailedNetworkTypeFingerprint : Fingerprint(
    isStatic = false,
    returnType = "I",
    parameters = listOf("Landroid/net/NetworkInfo;"),
    filters = listOf(
        methodCall(smali = "Landroid/net/NetworkInfo;->isConnected()Z"),
        methodCall(smali = "Landroid/net/NetworkInfo;->getType()I"),
        methodCall(smali = "Landroid/net/NetworkInfo;->getSubtype()I"),
        literal(DETAILED_NETWORK_TYPE_WIFI),
        literal(DETAILED_NETWORK_TYPE_DISCONNECTED),
    )
)

/**
 * Matches `NetworkStatus.isConnectedOrConnecting()` inside the anchored `NetworkStatus` class.
 */
internal object IsConnectedOrConnectingFingerprint : Fingerprint(
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/net/NetworkInfo;->isConnectedOrConnecting()Z"),
    )
)

/**
 * Matches `NetworkStatus.isConnected()` inside the anchored `NetworkStatus` class.
 */
internal object IsConnectedFingerprint : Fingerprint(
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/net/NetworkInfo;->isConnected()Z"),
    )
)

/**
 * Matches `NetworkStatus.getConnectionType()` inside the anchored `NetworkStatus` class.
 *
 * Filter matches:
 * - [0]: `iget-object` reading the `NetworkProvider` field on `this`
 * - [1]: zero-arg call to `NetworkProvider.getActiveNetworkInfo()` returning `NetworkInfo`
 * - [2]: `move-result-object` storing the returned `NetworkInfo`
 * - [3]: `const` loading [CONNECTION_TYPE_NONE] (offline fallback)
 * - [4]: `NetworkInfo.getType()`
 * - [5]: call to `this.isActiveNetworkMetered()` (used to distinguish Wi-Fi unmetered vs metered)
 * - [6]: `const` loading [CONNECTION_TYPE_WIFI]
 * - [7]: `const` loading [CONNECTION_TYPE_WIFI_METERED]
 * - [8]: `NetworkInfo.getSubtype()`
 */
internal object ConnectionTypeFingerprint : Fingerprint(
    isStatic = false,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(parameters = listOf(), returnType = "Landroid/net/NetworkInfo;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, InstructionLocation.MatchAfterImmediately()),
        literal(CONNECTION_TYPE_NONE),
        methodCall(smali = "Landroid/net/NetworkInfo;->getType()I"),
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Z"),
        literal(CONNECTION_TYPE_WIFI, location = InstructionLocation.MatchAfterWithin(5)),
        literal(CONNECTION_TYPE_WIFI_METERED, location = InstructionLocation.MatchAfterWithin(5)),
        methodCall(smali = "Landroid/net/NetworkInfo;->getSubtype()I"),
    )
)

/**
 * Matches `NetworkStatus.isNetworkType(int)` inside the anchored `NetworkStatus` class
 * (called to check `TYPE_WIFI`, `TYPE_MOBILE`, `TYPE_ETHERNET`).
 *
 * Filter matches:
 * - [0]: zero-arg call to `NetworkProvider.getActiveNetworkInfo()`
 * - [1]: `move-result-object` storing the returned `NetworkInfo`
 * - [2]: `NetworkInfo.getType()`
 */
internal object IsNetworkTypeFingerprint : Fingerprint(
    isStatic = false,
    returnType = "Z",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(parameters = listOf(), returnType = "Landroid/net/NetworkInfo;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, InstructionLocation.MatchAfterImmediately()),
        methodCall(smali = "Landroid/net/NetworkInfo;->getType()I"),
    )
)

/**
 * Matches `org.chromium.net.ConnectivityManagerWrapper$NetworkState.isConnected()`.
 *
 * Anchors the Cronet `NetworkState` class and captures its `mConnected` boolean field
 * (`instructionMatches[0]`) so sibling methods can inspect the raw connection state
 * without being affected by the patched `isConnected()` return value.
 */
internal object CronetNetworkStateIsConnectedFingerprint : Fingerprint(
    definingClass = "Lorg/chromium/net/ConnectivityManagerWrapper\$NetworkState;",
    name = "isConnected",
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this"),
    )
)

/**
 * Matches `org.chromium.net.ConnectivityManagerWrapper$NetworkState.getConnectionType()`.
 */
internal object CronetNetworkStateConnectionTypeFingerprint : Fingerprint(
    name = "getConnectionType",
    isStatic = false,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        literal(CRONET_CONNECTION_TYPE_NONE),
    )
)

/**
 * Matches `org.chromium.net.ConnectivityManagerWrapper$NetworkState.getConnectionSubtype()`.
 */
internal object CronetNetworkStateConnectionSubtypeFingerprint : Fingerprint(
    name = "getConnectionSubtype",
    isStatic = false,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        literal(CRONET_CONNECTION_SUBTYPE_NONE),
    )
)

/**
 * Matches `org.chromium.net.NetworkActiveNotifier.isDefaultNetworkActive()`.
 *
 * Filter matches:
 * - [0]: `iget-object` reading `mConnectivityManager` on `this`
 * - [1]: `ConnectivityManager.isDefaultNetworkActive()`
 */
internal object CronetNetworkActiveNotifierFingerprint : Fingerprint(
    definingClass = "Lorg/chromium/net/NetworkActiveNotifier;",
    name = "isDefaultNetworkActive",
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/net/ConnectivityManager;",
        ),
        methodCall(smali = "Landroid/net/ConnectivityManager;->isDefaultNetworkActive()Z"),
    )
)

/**
 * Matches Media3 / ExoPlayer's `NetworkTypeObserver` connectivity-change runnable (`run()V`).
 *
 * Filter matches:
 * - [0]: `"connectivity"`
 * - [1]: `ConnectivityManager.getActiveNetworkInfo()`
 * - [2]: `NetworkInfo.isConnected()`
 * - [3]: `NetworkInfo.getType()`
 * - [4]: `NetworkInfo.getSubtype()`
 * - [5]: `"phone"`
 * - [6]: call to `NetworkTypeObserver.updateNetworkType(int)`
 * - [7]: `"android.net.conn.CONNECTIVITY_CHANGE"`
 */
internal object Media3NetworkTypeReceiverFingerprint : Fingerprint(
    name = "run",
    isStatic = false,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("connectivity"),
        methodCall(smali = "Landroid/net/ConnectivityManager;->getActiveNetworkInfo()Landroid/net/NetworkInfo;"),
        methodCall(smali = "Landroid/net/NetworkInfo;->isConnected()Z"),
        methodCall(smali = "Landroid/net/NetworkInfo;->getType()I"),
        methodCall(smali = "Landroid/net/NetworkInfo;->getSubtype()I"),
        string("phone"),
        methodCall(parameters = listOf("I"), returnType = "V"),
        string("android.net.conn.CONNECTIVITY_CHANGE"),
    )
)

/**
 * Matches `org.chromium.net.impl.HttpEngineNativeProvider.isEnabled()` and captures its
 * static availability helper (`instructionMatches[0]`, e.g. `HttpEngineNativeProvider.a()Z`)
 * which is also called by `NativeCronetProvider` to decide whether to delegate to OS `HttpEngine`.
 * Matching via `isEnabled()` avoids relying on `SdkExtensions.getExtensionVersion` directly,
 * which R8 outlines into `$$ExternalSyntheticApiModelOutline*` helpers.
 */
internal object HttpEngineNativeIsEnabledFingerprint : Fingerprint(
    definingClass = "Lorg/chromium/net/impl/HttpEngineNativeProvider;",
    name = "isEnabled",
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Z"),
    )
)

/**
 * Matches `com.google.android.gms.net.PlayServicesCronetProvider.isEnabled()`.
 */
internal object PlayServicesCronetIsEnabledFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/gms/net/PlayServicesCronetProvider;",
    name = "isEnabled",
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
)

/**
 * Anchors YouTube Music's obfuscated GMS Core Cronet loader helper class
 * (e.g. `Lsug;` in 9.35.54, `Lthn;` in 9.50.51, `Ltpu;` in 9.51.51).
 */
internal object GmsCronetLoaderErrorFingerprint : Fingerprint(
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/Throwable;"),
    filters = listOf(
        string("Unexpected error when loading Cronet from GMS Core"),
    )
)

/**
 * Matches the GMS Core Cronet availability check (`()Z`) inside the anchored loader helper class.
 */
internal object GmsCronetLoaderIsAvailableFingerprint : Fingerprint(
    isStatic = false,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/util/concurrent/Future;->isDone()Z"),
    )
)

/**
 * Optionally matches official Morphe's `Utils.getNetworkType()` (when combined with official
 * Morphe Patches). `Utils.isNetworkConnected()` delegates directly to this method and guards
 * `SpoofVideoStreamsPatch`, `StreamingDataRequest`, `PoTokenManager`, `BotGuardManager`,
 * `JavaScriptManager`, `VisitorIdRequester`, and SponsorBlock.
 *
 * Filter matches:
 * - [0]: `ConnectivityManager.getActiveNetworkInfo()`
 * - [1]: `move-result-object` storing the returned `NetworkInfo`
 * - [2]: `NetworkInfo.isConnected()`
 */
internal object MorpheUtilsGetNetworkTypeFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/shared/Utils;",
    name = "getNetworkType",
    isStatic = true,
    returnType = "Lapp/morphe/extension/shared/Utils\$NetworkType;",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/net/ConnectivityManager;->getActiveNetworkInfo()Landroid/net/NetworkInfo;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, InstructionLocation.MatchAfterImmediately()),
        methodCall(smali = "Landroid/net/NetworkInfo;->isConnected()Z"),
    )
)

/**
 * Optionally matches official Morphe's `NetworkReconnect.isOnline()`, which checks
 * `ConnectivityManager.getActiveNetwork()` and `NET_CAPABILITY_VALIDATED` directly.
 */
internal object MorpheNetworkReconnectIsOnlineFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/shared/requests/NetworkReconnect;",
    name = "isOnline",
    isStatic = true,
    returnType = "Z",
    parameters = listOf(),
)
