package com.nasrii0133.anla.history

/**
 * Belgelerim (kalıcı belge geçmişi) ekranının reaktif UI durumu.
 */
data class HistoryUiState(
    val isLoading: Boolean = true,
    val ownerScope: String = HistoryOwnerScope.GUEST,
    val items: List<DocumentHistoryItem> = emptyList(),
    val totalCountForOwner: Int = 0,
    val searchQuery: String = "",
    val selectedFilter: HistoryDocumentFilter = HistoryDocumentFilter.ALL,
    val errorMessage: String? = null,
    val pendingDeleteItem: DocumentHistoryItem? = null,
    val showClearAllDialog: Boolean = false,
    val isDeleting: Boolean = false
) {
    val isEmptyHistory: Boolean
        get() = !isLoading && errorMessage == null && totalCountForOwner == 0

    val isNoSearchResults: Boolean
        get() = !isLoading && errorMessage == null && totalCountForOwner > 0 && items.isEmpty()

    val hasActiveFilterOrQuery: Boolean
        get() = searchQuery.isNotBlank() || !selectedFilter.isAll

    val isGuestScope: Boolean
        get() = HistoryOwnerScope.isGuest(ownerScope)
}
