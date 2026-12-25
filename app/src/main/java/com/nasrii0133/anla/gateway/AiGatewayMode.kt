package com.nasrii0133.anla.gateway

/**
 * ANLA AI analiz yürütme yolu geçiş bayrağı (Faz 5.5 hazırlık).
 *
 * - [LEGACY_CLIENT]: Mevcut çalışan Firebase AI Logic istemci yolu (varsayılan; kapalı test korunur).
 * - [EMULATOR]: Yalnızca DEBUG derlemelerinde yerel Firebase Functions Emulator testi için.
 * - [PRODUCTION_SERVER]: Faz 5.6 kullanıcı onayı ve Blaze deploy sonrası sunucu yetkili gateway.
 */
enum class AiGatewayMode {
    LEGACY_CLIENT,
    EMULATOR,
    PRODUCTION_SERVER
}

data class GatewayEndpointConfig(
    val mode: AiGatewayMode = AiGatewayMode.LEGACY_CLIENT,
    val region: String = DEFAULT_REGION,
    val callableTimeoutMillis: Long = DEFAULT_CALLABLE_TIMEOUT_MS,
    val emulatorHost: String? = null,
    val emulatorPort: Int? = null
) {
    val isEmulatorConfigured: Boolean
        get() = mode == AiGatewayMode.EMULATOR && !emulatorHost.isNullOrBlank() && (emulatorPort ?: 0) > 0

    companion object {
        const val DEFAULT_REGION: String = "europe-west1"
        /**
         * Sunucu timeout hizalaması:
         * providerTimeoutMs (50s) < Cloud Function timeout (60s) < Android callable timeout (65s) < Reservation TTL (90s)
         */
        const val DEFAULT_CALLABLE_TIMEOUT_MS: Long = 65_000L
        const val ANDROID_EMULATOR_LOOPBACK_HOST: String = "10.0.2.2"
        const val DEFAULT_FUNCTIONS_EMULATOR_PORT: Int = 5001
    }
}

/**
 * Release derlemelerinde yanlışlıkla yerel emülatör adresine veya doğrulanmamış
 * sunucu yoluna yönlenmeyi engelleyen güvenli mod çözümleyici.
 */
object AiGatewayModeResolver {

    fun resolveSafeConfig(
        requestedMode: AiGatewayMode,
        isDebugBuild: Boolean,
        productionServerEnabled: Boolean = false
    ): GatewayEndpointConfig {
        val safeMode = when (requestedMode) {
            AiGatewayMode.LEGACY_CLIENT -> AiGatewayMode.LEGACY_CLIENT
            AiGatewayMode.EMULATOR -> if (isDebugBuild) AiGatewayMode.EMULATOR else AiGatewayMode.LEGACY_CLIENT
            AiGatewayMode.PRODUCTION_SERVER -> if (productionServerEnabled) {
                AiGatewayMode.PRODUCTION_SERVER
            } else {
                AiGatewayMode.LEGACY_CLIENT
            }
        }

        return if (safeMode == AiGatewayMode.EMULATOR) {
            GatewayEndpointConfig(
                mode = AiGatewayMode.EMULATOR,
                region = GatewayEndpointConfig.DEFAULT_REGION,
                callableTimeoutMillis = GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS,
                emulatorHost = GatewayEndpointConfig.ANDROID_EMULATOR_LOOPBACK_HOST,
                emulatorPort = GatewayEndpointConfig.DEFAULT_FUNCTIONS_EMULATOR_PORT
            )
        } else {
            GatewayEndpointConfig(
                mode = safeMode,
                region = GatewayEndpointConfig.DEFAULT_REGION,
                callableTimeoutMillis = GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS,
                emulatorHost = null,
                emulatorPort = null
            )
        }
    }
}
