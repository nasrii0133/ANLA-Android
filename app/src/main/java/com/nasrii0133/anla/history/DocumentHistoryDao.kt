package com.nasrii0133.anla.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.nasrii0133.anla.document.DocumentType
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentHistoryDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: DocumentHistoryEntity): Long

    @Update
    suspend fun update(entity: DocumentHistoryEntity): Int

    @Query(
        """
        SELECT * FROM document_history
        WHERE owner_scope = :ownerScope AND document_hash = :documentHash
        LIMIT 1
        """
    )
    suspend fun findByHash(ownerScope: String, documentHash: String): DocumentHistoryEntity?

    @Query(
        """
        SELECT * FROM document_history
        WHERE owner_scope = :ownerScope AND id = :id
        LIMIT 1
        """
    )
    suspend fun getById(ownerScope: String, id: Long): DocumentHistoryEntity?

    @Query(
        """
        SELECT * FROM document_history
        WHERE owner_scope = :ownerScope AND id = :id
        LIMIT 1
        """
    )
    fun observeById(ownerScope: String, id: Long): Flow<DocumentHistoryEntity?>

    @Query(
        """
        SELECT * FROM document_history
        WHERE owner_scope = :ownerScope
        ORDER BY updated_at DESC, id DESC
        """
    )
    fun observeAllForOwner(ownerScope: String): Flow<List<DocumentHistoryEntity>>

    @Query(
        """
        SELECT * FROM document_history
        WHERE owner_scope = :ownerScope
          AND (:applyQuery = 0 OR display_name_normalized LIKE :likePattern ESCAPE '\')
          AND (:applyTypeFilter = 0 OR document_type IN (:documentTypes))
        ORDER BY updated_at DESC, id DESC
        """
    )
    fun observeFiltered(
        ownerScope: String,
        applyQuery: Boolean,
        likePattern: String,
        applyTypeFilter: Boolean,
        documentTypes: List<DocumentType>
    ): Flow<List<DocumentHistoryEntity>>

    @Query(
        """
        DELETE FROM document_history
        WHERE owner_scope = :ownerScope AND id = :id
        """
    )
    suspend fun deleteById(ownerScope: String, id: Long): Int

    @Query(
        """
        DELETE FROM document_history
        WHERE owner_scope = :ownerScope
        """
    )
    suspend fun deleteAllForOwner(ownerScope: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM document_history
        WHERE owner_scope = :ownerScope
        """
    )
    suspend fun countForOwner(ownerScope: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM document_history
        WHERE owner_scope = :ownerScope
        """
    )
    fun observeCountForOwner(ownerScope: String): Flow<Int>
}
