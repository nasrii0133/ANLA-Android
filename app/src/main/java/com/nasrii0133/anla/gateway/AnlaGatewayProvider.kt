package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig

/**
 * ANLA güvenli gateway oluşturucu.
 *
 * - Normal kullanıcı derlemelerinde (`BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY == false`)
 *   mevcut `LEGACY_CLIENT` davranışı korunur ve canlı Cloud Functions istemcisi etkinleştirilmez.
 * - Yalnızca kontrollü internal test yapılandırmasında (`-PanlaInternalServerGateway=true`)
 *   `europe-west1` üzerindeki gerçek [FirebaseFunctionsSecureAnalysisGateway] oluşturulur.
 */
object AnlaGatewayProvider {

    fun resolveDefaultEndpointConfig(
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        internalServerGatewayEnabled: Boolean = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
    ): GatewayEndpointConfig {
        val requested = if (internalServerGatewayEnabled) {
            AiGatewayMode.PRODUCTION_SERVER
        } else {
            AiGatewayMode.LEGACY_CLIENT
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
            AiGatewayMode.LEGACY_CLIENT -> UnconfiguredServerAnalysisGateway()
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
