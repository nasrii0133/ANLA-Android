package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig

/**
 * ANLA güvenli sunucu-yetkili gateway oluşturucu (GATE 11: yalnızca sunucu yolu).
 *
 * - `BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY == false` iken [AiGatewayMode.DISABLED]
 *   seçilir ve [UnconfiguredServerAnalysisGateway] ile fail-closed davranılır
 *   (doğrudan istemci AI SDK veya alternatif fallback yolu yoktur).
 * - `BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY == true` iken `europe-west1` üzerindeki
 *   gerçek [FirebaseFunctionsSecureAnalysisGateway] oluşturulur.
 */
object AnlaGatewayProvider {

    fun resolveDefaultEndpointConfig(
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        internalServerGatewayEnabled: Boolean = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
    ): GatewayEndpointConfig {
        val requested = if (internalServerGatewayEnabled) {
            AiGatewayMode.PRODUCTION_SERVER
        } else {
            AiGatewayMode.DISABLED
        }
        return AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = requested,
            isDebugBuild = isDebugBuild,
            productionServerEnabled = internalServerGatewayEnabled
        )
    }

    fun createDefaultGateway(
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        internalServerGatewayEnabled: Boolean = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
    ): SecureAnalysisGateway {
        val config = resolveDefaultEndpointConfig(
            isDebugBuild = isDebugBuild,
            internalServerGatewayEnabled = internalServerGatewayEnabled
        )
        return createForConfig(config = config, isDebugBuild = isDebugBuild)
    }

    fun createForConfig(
        config: GatewayEndpointConfig,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): SecureAnalysisGateway {
        return when (config.mode) {
            AiGatewayMode.DISABLED -> UnconfiguredServerAnalysisGateway()
            AiGatewayMode.EMULATOR -> {
                if (!isDebugBuild || !config.isEmulatorConfigured) {
                    UnconfiguredServerAnalysisGateway()
                } else {
                    FirebaseFunctionsSecureAnalysisGateway(
                        endpointConfig = config,
                        isDebugBuild = true
                    )
                }
            }
            AiGatewayMode.PRODUCTION_SERVER -> {
                val safeProdConfig = config.copy(
                    region = GatewayEndpointConfig.DEFAULT_REGION,
                    emulatorHost = null,
                    emulatorPort = null
                )
                FirebaseFunctionsSecureAnalysisGateway(
                    endpointConfig = safeProdConfig,
                    isDebugBuild = false
                )
            }
        }
    }
}
