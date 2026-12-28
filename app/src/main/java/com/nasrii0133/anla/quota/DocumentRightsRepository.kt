package com.nasrii0133.anla.quota

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.rag.DocumentChatMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

val Context.anlaDocumentRightsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "anla_document_rights"
)

data class PendingDocumentScanRecord(
    val canonicalDocumentId: String,
    val fileHash: String?,
    val extractionFeature: DocumentFeatureType
)

data class SavedDocumentQaRecord(
    val question: String,
    val answerText: String,
    val citedSections: List<String> = emptyList(),
    val foundInDocument: Boolean = true,
    val generalInfoNote: String? = null
)

sealed interface FeatureConsumeOutcome {
    data class Consumed(val right: DocumentFeatureRight) : FeatureConsumeOutcome
    data class AlreadyUsed(val right: DocumentFeatureRight) : FeatureConsumeOutcome
}

sealed interface LocalScanRegistrationOutcome {
    data class RegisteredNew(val canonicalDocumentId: String, val totalKnown: Int) : LocalScanRegistrationOutcome
    data class AlreadyKnown(val canonicalDocumentId: String, val totalKnown: Int) : LocalScanRegistrationOutcome
}

/**
 * Kullanıcı kapsamına (`ownerScope`) göre tamamen izole, kalıcı belge kimliği,
 * dosya parmak izi takma adı, belge başına bağımsız özellik hakları (limit = 1),
 * çevrimdışı bekleyen tarama kuyruğu ve yerel sonuç önbelleği (QA + Karşılaştırma) deposu.
 *
 * Gizlilik kuralı: Ham belge veya OCR metni bu depoda ASLA saklanmaz;
 * yalnızca SHA-256 kimlikler, kullanım bayrakları ve üretilmiş sonuç özetleri tutulur.
 */
class DocumentRightsRepository(
    private val dataStore: DataStore<Preferences>,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    private val safePrefsFlow: Flow<Preferences> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }

    fun observeDocumentRights(
        ownerScope: String,
        canonicalDocumentId: String?
    ): Flow<DocumentFeatureRightsSnapshot> {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId)
        return safePrefsFlow.map { prefs ->
            if (cleanDocId == null) {
                DocumentFeatureRightsSnapshot()
            } else {
                buildSnapshotFromPrefs(prefs, cleanScope, cleanDocId)
            }
        }
    }

    suspend fun getDocumentRights(
        ownerScope: String,
        canonicalDocumentId: String
    ): DocumentFeatureRightsSnapshot {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId) ?: return DocumentFeatureRightsSnapshot()
        return buildSnapshotFromPrefs(safePrefsFlow.first(), cleanScope, cleanDocId)
    }

    suspend fun getKnownDocumentIds(ownerScope: String): Set<String> {
        val cleanScope = normalizeScope(ownerScope)
        val prefs = safePrefsFlow.first()
        return prefs[knownDocsKey(cleanScope)].orEmpty()
            .mapNotNull { normalizeHash(it) }
            .toSet()
    }

    suspend fun resolveCanonicalIdForFileHash(
        ownerScope: String,
        fileHash: String?
    ): String? {
        val cleanFileHash = normalizeHash(fileHash) ?: return null
        val cleanScope = normalizeScope(ownerScope)
        val prefs = safePrefsFlow.first()
        val aliases = decodeAliasMap(prefs[fileAliasesKey(cleanScope)])
        return aliases[cleanFileHash]
    }

    suspend fun isKnownDocument(
        ownerScope: String,
        canonicalDocumentId: String?,
        fileHash: String? = null
    ): Boolean {
        val cleanScope = normalizeScope(ownerScope)
        val prefs = safePrefsFlow.first()
        val known = prefs[knownDocsKey(cleanScope)].orEmpty().mapNotNull { normalizeHash(it) }.toSet()
        val cleanDoc = normalizeHash(canonicalDocumentId)
        if (cleanDoc != null && cleanDoc in known) return true
        val cleanFile = normalizeHash(fileHash)
        if (cleanFile != null) {
            if (cleanFile in known) return true
            val aliased = decodeAliasMap(prefs[fileAliasesKey(cleanScope)])[cleanFile]
            if (aliased != null && aliased in known) return true
        }
        return false
    }

    suspend fun registerKnownDocument(
        ownerScope: String,
        canonicalDocumentId: String,
        fileHash: String?,
        extractionFeature: DocumentFeatureType? = null
    ): LocalScanRegistrationOutcome {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId)
            ?: return LocalScanRegistrationOutcome.AlreadyKnown("", 0)
        val cleanFileHash = normalizeHash(fileHash)

        return mutex.withLock {
            var outcome: LocalScanRegistrationOutcome =
                LocalScanRegistrationOutcome.AlreadyKnown(cleanDocId, 0)
            dataStore.edit { prefs ->
                val knownKey = knownDocsKey(cleanScope)
                val existingKnown = prefs[knownKey].orEmpty()
                    .mapNotNull { normalizeHash(it) }
                    .toMutableSet()
                val aliasesKey = fileAliasesKey(cleanScope)
                val aliases = decodeAliasMap(prefs[aliasesKey]).toMutableMap()

                val existingCanonical = when {
                    cleanDocId in existingKnown -> cleanDocId
                    cleanFileHash != null && aliases[cleanFileHash] in existingKnown -> aliases[cleanFileHash]
                    else -> null
                }

                if (existingCanonical != null) {
                    if (cleanFileHash != null) {
                        aliases[cleanFileHash] = existingCanonical
                        prefs[aliasesKey] = encodeAliasMap(aliases)
                    }
                    outcome = LocalScanRegistrationOutcome.AlreadyKnown(
                        canonicalDocumentId = existingCanonical,
                        totalKnown = existingKnown.size
                    )
                } else {
                    existingKnown.add(cleanDocId)
                    prefs[knownKey] = existingKnown
                    if (cleanFileHash != null) {
                        aliases[cleanFileHash] = cleanDocId
                        prefs[aliasesKey] = encodeAliasMap(aliases)
                    }
                    if (extractionFeature != null) {
                        markFeatureUsedInPrefs(prefs, cleanScope, cleanDocId, extractionFeature, clock())
                    }
                    outcome = LocalScanRegistrationOutcome.RegisteredNew(
                        canonicalDocumentId = cleanDocId,
                        totalKnown = existingKnown.size
                    )
                }
            }
            outcome
        }
    }

    /**
     * Belge başına bağımsız özellik hakkını (limit = 1) atomik biçimde tüketir.
     * Eşzamanlı çağrılarda [mutex] sayesinde çift tüketim oluşmaz.
     */
    suspend fun tryConsumeFeature(
        ownerScope: String,
        canonicalDocumentId: String,
        feature: DocumentFeatureType
    ): FeatureConsumeOutcome {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId)
            ?: return FeatureConsumeOutcome.AlreadyUsed(DocumentFeatureRight(feature = feature, used = 1))

        return mutex.withLock {
            var outcome: FeatureConsumeOutcome = FeatureConsumeOutcome.AlreadyUsed(
                DocumentFeatureRight(feature = feature, used = 1)
            )
            dataStore.edit { prefs ->
                val usedKey = featureUsageKey(cleanScope, cleanDocId)
                val usedMap = decodeFeatureUsageMap(prefs[usedKey]).toMutableMap()
                val existingTs = usedMap[feature]
                if (existingTs != null) {
                    val right = DocumentFeatureRight(
                        feature = feature,
                        limit = DocumentFeatureType.DEFAULT_LIMIT_PER_DOCUMENT,
                        used = 1,
                        hasSavedResult = hasSavedResultInPrefs(prefs, cleanScope, cleanDocId, feature),
                        lastUsedAtMillis = existingTs
                    )
                    outcome = FeatureConsumeOutcome.AlreadyUsed(right)
                } else {
                    val now = clock()
                    usedMap[feature] = now
                    prefs[usedKey] = encodeFeatureUsageMap(usedMap)
                    val right = DocumentFeatureRight(
                        feature = feature,
                        limit = DocumentFeatureType.DEFAULT_LIMIT_PER_DOCUMENT,
                        used = 1,
                        hasSavedResult = hasSavedResultInPrefs(prefs, cleanScope, cleanDocId, feature),
                        lastUsedAtMillis = now
                    )
                    outcome = FeatureConsumeOutcome.Consumed(right)
                }
            }
            outcome
        }
    }

    suspend fun markFeatureUsed(
        ownerScope: String,
        canonicalDocumentId: String,
        feature: DocumentFeatureType,
        timestampMillis: Long = clock()
    ) {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId) ?: return
        mutex.withLock {
            dataStore.edit { prefs ->
                markFeatureUsedInPrefs(prefs, cleanScope, cleanDocId, feature, timestampMillis)
            }
        }
    }

    suspend fun saveQaResult(
        ownerScope: String,
        canonicalDocumentId: String,
        record: SavedDocumentQaRecord
    ) {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId) ?: return
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs[qaCacheKey(cleanScope, cleanDocId)] = encodeQaRecord(record)
                markFeatureUsedInPrefs(prefs, cleanScope, cleanDocId, DocumentFeatureType.DOCUMENT_QA, clock())
            }
        }
    }

    suspend fun getSavedQaResult(
        ownerScope: String,
        canonicalDocumentId: String
    ): SavedDocumentQaRecord? {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId) ?: return null
        val raw = safePrefsFlow.first()[qaCacheKey(cleanScope, cleanDocId)] ?: return null
        return decodeQaRecord(raw)
    }

    suspend fun saveComparisonResult(
        ownerScope: String,
        docIdA: String,
        docIdB: String,
        result: DocumentComparisonResult
    ) {
        val cleanScope = normalizeScope(ownerScope)
        val pairId = DocumentIdentityResolver.canonicalComparisonPairId(docIdA, docIdB) ?: return
        val cleanA = normalizeHash(docIdA)
        val cleanB = normalizeHash(docIdB)
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs[compareCacheKey(cleanScope, pairId)] = encodeComparisonResult(result)
                val now = clock()
                if (cleanA != null) {
                    markFeatureUsedInPrefs(prefs, cleanScope, cleanA, DocumentFeatureType.DOCUMENT_COMPARE, now)
                }
                if (cleanB != null) {
                    markFeatureUsedInPrefs(prefs, cleanScope, cleanB, DocumentFeatureType.DOCUMENT_COMPARE, now)
                }
            }
        }
    }

    suspend fun getSavedComparisonResult(
        ownerScope: String,
        docIdA: String,
        docIdB: String
    ): DocumentComparisonResult? {
        val cleanScope = normalizeScope(ownerScope)
        val pairId = DocumentIdentityResolver.canonicalComparisonPairId(docIdA, docIdB) ?: return null
        val raw = safePrefsFlow.first()[compareCacheKey(cleanScope, pairId)] ?: return null
        return decodeComparisonResult(raw)
    }

    suspend fun enqueuePendingScan(
        ownerScope: String,
        record: PendingDocumentScanRecord
    ) {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(record.canonicalDocumentId) ?: return
        val cleanFileHash = normalizeHash(record.fileHash)
        mutex.withLock {
            dataStore.edit { prefs ->
                val key = pendingScansKey(cleanScope)
                val existing = prefs[key].orEmpty().toMutableSet()
                existing.removeAll { it.startsWith("$cleanDocId|") }
                existing.add("$cleanDocId|${cleanFileHash.orEmpty()}|${record.extractionFeature.serverKey}")
                prefs[key] = existing
            }
        }
    }

    suspend fun getPendingScans(ownerScope: String): List<PendingDocumentScanRecord> {
        val cleanScope = normalizeScope(ownerScope)
        val rawSet = safePrefsFlow.first()[pendingScansKey(cleanScope)].orEmpty()
        return rawSet.mapNotNull { entry ->
            val parts = entry.split("|")
            if (parts.size < 3) return@mapNotNull null
            val docId = normalizeHash(parts[0]) ?: return@mapNotNull null
            val fileHash = normalizeHash(parts[1])
            val feature = DocumentFeatureType.fromServerKey(parts[2])
                ?: DocumentFeatureType.OCR_EXTRACTION
            PendingDocumentScanRecord(
                canonicalDocumentId = docId,
                fileHash = fileHash,
                extractionFeature = feature
            )
        }
    }

    suspend fun removePendingScan(ownerScope: String, canonicalDocumentId: String) {
        val cleanScope = normalizeScope(ownerScope)
        val cleanDocId = normalizeHash(canonicalDocumentId) ?: return
        mutex.withLock {
            dataStore.edit { prefs ->
                val key = pendingScansKey(cleanScope)
                val existing = prefs[key].orEmpty().toMutableSet()
                if (existing.removeAll { it.startsWith("$cleanDocId|") }) {
                    prefs[key] = existing
                }
            }
        }
    }

    suspend fun syncFromServerSnapshot(
        ownerScope: String,
        knownFingerprints: Set<String>,
        serverFeatureRights: Map<String, Map<DocumentFeatureType, DocumentFeatureRight>>
    ) {
        val cleanScope = normalizeScope(ownerScope)
        if (knownFingerprints.isEmpty() && serverFeatureRights.isEmpty()) return
        mutex.withLock {
            dataStore.edit { prefs ->
                val knownKey = knownDocsKey(cleanScope)
                val mergedKnown = prefs[knownKey].orEmpty()
                    .mapNotNull { normalizeHash(it) }
                    .toMutableSet()
                knownFingerprints.mapNotNull { normalizeHash(it) }.forEach { mergedKnown.add(it) }
                serverFeatureRights.keys.mapNotNull { normalizeHash(it) }.forEach { mergedKnown.add(it) }
                prefs[knownKey] = mergedKnown

                for ((docIdRaw, rightsMap) in serverFeatureRights) {
                    val docId = normalizeHash(docIdRaw) ?: continue
                    for ((feature, right) in rightsMap) {
                        if (right.isUsed) {
                            markFeatureUsedInPrefs(
                                prefs = prefs,
                                scope = cleanScope,
                                docId = docId,
                                feature = feature,
                                timestampMillis = right.lastUsedAtMillis ?: clock()
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun clearOwnerData(ownerScope: String) {
        val cleanScope = normalizeScope(ownerScope)
        val prefix = "${cleanScope}__"
        mutex.withLock {
            dataStore.edit { prefs ->
                val keysToRemove = prefs.asMap().keys.filter { it.name.startsWith(prefix) }
                keysToRemove.forEach { prefs.remove(it) }
            }
        }
    }

    private fun buildSnapshotFromPrefs(
        prefs: Preferences,
        scope: String,
        docId: String
    ): DocumentFeatureRightsSnapshot {
        val usedMap = decodeFeatureUsageMap(prefs[featureUsageKey(scope, docId)])
        val mapped = DocumentFeatureType.entries.associateWith { feature ->
            val ts = usedMap[feature]
            DocumentFeatureRight(
                feature = feature,
                limit = DocumentFeatureType.DEFAULT_LIMIT_PER_DOCUMENT,
                used = if (ts != null) 1 else 0,
                hasSavedResult = hasSavedResultInPrefs(prefs, scope, docId, feature),
                lastUsedAtMillis = ts
            )
        }
        return DocumentFeatureRightsSnapshot(
            documentId = docId,
            features = mapped
        )
    }

    private fun hasSavedResultInPrefs(
        prefs: Preferences,
        scope: String,
        docId: String,
        feature: DocumentFeatureType
    ): Boolean {
        return when (feature) {
            DocumentFeatureType.DOCUMENT_QA -> !prefs[qaCacheKey(scope, docId)].isNullOrBlank()
            else -> false
        }
    }

    private fun markFeatureUsedInPrefs(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        scope: String,
        docId: String,
        feature: DocumentFeatureType,
        timestampMillis: Long
    ) {
        val key = featureUsageKey(scope, docId)
        val map = decodeFeatureUsageMap(prefs[key]).toMutableMap()
        if (feature !in map) {
            map[feature] = timestampMillis
            prefs[key] = encodeFeatureUsageMap(map)
        }
    }

    private fun normalizeScope(raw: String): String {
        val cleaned = raw.trim().ifEmpty { HistoryOwnerScope.GUEST }
        return cleaned.replace(Regex("[^A-Za-z0-9:_-]"), "_")
    }

    private fun normalizeHash(raw: String?): String? {
        return raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    }

    private fun knownDocsKey(scope: String) = stringSetPreferencesKey("${scope}__known_docs")
    private fun pendingScansKey(scope: String) = stringSetPreferencesKey("${scope}__pending_scans")
    private fun fileAliasesKey(scope: String) = stringPreferencesKey("${scope}__file_aliases")
    private fun featureUsageKey(scope: String, docId: String) =
        stringPreferencesKey("${scope}__features__$docId")
    private fun qaCacheKey(scope: String, docId: String) =
        stringPreferencesKey("${scope}__qa__$docId")
    private fun compareCacheKey(scope: String, pairId: String) =
        stringPreferencesKey("${scope}__cmp__$pairId")

    private fun encodeFeatureUsageMap(map: Map<DocumentFeatureType, Long>): String {
        return map.entries.joinToString(";") { (k, v) -> "${k.serverKey}=$v" }
    }

    private fun decodeFeatureUsageMap(raw: String?): Map<DocumentFeatureType, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<DocumentFeatureType, Long>()
        raw.split(";").forEach { entry ->
            val idx = entry.indexOf('=')
            if (idx <= 0) return@forEach
            val feature = DocumentFeatureType.fromServerKey(entry.substring(0, idx)) ?: return@forEach
            val ts = entry.substring(idx + 1).toLongOrNull() ?: 0L
            out[feature] = ts
        }
        return out
    }

    private fun encodeAliasMap(map: Map<String, String>): String {
        return map.entries.take(200).joinToString(";") { (k, v) -> "$k=$v" }
    }

    private fun decodeAliasMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split(";").forEach { entry ->
            val idx = entry.indexOf('=')
            if (idx <= 0) return@forEach
            val k = normalizeHash(entry.substring(0, idx)) ?: return@forEach
            val v = normalizeHash(entry.substring(idx + 1)) ?: return@forEach
            out[k] = v
        }
        return out
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    private fun encodeList(items: List<String>): String =
        items.joinToString(",") { enc(it) }

    private fun decodeList(raw: String): List<String> =
        if (raw.isBlank()) emptyList() else raw.split(",").map { dec(it) }.filter { it.isNotBlank() }

    private fun encodeQaRecord(record: SavedDocumentQaRecord): String {
        return listOf(
            enc(record.question),
            enc(record.answerText),
            encodeList(record.citedSections),
            if (record.foundInDocument) "1" else "0",
            enc(record.generalInfoNote.orEmpty())
        ).joinToString("|")
    }

    private fun decodeQaRecord(raw: String): SavedDocumentQaRecord? {
        val parts = raw.split("|")
        if (parts.size < 5) return null
        val question = dec(parts[0])
        val answer = dec(parts[1])
        if (question.isBlank() || answer.isBlank()) return null
        return SavedDocumentQaRecord(
            question = question,
            answerText = answer,
            citedSections = decodeList(parts[2]),
            foundInDocument = parts[3] != "0",
            generalInfoNote = dec(parts[4]).takeIf { it.isNotBlank() }
        )
    }

    private fun encodeComparisonResult(result: DocumentComparisonResult): String {
        return listOf(
            enc(result.generalSummary),
            encodeList(result.commonPoints),
            encodeList(result.differences),
            encodeList(result.changedDates),
            encodeList(result.changedAmounts),
            encodeList(result.differentObligations),
            encodeList(result.attentionPoints),
            enc(result.notice.orEmpty())
        ).joinToString("|")
    }

    private fun decodeComparisonResult(raw: String): DocumentComparisonResult? {
        val parts = raw.split("|")
        if (parts.size < 8) return null
        val summary = dec(parts[0])
        if (summary.isBlank()) return null
        return DocumentComparisonResult(
            generalSummary = summary,
            commonPoints = decodeList(parts[1]),
            differences = decodeList(parts[2]),
            changedDates = decodeList(parts[3]),
            changedAmounts = decodeList(parts[4]),
            differentObligations = decodeList(parts[5]),
            attentionPoints = decodeList(parts[6]),
            notice = dec(parts[7]).takeIf { it.isNotBlank() }
        )
    }

    companion object {
        fun create(context: Context): DocumentRightsRepository {
            return DocumentRightsRepository(context.applicationContext.anlaDocumentRightsDataStore)
        }

        fun toChatMessages(record: SavedDocumentQaRecord): List<DocumentChatMessage> {
            return listOf(
                DocumentChatMessage(
                    id = 1L,
                    isUser = true,
                    text = record.question
                ),
                DocumentChatMessage(
                    id = 2L,
                    isUser = false,
                    text = record.answerText,
                    citedSections = record.citedSections,
                    foundInDocument = record.foundInDocument,
                    generalInfoNote = record.generalInfoNote
                )
            )
        }
    }
}
