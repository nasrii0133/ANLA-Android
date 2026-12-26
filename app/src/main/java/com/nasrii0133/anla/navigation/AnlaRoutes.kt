package com.nasrii0133.anla.navigation

object AnlaRoutes {
    // 4 ana alt gezinme hedefi
    const val HOME = "home"
    const val SCAN = "scan"
    const val DOCUMENTS = "documents"
    const val PROFILE = "profile"

    // Tam ekran özellik ve detay hedefleri (alt gezinme gizlenir)
    const val ANALYSIS = "analysis"
    const val HISTORY_DETAIL_ARG = "historyId"
    const val HISTORY_DETAIL = "history_detail/{$HISTORY_DETAIL_ARG}"
    const val DOCUMENT_CHAT = "document_chat"

    fun historyDetail(historyId: Long): String = "history_detail/$historyId"
    const val COMPARISON = "comparison"
    const val SETTINGS = "settings"
    const val INTERNAL_GATEWAY_DIAGNOSTICS = "internal_gateway_diagnostics"
    const val PRIVACY = "privacy"
    const val PREMIUM = "premium"
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val FORGOT_PASSWORD = "forgot_password"
    const val EMAIL_VERIFICATION = "email_verification"

    val bottomBarRoutes: Set<String> = setOf(
        HOME,
        SCAN,
        DOCUMENTS,
        PROFILE
    )

    fun shouldShowBottomBar(route: String?): Boolean {
        return route != null && route in bottomBarRoutes
    }
}
