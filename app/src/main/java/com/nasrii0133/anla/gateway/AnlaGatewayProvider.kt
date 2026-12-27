package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig

/**
 * ANLA güvenli sunucu-yetkili gateway oluşturucu (GATE 12: production default server gateway).
 *
 * - Varsayılan üretim ve kapalı test derlemelerinde (`BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY == true`)
 *   `europe-west1` üzerindeki gerçek [FirebaseFunctionsSecureAnalysisGateway] oluşturulur.
 * - Bayrak açıkça kapatılırsa (`false`) [AiGatewayMode.DISABLED] seçilir ve
 *   [UnconfiguredServerAnalysisGateway] ile fail-closed davranılır.
 * - Release derlemelerinde (`isDebugBuild == false`) yerel emülatör yönlendirmesi kesinlikle yasaktır.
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
