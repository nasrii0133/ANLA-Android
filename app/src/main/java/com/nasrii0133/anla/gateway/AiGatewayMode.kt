package com.nasrii0133.anla.gateway

/**
 * ANLA sunucu-yetkili AI analiz yürütme yolu modu (GATE 11: Legacy istemci AI kapatıldı).
 *
 * - [DISABLED]: Sunucu gateway etkinleştirilmediğinde fail-closed kapalı mod (0 doğrudan AI çağrısı).
 * - [EMULATOR]: Yalnızca DEBUG derlemelerinde yerel Firebase Functions Emulator testi için.
 * - [PRODUCTION_SERVER]: `europe-west1` üzerindeki Firebase Callable Cloud Functions gateway.
 */
enum class AiGatewayMode {
    DISABLED,
    EMULATOR,
    PRODUCTION_SERVER
}

data class GatewayEndpointConfig(
    val mode: AiGatewayMode = AiGatewayMode.DISABLED,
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
 * Release derlemelerinde yanlışlıkla yerel emülatör adresine veya etkinleştirilmemiş
 * sunucu yoluna yönlenmeyi engelleyen fail-closed mod çözümleyici.
 */
object AiGatewayModeResolver {

    fun resolveSafeConfig(
        requestedMode: AiGatewayMode,
        isDebugBuild: Boolean,
        productionServerEnabled: Boolean = false
    ): GatewayEndpointConfig {
        val safeMode = when (requestedMode) {
            AiGatewayMode.DISABLED -> AiGatewayMode.DISABLED
            AiGatewayMode.EMULATOR -> if (isDebugBuild) AiGatewayMode.EMULATOR else AiGatewayMode.DISABLED
            AiGatewayMode.PRODUCTION_SERVER -> if (productionServerEnabled) {
                AiGatewayMode.PRODUCTION_SERVER
            } else {
                AiGatewayMode.DISABLED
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
