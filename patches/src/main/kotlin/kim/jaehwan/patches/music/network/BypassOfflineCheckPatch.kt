package kim.jaehwan.patches.music.network

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import kim.jaehwan.patches.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

@Suppress("unused")
val bypassOfflineCheckPatch = patch(
    name = "Bypass reverse tethering offline check",
    description = "Forces YouTube Music connectivity checks to report an online unmetered Wi-Fi state when ConnectivityManager has no active Network."
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        // 1. Anchor YouTube Music's central NetworkStatus implementation and replace its
        //    DISCONNECTED (123) fallback in getDetailedNetworkType(NetworkInfo) with WIFI (117).
        val networkStatusClassDef = DetailedNetworkTypeFingerprint.classDef
        DetailedNetworkTypeFingerprint.let { match ->
            val disconnectedMatch = match.instructionMatches.last()
            val register = disconnectedMatch.getInstruction<OneRegisterInstruction>().registerA
            match.method.replaceInstruction(
                disconnectedMatch.index,
                "const/16 v$register, $DETAILED_NETWORK_TYPE_WIFI"
            )
        }

        // 2. Force isConnectedOrConnecting() and isConnected() to always report online.
        IsConnectedOrConnectingFingerprint.match(networkStatusClassDef).method.returnEarly(true)
        IsConnectedFingerprint.match(networkStatusClassDef).method.returnEarly(true)

        // 3. Replace the OFFLINE (2) fallback in getConnectionType() with unmetered WIFI (3),
        //    and capture the NetworkProvider field/method plus isActiveNetworkMetered().
        val connectionTypeMatch = ConnectionTypeFingerprint.match(networkStatusClassDef)
        val providerField = connectionTypeMatch.instructionMatches[0].fieldReference
        val getActiveNetworkInfoMatch = connectionTypeMatch.instructionMatches[1]
        val getActiveNetworkInfoOp = getActiveNetworkInfoMatch.instruction.opcode.name
        val getActiveNetworkInfoMethod = getActiveNetworkInfoMatch.methodReference
        val offlineFallbackMatch = connectionTypeMatch.instructionMatches[2]
        val offlineRegister = offlineFallbackMatch.getInstruction<OneRegisterInstruction>().registerA
        connectionTypeMatch.method.replaceInstruction(
            offlineFallbackMatch.index,
            "const/4 v$offlineRegister, $CONNECTION_TYPE_WIFI"
        )

        // 4. Android's ConnectivityManager.isActiveNetworkMetered() returns true when no active
        //    Network is registered. Short-circuit to false (unmetered) when NetworkInfo is null
        //    while preserving normal metered detection when an active Network exists.
        val isActiveNetworkMeteredMethod = connectionTypeMatch.instructionMatches[4].getMethodCalled()
        isActiveNetworkMeteredMethod.addInstructions(
            0,
            """
                iget-object t0, p0, $providerField
                $getActiveNetworkInfoOp { t0 }, $getActiveNetworkInfoMethod
                move-result-object t0
                if-nez t0, :has_network
                const/4 t0, 0x0
                return t0
                :has_network
            """.trimIndent()
        )

        // 5. When NetworkInfo is null (reverse tethering), report TYPE_WIFI (1) as true and
        //    other network types as false so Wi-Fi-only streaming/download checks succeed.
        //    When NetworkInfo is non-null, fall through to the original check unchanged.
        val isNetworkTypeMatch = IsNetworkTypeFingerprint.match(networkStatusClassDef)
        val moveResultMatch = isNetworkTypeMatch.instructionMatches[1]
        val infoRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA
        isNetworkTypeMatch.method.addInstructions(
            moveResultMatch.index + 1,
            """
                if-nez v$infoRegister, :has_network
                const/4 t0, 0x1
                if-ne p1, t0, :not_wifi
                return t0
                :not_wifi
                const/4 t0, 0x0
                return t0
                :has_network
            """.trimIndent()
        )
    }
}
