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
    description = "Forces YouTube Music connectivity checks to report an online unmetered Wi-Fi state when ConnectivityManager has no active Network. Toggleable under Morphe -> Advanced settings."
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

        // 6. Add localized preference strings (English default + Korean) without decoding full strings.xml.
        resourceXml("res/values/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", TITLE_RES_NAME)
                text = "Bypass reverse tethering offline check"
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_ON_RES_NAME)
                text = "Report an online unmetered Wi-Fi state when no active Android network is registered."
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_OFF_RES_NAME)
                text = "Use YouTube Music\\'s default Android connectivity checks."
            }
        }

        resourceXml("res/values-ko/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", TITLE_RES_NAME)
                text = "리버스 테더링 오프라인 감지 우회"
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_ON_RES_NAME)
                text = "활성 Android 네트워크가 없을 때 온라인(비과금 Wi-Fi) 상태로 보고합니다."
            }
            strings.root.appendChild("string") {
                setAttribute("name", SUMMARY_OFF_RES_NAME)
                text = "YouTube Music의 기본 Android 네트워크 연결 감지를 사용합니다."
            }
        }

        // 7. Declare our SwitchPreference via Morphe's official add-on preferences file so
        //    official Morphe SettingsPatch merges it into Morphe -> Advanced (Misc) in finalize.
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
