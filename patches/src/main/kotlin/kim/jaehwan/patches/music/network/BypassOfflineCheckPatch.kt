package kim.jaehwan.patches.music.network

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import kim.jaehwan.patches.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private fun nonRangeInvokeOpcode(opcode: Opcode): String = when (opcode) {
    Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE -> "invoke-interface"
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE -> "invoke-virtual"
    Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE -> "invoke-direct"
    Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE -> "invoke-super"
    else -> throw IllegalStateException("Unexpected invoke opcode for NetworkProvider: $opcode")
}

@Suppress("unused")
val bypassOfflineCheckPatch = patch(
    name = "Bypass reverse tethering offline check",
    description = "Forces YouTube Music connectivity checks to report an online unmetered Wi-Fi state when ConnectivityManager has no active Network."
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        // 1. Anchor YouTube Music's central NetworkStatus implementation and short-circuit
        //    getDetailedNetworkType(NetworkInfo) to WIFI (117) whenever NetworkInfo is null
        //    or not connected, while preserving real network types when connected.
        val networkStatusClassDef = DetailedNetworkTypeFingerprint.classDef
        DetailedNetworkTypeFingerprint.method.addInstructions(
            0,
            """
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

        // 2. Force isConnectedOrConnecting() and isConnected() to always report online.
        IsConnectedOrConnectingFingerprint.match(networkStatusClassDef).method.returnEarly(true)
        IsConnectedFingerprint.match(networkStatusClassDef).method.returnEarly(true)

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
        //    Network is registered. Short-circuit to false (unmetered) when NetworkInfo is null
        //    or disconnected, while preserving normal metered detection when connected.
        val isActiveNetworkMeteredMethod = connectionTypeMatch.instructionMatches[5].getMethodCalled()
        isActiveNetworkMeteredMethod.addInstructions(
            0,
            """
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

        // 5. When NetworkInfo is null or disconnected (reverse tethering), report TYPE_WIFI (1)
        //    as true and other network types as false so Wi-Fi-only checks succeed.
        //    When a connected NetworkInfo exists, fall through to the original check unchanged.
        val isNetworkTypeMatch = IsNetworkTypeFingerprint.match(networkStatusClassDef)
        val moveResultMatch = isNetworkTypeMatch.instructionMatches[1]
        val infoRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA
        isNetworkTypeMatch.method.addInstructions(
            moveResultMatch.index + 1,
            """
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
    }
}
