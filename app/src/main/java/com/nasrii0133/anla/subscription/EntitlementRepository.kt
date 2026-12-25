package com.nasrii0133.anla.subscription

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Üyelik durumunun yüklenme, hazır ve hata hallerini temsil eden UI/domain zarfı.
 */
sealed interface EntitlementLoadState {
    data object Loading : EntitlementLoadState
    data class Ready(val entitlement: UserEntitlement) : EntitlementLoadState
    data class Error(
        val message: String,
        val cachedEntitlement: UserEntitlement? = null
    ) : EntitlementLoadState
}

/**
 * Gelecekteki sunucu doğrulamalı üyelik altyapısı (Firestore / Cloud Functions) için
 * reaktif depo arayüzü.
 *
 * Mevcut [com.nasrii0133.anla.quota.SubscriptionEntitlementProvider] yalnızca senkron tek
 * değer döndürdüğü ve kullanıcı kimliği / yenileme / hata / oturum temizleme durumlarını
 * taşımadığı için bu arayüz oluşturulmuştur.
 */
interface EntitlementRepository {
    fun observeEntitlement(userId: String?): Flow<EntitlementLoadState>
    suspend fun getCurrentEntitlement(userId: String?): UserEntitlement
    suspend fun refreshEntitlement(userId: String?): EntitlementLoadState
    suspend fun clearCachedEntitlementForUserSwitch(previousUserId: String?)
}

/**
 * Faz 5.1 güvenli varsayılan üretim uygulaması.
 *
 * Sunucu tarafı abonelik doğrulaması henüz kurulmadığı için üretim kodunda hiçbir
 * koşulda sahte Plus veya Pro yetkisi vermez; yalnızca [PlanTier.FREE] döndürür.
 * Kullanıcı değişiminde önceki kullanıcıya ait önbellek girdisini temizler.
 */
class LocalFreeEntitlementRepository(
    private val freeUsedCountProvider: suspend () -> Int = { 0 }
) : EntitlementRepository {

    private val mutex = Mutex()
    private val scopedCache = MutableStateFlow<Map<String, UserEntitlement>>(emptyMap())

    override fun observeEntitlement(userId: String?): Flow<EntitlementLoadState> {
        val key = scopeKey(userId)
        return scopedCache.map { map ->
            val current = map[key] ?: defaultFreeEntitlement(userId, freeUsed = 0)
            EntitlementLoadState.Ready(current)
        }
    }

    override suspend fun getCurrentEntitlement(userId: String?): UserEntitlement {
        val key = scopeKey(userId)
        val used = freeUsedCountProvider().coerceAtLeast(0)
        return mutex.withLock {
            val entitlement = defaultFreeEntitlement(userId, freeUsed = used)
            scopedCache.value = scopedCache.value + (key to entitlement)
            entitlement
        }
    }

    override suspend fun refreshEntitlement(userId: String?): EntitlementLoadState {
        return try {
            EntitlementLoadState.Ready(getCurrentEntitlement(userId))
        } catch (_: Exception) {
            EntitlementLoadState.Error(
                message = "Üyelik bilgisi yenilenemedi.",
                cachedEntitlement = scopedCache.value[scopeKey(userId)]
            )
        }
    }

    override suspend fun clearCachedEntitlementForUserSwitch(previousUserId: String?) {
        val prevKey = scopeKey(previousUserId)
        mutex.withLock {
            scopedCache.value = scopedCache.value - prevKey
        }
    }

    private fun defaultFreeEntitlement(userId: String?, freeUsed: Int): UserEntitlement {
        val cleanUid = userId?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanUid == null) {
            UserEntitlement.guestFree(freeUsedDocuments = freeUsed)
        } else {
            UserEntitlement.signedInFree(
                userId = cleanUid,
                freeUsedDocuments = freeUsed,
                source = EntitlementSource.LOCAL_FREE
            )
        }
    }

    private fun scopeKey(userId: String?): String {
        val clean = userId?.trim().orEmpty()
        return if (clean.isEmpty()) GUEST_SCOPE_KEY else "user:$clean"
    }

    companion object {
        private const val GUEST_SCOPE_KEY = "guest"
    }
}
