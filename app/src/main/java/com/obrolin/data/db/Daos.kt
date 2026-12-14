package com.obrolin.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers ORDER BY builtIn DESC, createdAt ASC")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<ProviderEntity?>

    @Query("SELECT * FROM providers WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): ProviderEntity?

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun get(id: String): ProviderEntity?

    @Query("SELECT * FROM providers")
    suspend fun getAll(): List<ProviderEntity>

    @Upsert
    suspend fun upsert(p: ProviderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<ProviderEntity>)

    @Query("DELETE FROM providers WHERE id = :id AND builtIn = 0")
    suspend fun delete(id: String)

    @Query("UPDATE providers SET isActive = 0")
    suspend fun deactivateAll()

    @Query("UPDATE providers SET isActive = 1 WHERE id = :id")
    suspend fun activate(id: String)

    @Query("UPDATE providers SET lastModelId = :modelId WHERE id = :id")
    suspend fun setLastModel(id: String, modelId: String)
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM models WHERE providerId = :providerId ORDER BY COALESCE(inputPricePerM, 999999999) ASC, id ASC")
    fun observe(providerId: String): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE providerId = :providerId")
    suspend fun getAll(providerId: String): List<ModelEntity>

    @Query("SELECT * FROM models WHERE manual = 1")
    suspend fun getAllManual(): List<ModelEntity>

    @Query("SELECT * FROM models WHERE providerId = :providerId AND id = :id")
    suspend fun get(providerId: String, id: String): ModelEntity?

    @Upsert
    suspend fun upsertAll(models: List<ModelEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(models: List<ModelEntity>)

    @Query("DELETE FROM models WHERE providerId = :providerId AND manual = 0")
    suspend fun deleteFetched(providerId: String)

    @Query("DELETE FROM models WHERE providerId = :providerId AND id = :id")
    suspend fun delete(providerId: String, id: String)

    @Query("DELETE FROM models WHERE providerId = :providerId")
    suspend fun deleteAllFor(providerId: String)
}

@Dao
interface ConversationDao {
    @Query(
        """SELECT * FROM conversations WHERE isPrivate = 0
             AND (:folderId IS NULL OR folderId = :folderId)
             AND (:tagId IS NULL OR id IN (SELECT conversationId FROM conversation_tags WHERE tagId = :tagId))
             AND (:q = '' OR title LIKE '%' || :q || '%'
                  OR id IN (SELECT conversationId FROM messages WHERE content LIKE '%' || :q || '%'))
           ORDER BY pinned DESC, updatedAt DESC"""
    )
    fun observeNormal(q: String, folderId: String?, tagId: String?): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE isPrivate = 1 ORDER BY pinned DESC, updatedAt DESC")
    fun observePrivate(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun get(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations")
    suspend fun getAll(): List<ConversationEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(c: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<ConversationEntity>): List<Long>

    @Update
    suspend fun update(c: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE conversations SET updatedAt = :t WHERE id = :id")
    suspend fun touch(id: String, t: Long)

    @Query("UPDATE conversations SET folderId = :folderId WHERE id = :id")
    suspend fun setFolder(id: String, folderId: String?)

    @Query("UPDATE conversations SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :convId ORDER BY createdAt ASC")
    fun observe(convId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :convId ORDER BY createdAt ASC")
    suspend fun getAll(convId: String): List<MessageEntity>

    @Query("SELECT * FROM messages")
    suspend fun getEverything(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    @Insert
    suspend fun insert(m: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<MessageEntity>)

    @Update
    suspend fun update(m: MessageEntity)

    @Query("UPDATE messages SET content = :content, reasoning = :reasoning, status = :status WHERE id = :id")
    suspend fun updateStreaming(id: String, content: String, reasoning: String?, status: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :convId AND createdAt > :after")
    suspend fun deleteAfter(convId: String, after: Long)

    @Query("UPDATE messages SET bookmarked = :b WHERE id = :id")
    suspend fun setBookmark(id: String, b: Boolean)

    @Query("UPDATE messages SET isSelected = CASE WHEN id = :id THEN 1 ELSE 0 END WHERE compareGroupId = :groupId")
    suspend fun selectInGroup(groupId: String, id: String)

    @Query(
        """SELECT m.* FROM messages m JOIN conversations c ON c.id = m.conversationId
           WHERE m.bookmarked = 1 AND c.isPrivate = 0 ORDER BY m.createdAt DESC"""
    )
    fun observeBookmarked(): Flow<List<MessageEntity>>
}

@Dao
interface AttachmentDao {
    @Insert
    suspend fun insertAll(items: List<AttachmentEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<AttachmentEntity>)

    @Update
    suspend fun updateAll(items: List<AttachmentEntity>)

    @Query("SELECT * FROM attachments")
    suspend fun getEverything(): List<AttachmentEntity>

    @Query(
        """SELECT a.* FROM attachments a JOIN messages m ON m.id = a.messageId
           WHERE m.conversationId = :convId"""
    )
    fun observeForConversation(convId: String): Flow<List<AttachmentEntity>>

    @Query(
        """SELECT a.* FROM attachments a JOIN messages m ON m.id = a.messageId
           WHERE m.conversationId = :convId"""
    )
    suspend fun getForConversation(convId: String): List<AttachmentEntity>

    @Query("SELECT COUNT(*) FROM attachments WHERE localPath = :path")
    suspend fun countByPath(path: String): Int
}

@Dao
interface FolderTagDao {
    @Query("SELECT * FROM folders ORDER BY sortOrder ASC, name ASC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun getFolders(): List<FolderEntity>

    @Upsert
    suspend fun upsertFolder(f: FolderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFoldersIgnore(items: List<FolderEntity>)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteFolder(id: String)

    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags")
    suspend fun getTags(): List<TagEntity>

    @Upsert
    suspend fun upsertTag(t: TagEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTagsIgnore(items: List<TagEntity>)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteTag(id: String)

    @Query("DELETE FROM conversation_tags WHERE tagId = :tagId")
    suspend fun deleteLinksForTag(tagId: String)

    @Query("DELETE FROM conversation_tags WHERE conversationId = :convId")
    suspend fun deleteLinksForConversation(convId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLinks(items: List<ConversationTagEntity>)

    @Query("SELECT * FROM conversation_tags")
    suspend fun getLinks(): List<ConversationTagEntity>

    @Query("SELECT t.* FROM tags t JOIN conversation_tags ct ON ct.tagId = t.id WHERE ct.conversationId = :convId ORDER BY t.name")
    fun observeTagsFor(convId: String): Flow<List<TagEntity>>
}

@Dao
interface UsageDao {
    @Insert
    suspend fun insert(u: UsageLogEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<UsageLogEntity>)

    @Query("SELECT * FROM usage_log")
    suspend fun getEverything(): List<UsageLogEntity>

    @Query(
        """SELECT modelId AS `key`, providerId AS label, COUNT(*) AS requests,
             SUM(inputTokens) AS input, SUM(outputTokens) AS output,
             SUM(costRupiah) AS cost, SUM(estimated) AS estimated
           FROM usage_log WHERE createdAt >= :since
           GROUP BY providerId, modelId ORDER BY cost DESC"""
    )
    fun byModel(since: Long): Flow<List<UsageRow>>

    @Query(
        """SELECT conversationId AS `key`,
             CASE WHEN MAX(isPrivate) = 1 THEN 'Chat privat' ELSE MAX(conversationTitle) END AS label,
             COUNT(*) AS requests, SUM(inputTokens) AS input, SUM(outputTokens) AS output,
             SUM(costRupiah) AS cost, SUM(estimated) AS estimated
           FROM usage_log WHERE createdAt >= :since AND conversationId IS NOT NULL
           GROUP BY conversationId ORDER BY cost DESC"""
    )
    fun byConversation(since: Long): Flow<List<UsageRow>>

    @Query(
        """SELECT modelId AS `key`, providerId AS label, COUNT(*) AS requests,
             SUM(inputTokens) AS input, SUM(outputTokens) AS output,
             SUM(costRupiah) AS cost, SUM(estimated) AS estimated
           FROM usage_log WHERE conversationId = :convId
           GROUP BY providerId, modelId ORDER BY cost DESC"""
    )
    fun byModelInConversation(convId: String): Flow<List<UsageRow>>

    @Query("SELECT COALESCE(SUM(costRupiah), 0) FROM usage_log WHERE createdAt >= :since")
    suspend fun totalCostSince(since: Long): Long

    @Query("SELECT COALESCE(SUM(costRupiah), 0) FROM usage_log WHERE createdAt >= :since")
    fun observeTotalCostSince(since: Long): Flow<Long>

    @Query("UPDATE usage_log SET conversationTitle = :title WHERE conversationId = :convId AND isPrivate = 0")
    suspend fun renameConversation(convId: String, title: String)
}
