package kim.jaehwan.patches.music.network

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patcher.xml.XmlElement
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import kim.jaehwan.patches.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_CLASS = "Lkim/jaehwan/extension/music/network/BypassOfflineCheckPatch;"
private const val ADD_ON_PREFERENCES_FILE_PATH = "morphe_addon_prefs.xml"
private const val MORPHE_ADVANCED_SCREEN_KEY = "morphe_advanced_screen"
private const val PREF_KEY = "kim_jaehwan_bypass_offline_check"

private const val TITLE_RES_NAME = "kim_jaehwan_bypass_offline_check_title"
private const val SUMMARY_ON_RES_NAME = "kim_jaehwan_bypass_offline_check_summary_on"
private const val SUMMARY_OFF_RES_NAME = "kim_jaehwan_bypass_offline_check_summary_off"

private val MORPHE_PREFS_FILES = arrayOf(
    "res/xml/morphe_prefs.xml",
    "res/xml/morphe_prefs_icons.xml",
    "res/xml/morphe_prefs_icons_bold.xml",
)

private fun nonRangeInvokeOpcode(opcode: Opcode): String = when (opcode) {
    Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE -> "invoke-interface"
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE -> "invoke-virtual"
    Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE -> "invoke-direct"
    Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE -> "invoke-super"
    else -> throw IllegalStateException("Unexpected invoke opcode for NetworkProvider: $opcode")
}

private fun XmlElement.findPreferenceByKey(key: String): XmlElement? {
    children.forEach { element ->
        val elementKey = element.attribute("android:key").orEmpty()
        if (elementKey == key || elementKey.startsWith("${key}_sort_by")) {
            return element
        }
        element.findPreferenceByKey(key)?.let { return it }
    }
    return null
}

private fun XmlElement.appendBypassSwitchPreference() {
    appendChild("SwitchPreference") {
        setAttribute("android:key", PREF_KEY)
        setAttribute("android:title", "@string/$TITLE_RES_NAME")
        setAttribute("android:summaryOn", "@string/$SUMMARY_ON_RES_NAME")
        setAttribute("android:summaryOff", "@string/$SUMMARY_OFF_RES_NAME")
        setAttribute("android:defaultValue", "true")
    }
}

@Suppress("unused")
val bypassOfflineCheckPatch = patch(
    name = "Bypass reverse tethering offline check",
    description = "Forces YouTube Music, bundled Cronet, Media3, and official Morphe extension connectivity checks to report an online unmetered Wi-Fi state when ConnectivityManager has no active Network, resolving offline blocks and ~10-second playback stalls. Toggleable under Morphe -> Advanced -> Bypass streaming offline check."
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    extendWith("extensions/extension.mpe")

    execute {
        // 0. Initialize the runtime settings controller in Application.onCreate() so the
        //    persisted toggle in "morphe_prefs" is loaded before connectivity checks execute.
        YouTubeMusicApplicationInitFingerprint.method.addInstructions(
            0,
            """
                move-object/from16 t0, p0
                invoke-static { t0 }, $EXTENSION_CLASS->initialize(Landroid/content/Context;)V
            """.trimIndent()
        )

        // 1. Anchor YouTube Music's central NetworkStatus implementation and short-circuit
        //    getDetailedNetworkType(NetworkInfo) to WIFI (117) when enabled and NetworkInfo
        //    is null or not connected, while preserving real network types when connected.
        val networkStatusClassDef = DetailedNetworkTypeFingerprint.classDef
        DetailedNetworkTypeFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :has_network
                move-object/from16 t0, p1
                if-eqz t0, :offline_wifi
                invoke-virtual { t0 }, Landroid/net/NetworkInfo;->isConnected()Z
                move-result t0
                if-nez t0, :has_network
                :offline_wifi
                const/16 t0, $DETAILED_NETWORK_TYPE_WIFI
                return t0
                :has_network
            """.trimIndent()
        )

        // 2. When enabled, force isConnectedOrConnecting() and isConnected() to report online.
        //    When disabled in settings, fall through to YouTube Music's original check.
        val forceOnlineGuard = """
            invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
            move-result t0
            if-eqz t0, :original
            const/4 t0, 0x1
            return t0
            :original
        """.trimIndent()
        IsConnectedOrConnectingFingerprint.match(networkStatusClassDef).method.addInstructions(0, forceOnlineGuard)
        IsConnectedFingerprint.match(networkStatusClassDef).method.addInstructions(0, forceOnlineGuard)

        // 3. Guard getConnectionType() right after retrieving active NetworkInfo so both null
        //    and stale disconnected NetworkInfo report unmetered WIFI (3) instead of OFFLINE (2),
        //    and capture the NetworkProvider field/method plus isActiveNetworkMetered().
        val connectionTypeMatch = ConnectionTypeFingerprint.match(networkStatusClassDef)
        val providerField = connectionTypeMatch.instructionMatches[0].fieldReference
        val getActiveNetworkInfoMatch = connectionTypeMatch.instructionMatches[1]
        val getActiveNetworkInfoOp = nonRangeInvokeOpcode(getActiveNetworkInfoMatch.instruction.opcode)
        val getActiveNetworkInfoMethod = getActiveNetworkInfoMatch.methodReference
        val connectionInfoMoveResult = connectionTypeMatch.instructionMatches[2]
        val connectionInfoRegister = connectionInfoMoveResult.getInstruction<OneRegisterInstruction>().registerA
        connectionTypeMatch.method.addInstructions(
            connectionInfoMoveResult.index + 1,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :has_network
                move-object/from16 t0, v$connectionInfoRegister
                if-eqz t0, :offline_wifi
                invoke-virtual { t0 }, Landroid/net/NetworkInfo;->isConnected()Z
                move-result t0
                if-nez t0, :has_network
                :offline_wifi
                const/4 t0, $CONNECTION_TYPE_WIFI
                return t0
                :has_network
            """.trimIndent()
        )

        // 4. Android's ConnectivityManager.isActiveNetworkMetered() returns true when no active
        //    Network is registered. Short-circuit to false (unmetered) when enabled and
        //    NetworkInfo is null or disconnected, preserving normal metered detection otherwise.
        val isActiveNetworkMeteredMethod = connectionTypeMatch.instructionMatches[5].getMethodCalled()
        isActiveNetworkMeteredMethod.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :has_network
                move-object/from16 t0, p0
                iget-object t0, t0, $providerField
                $getActiveNetworkInfoOp { t0 }, $getActiveNetworkInfoMethod
                move-result-object t0
                if-eqz t0, :unmetered
                invoke-virtual { t0 }, Landroid/net/NetworkInfo;->isConnected()Z
                move-result t0
                if-nez t0, :has_network
                :unmetered
                const/4 t0, 0x0
                return t0
                :has_network
            """.trimIndent()
        )

        // 5. When enabled and NetworkInfo is null or disconnected (reverse tethering), report
        //    TYPE_WIFI (1) as true and other network types as false so Wi-Fi-only checks succeed.
        //    When disabled or a connected NetworkInfo exists, fall through to original logic.
        val isNetworkTypeMatch = IsNetworkTypeFingerprint.match(networkStatusClassDef)
        val moveResultMatch = isNetworkTypeMatch.instructionMatches[1]
        val infoRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA
        isNetworkTypeMatch.method.addInstructions(
            moveResultMatch.index + 1,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :has_network
                move-object/from16 t0, v$infoRegister
                if-eqz t0, :offline_fallback
                invoke-virtual { t0 }, Landroid/net/NetworkInfo;->isConnected()Z
                move-result t0
                if-nez t0, :has_network
                :offline_fallback
                const/4 t0, 0x1
                move/from16 t1, p1
                if-ne t1, t0, :not_wifi
                return t0
                :not_wifi
                const/4 t0, 0x0
                return t0
                :has_network
            """.trimIndent()
        )

        // 6. Cronet NetworkState bypass: when Android has no active Network, Cronet builds a
        //    NetworkState with mConnected=false, causing native NetworkChangeNotifier::IsOffline()
        //    to report CONNECTION_NONE (6) and abort/stall mid-stream retries, QUIC->TCP fallbacks,
        //    and DNS re-resolutions around ~10s into playback. Override only the state getters when
        //    mConnected is false while leaving getDefaultNetwork()/getDefaultNetId() untouched so
        //    Cronet keeps defaultNetId=-1 and never calls network.bindSocket() on a fake netId.
        val cronetNetworkStateClassDef = CronetNetworkStateIsConnectedFingerprint.classDef
        val cronetConnectedField = CronetNetworkStateIsConnectedFingerprint.instructionMatches[0].fieldReference
        CronetNetworkStateConnectionTypeFingerprint.match(cronetNetworkStateClassDef).method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :original
                move-object/from16 t0, p0
                iget-boolean t0, t0, $cronetConnectedField
                if-nez t0, :original
                const/4 t0, $CRONET_CONNECTION_TYPE_WIFI
                return t0
                :original
            """.trimIndent()
        )
        CronetNetworkStateConnectionSubtypeFingerprint.match(cronetNetworkStateClassDef).method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :original
                move-object/from16 t0, p0
                iget-boolean t0, t0, $cronetConnectedField
                if-nez t0, :original
                const/4 t0, $CRONET_CONNECTION_SUBTYPE_UNKNOWN
                return t0
                :original
            """.trimIndent()
        )
        CronetNetworkStateIsConnectedFingerprint.method.addInstructions(0, forceOnlineGuard)

        // 7. Cronet NetworkActiveNotifier bypass: when no active Android Network is registered,
        //    report the default network as active so Cronet does not defer/stall network activity.
        val cronetActiveCmField = CronetNetworkActiveNotifierFingerprint.instructionMatches[0].fieldReference
        CronetNetworkActiveNotifierFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :original
                move-object/from16 t0, p0
                iget-object t0, t0, $cronetActiveCmField
                if-eqz t0, :force_active
                invoke-virtual { t0 }, Landroid/net/ConnectivityManager;->getActiveNetwork()Landroid/net/Network;
                move-result-object t0
                if-eqz t0, :force_active
                goto :original
                :force_active
                const/4 t0, 0x1
                return t0
                :original
            """.trimIndent()
        )

        // 8. Media3 / ExoPlayer NetworkTypeObserver bypass: Media3 queries ConnectivityManager
        //    directly on CONNECTIVITY_CHANGE and reports NETWORK_TYPE_OFFLINE (1) to
        //    DefaultBandwidthMeter and MediaMetricsListener. Remap NETWORK_TYPE_OFFLINE (1) to
        //    NETWORK_TYPE_WIFI (2) when enabled while leaving all real network types untouched.
        val media3UpdateNetworkTypeMethod = Media3NetworkTypeReceiverFingerprint.instructionMatches[6].getMethodCalled()
        media3UpdateNetworkTypeMethod.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :original
                const/4 t0, $MEDIA3_NETWORK_TYPE_OFFLINE
                move/from16 t1, p1
                if-ne t1, t0, :original
                const/4 t0, $MEDIA3_NETWORK_TYPE_WIFI
                move/from16 p1, t0
                :original
            """.trimIndent()
        )

        // 9. Prefer YouTube Music's app-packaged native Cronet provider (libcronet.*.so) when
        //    enabled so Android OS HttpEngine and GMS Dynamite Cronet do not bypass our patched
        //    org.chromium.net.ConnectivityManagerWrapper$NetworkState and NetworkActiveNotifier.
        val forceDisableWhenBypassEnabled = """
            invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
            move-result t0
            if-eqz t0, :original
            const/4 t0, 0x0
            return t0
            :original
        """.trimIndent()
        HttpEngineNativeIsEnabledFingerprint.matchOrNull()?.instructionMatches?.get(0)?.getMethodCalled()?.addInstructions(
            0,
            forceDisableWhenBypassEnabled
        )
        PlayServicesCronetIsEnabledFingerprint.matchOrNull()?.method?.addInstructions(0, forceDisableWhenBypassEnabled)
        GmsCronetLoaderErrorFingerprint.matchOrNull()?.classDef?.let { loaderClassDef ->
            GmsCronetLoaderIsAvailableFingerprint.matchOrNull(loaderClassDef)?.method?.addInstructions(
                0,
                forceDisableWhenBypassEnabled
            )
        }

        // 10. Add localized preference strings (English default + Korean) without decoding full strings.xml.
        resourceXml("res/values/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", TITLE_RES_NAME)
                text = "Bypass streaming offline check"
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_ON_RES_NAME)
                text = "Report an online unmetered Wi-Fi state across app, Cronet, Media3, and Morphe layers when no active Android network is registered. Helps resolve playback stalling around 10 seconds over reverse tethering."
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_OFF_RES_NAME)
                text = "Use YouTube Music\\'s default Android connectivity checks. Reverse tethering may trigger offline blocks or playback stalling around 10 seconds."
            }
        }

        resourceXml("res/values-ko/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", TITLE_RES_NAME)
                text = "스트리밍 오프라인 감지 우회"
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_ON_RES_NAME)
                text = "활성 Android 네트워크가 없을 때도 앱·Cronet·Media3·Morphe 확장을 온라인(비과금 Wi-Fi) 상태로 보고합니다. 리버스 테더링 환경에서 재생이 10초 부근에서 멈추는 현상을 해결할 수 있습니다."
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_OFF_RES_NAME)
                text = "YouTube Music의 기본 Android 네트워크 연결 감지를 사용합니다. 리버스 테더링 환경에서는 오프라인 차단이나 10초 부근 재생 멈춤이 발생할 수 있습니다."
            }
        }

        // 11. Declare our SwitchPreference via Morphe's official add-on preferences file so
        //     official Morphe SettingsPatch merges it into Morphe -> Advanced (Misc) in finalize.
        val addonFile = resourceFile(ADD_ON_PREFERENCES_FILE_PATH, false)
        if (!addonFile.exists()) {
            addonFile.parentFile?.mkdirs()
            addonFile.writeText(
                """<morphe-add-on-preferences xmlns:android="http://schemas.android.com/apk/res/android"/>"""
            )
        }
        resourceXml(ADD_ON_PREFERENCES_FILE_PATH).use { xml ->
            xml.root.appendChild("screen") {
                setAttribute("key", MORPHE_ADVANCED_SCREEN_KEY)
                appendBypassSwitchPreference()
            }
        }
    }

    finalize {
        // Patch official Morphe extension connectivity checks after all patches have merged their
        // extensions. Without this, Morphe's Utils.isNetworkConnected() returns false under reverse
        // tethering, causing SpoofVideoStreamsPatch, StreamingDataRequest, PoTokenManager,
        // BotGuardManager, and JavaScriptManager to silently abort and fall back to unspoofed
        // streams that stall around ~10 seconds.
        MorpheUtilsGetNetworkTypeFingerprint.matchOrNull()?.let { match ->
            val moveResultMatch = match.instructionMatches[1]
            val infoRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA
            match.method.addInstructions(
                moveResultMatch.index + 1,
                """
                    invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                    move-result t0
                    if-eqz t0, :has_network
                    move-object/from16 t0, v$infoRegister
                    if-eqz t0, :offline_other
                    invoke-virtual { t0 }, Landroid/net/NetworkInfo;->isConnected()Z
                    move-result t0
                    if-nez t0, :has_network
                    :offline_other
                    sget-object t0, Lapp/morphe/extension/shared/Utils${'$'}NetworkType;->OTHER:Lapp/morphe/extension/shared/Utils${'$'}NetworkType;
                    return-object t0
                    :has_network
                """.trimIndent()
            )
        }

        MorpheNetworkReconnectIsOnlineFingerprint.matchOrNull()?.method?.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->isBypassEnabled()Z
                move-result t0
                if-eqz t0, :original
                const/4 t0, 0x1
                return t0
                :original
            """.trimIndent()
        )

        val addonFile = resourceFile(ADD_ON_PREFERENCES_FILE_PATH, false)
        if (!addonFile.exists()) {
            // Official Morphe SettingsPatch already merged and removed morphe_addon_prefs.xml.
            return@finalize
        }

        // Inspect whether Morphe Settings XML exists and is already populated:
        // - Missing: standalone patch without official Morphe Settings -> remove leftover declaration.
        // - Present but empty: combined single-pass run where official SettingsPatch.finalize has not
        //   run yet -> leave morphe_addon_prefs.xml intact for official SettingsPatch to merge.
        // - Present and already populated (e.g., patching an already-Morphe-patched APK in a second pass):
        //   merge our SwitchPreference directly into all morphe_prefs*.xml variants and remove declaration.
        val basePrefs = resourceXmlOrNull("res/xml/morphe_prefs.xml")
        if (basePrefs == null) {
            addonFile.delete()
            return@finalize
        }

        val alreadyPopulated = basePrefs.use { xml ->
            xml.elements("PreferenceScreen").firstOrNull()?.findPreferenceByKey(MORPHE_ADVANCED_SCREEN_KEY) != null
        }
        if (!alreadyPopulated) {
            return@finalize
        }

        MORPHE_PREFS_FILES.forEach { prefsPath ->
            resourceXmlOrNull(prefsPath)?.use { xml ->
                val rootScreen = xml.elements("PreferenceScreen").firstOrNull() ?: return@use
                if (rootScreen.findPreferenceByKey(PREF_KEY) != null) {
                    return@use
                }
                val targetScreen = rootScreen.findPreferenceByKey(MORPHE_ADVANCED_SCREEN_KEY) ?: rootScreen
                targetScreen.appendBypassSwitchPreference()
            }
        }
        addonFile.delete()
    }
}
