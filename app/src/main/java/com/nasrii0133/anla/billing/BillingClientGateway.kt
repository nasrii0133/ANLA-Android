package com.nasrii0133.anla.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * Google Play Billing Library istemcisini test edilebilir ve DI uyumlu hâle getiren soyutlama.
 *
 * Güvenlik prensibi:
 * - İstemci katmanı asla tek başına premium yetki vermez ve satın almayı tek başına
 *   otorite olarak onaylamaz (`acknowledgePurchase` sunucu tarafında Google Play Developer API
 *   üzerinden gerçekleştirilir).
 */
interface BillingClientGateway {
    val connectionState: StateFlow<BillingConnectionState>
    val purchaseUpdates: Flow<BillingPurchaseUpdateEvent>

    suspend fun ensureConnected(): BillingConnectionState
    suspend fun querySubscriptionProducts(productIds: List<String>): BillingProductsQueryResult
    suspend fun queryActiveSubscriptionPurchases(): BillingPurchasesQueryResult
    fun launchSubscriptionPurchase(
        activity: Activity,
        request: LaunchSubscriptionPurchaseRequest
    ): BillingLaunchResult

    fun disconnect()
}

object BillingAccountHashHelper {
    private const val SALT_PREFIX = "anla_play_acct_v1:"

    /**
     * Firebase Auth UID için ham PII (e-posta/ad) içermeyen, 64 karakterlik
     * deterministik SHA-256 `obfuscatedAccountId` üretir.
     */
    fun obfuscatedAccountIdForUid(uid: String): String {
        val clean = uid.trim()
        require(clean.isNotEmpty()) { "obfuscatedAccountId için geçerli UID gereklidir." }
        return sha256Hex("$SALT_PREFIX$clean")
    }

    /**
     * Satın alma belirteçlerini bellek içi tekilleştirme ve güvenli tanı için
     * ham belirteç saklamadan SHA-256 özetine dönüştürür.
     */
    fun hashPurchaseToken(purchaseToken: String): String {
        return sha256Hex(purchaseToken.trim())
    }

    fun buildPlaySubscriptionManagementUrl(
        packageName: String,
        productId: String? = null
    ): String {
        val cleanPkg = packageName.trim()
        val cleanSku = productId?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanSku != null) {
            "https://play.google.com/store/account/subscriptions?sku=$cleanSku&package=$cleanPkg"
        } else {
            "https://play.google.com/store/account/subscriptions?package=$cleanPkg"
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}
