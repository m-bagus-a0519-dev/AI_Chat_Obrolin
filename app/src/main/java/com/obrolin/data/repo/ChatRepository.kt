package com.obrolin.data.repo

import androidx.room.withTransaction
import com.obrolin.data.db.AppDatabase
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.ConversationTagEntity
import com.obrolin.data.db.FolderEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.TagEntity
import com.obrolin.data.db.UsageLogEntity
import com.obrolin.data.db.UsageRow
import com.obrolin.data.secure.PrivateCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

/**
 * Semua akses percakapan/pesan. Untuk chat privat, judul, ringkasan, isi pesan, proses berpikir,
 * dan teks lampiran dienkripsi saat ditulis dan didekripsi saat dibaca.
 */
class ChatRepository(
    private val db: AppDatabase,
    private val crypto: PrivateCrypto
) {
    private val convs = db.conversations()
    private val msgs = db.messages()
    private val atts = db.attachments()
    private val usage = db.usage()
    private val ft = db.foldersTags()

    fun newId(): String = UUID.randomUUID().toString()

    // ---------- Enkripsi chat privat ----------

    private fun sealConv(c: ConversationEntity) =
        if (!c.isPrivate) c else c.copy(title = crypto.seal(c.title), summary = c.summary?.let { crypto.seal(it) })

    private fun unsealConv(c: ConversationEntity) =
        if (!c.isPrivate) c else c.copy(title = crypto.unseal(c.title), summary = c.summary?.let { crypto.unseal(it) })

    private fun sealMsg(m: MessageEntity, priv: Boolean) =
        if (!priv) m else m.copy(
            content = crypto.seal(m.content), reasoning = m.reasoning?.let { crypto.seal(it) },
            toolTrace = m.toolTrace?.let { crypto.seal(it) }
        )

    private fun unsealMsg(m: MessageEntity, priv: Boolean) =
        if (!priv) m else m.copy(
            content = crypto.unseal(m.content), reasoning = m.reasoning?.let { crypto.unseal(it) },
            toolTrace = m.toolTrace?.let { crypto.unseal(it) }
        )

    fun seal(text: String) = crypto.seal(text)
    fun unseal(text: String) = crypto.unseal(text)

    // ---------- Percakapan ----------

    fun observeNormal(query: String, folderId: String? = null, tagId: String? = null): Flow<List<ConversationEntity>> =
        convs.observeNormal(query.trim(), folderId, tagId)

    fun observePrivate(): Flow<List<ConversationEntity>> =
        convs.observePrivate().map { list -> list.map { unsealConv(it) } }

    fun observeConversation(id: String): Flow<ConversationEntity?> =
        convs.observe(id).map { c -> c?.let { unsealConv(it) } }

    suspend fun getConversation(id: String): ConversationEntity? = convs.get(id)?.let { unsealConv(it) }

    suspend fun createConversation(c: ConversationEntity) = convs.insert(sealConv(c))

    /** c berisi teks polos; disegel otomatis bila privat. */
    suspend fun updateConversation(c: ConversationEntity) {
        convs.update(sealConv(c))
        if (!c.isPrivate) usage.renameConversation(c.id, c.title)
    }

    suspend fun deleteConversation(id: String) {
        val files = atts.getForConversation(id)
        db.withTransaction {
            ft.deleteLinksForConversation(id)
            convs.delete(id) // pesan & lampiran ikut terhapus (CASCADE)
        }
        cleanupFiles(files.map { it.localPath })
    }

    /** File fisik bisa dipakai bersama oleh cabang; hapus hanya bila tidak ada yang merujuk lagi. */
    private suspend fun cleanupFiles(paths: List<String>) {
        paths.distinct().forEach { path ->
            if (atts.countByPath(path) == 0) runCatching { File(path).delete() }
        }
    }

    suspend fun touch(id: String) = convs.touch(id, System.currentTimeMillis())

    /** Pindahkan ke/dari ruang privat: semua isi dienkripsi/didekripsi ulang dalam satu transaksi. */
    suspend fun setPrivate(id: String, makePrivate: Boolean) {
        db.withTransaction {
            val raw = convs.get(id) ?: return@withTransaction
            if (raw.isPrivate == makePrivate) return@withTransaction
            val plain = unsealConv(raw)
            convs.update(sealConv(plain.copy(isPrivate = makePrivate, folderId = if (makePrivate) null else plain.folderId)))
            if (makePrivate) ft.deleteLinksForConversation(id)
            msgs.getAll(id).forEach { m ->
                val p = unsealMsg(m, raw.isPrivate)
                msgs.update(sealMsg(p.copy(bookmarked = if (makePrivate) false else p.bookmarked), makePrivate))
            }
            val list = atts.getForConversation(id).map { a ->
                val t = a.extractedText?.let { crypto.unseal(it) }
                a.copy(extractedText = t?.let { if (makePrivate) crypto.seal(it) else it })
            }
            if (list.isNotEmpty()) atts.updateAll(list)
        }
    }

    /**
     * Buat cabang: salin percakapan sampai pesan [messageId].
     * inclusive = true -> pesan itu ikut; false -> hanya pesan sebelumnya ("edit & cabang").
     */
    suspend fun fork(convId: String, messageId: String, inclusive: Boolean): String? =
        db.withTransaction {
            val src = convs.get(convId) ?: return@withTransaction null
            val all = msgs.getAll(convId)
            val idx = all.indexOfFirst { it.id == messageId }
            if (idx < 0) return@withTransaction null
            val upTo = if (inclusive) idx + 1 else idx
            val picked = all.take(upTo).filter { it.status != "STREAMING" }
            val pickedIds = picked.map { it.id }.toSet()
            val now = System.currentTimeMillis()
            val newId = newId()
            val plain = unsealConv(src)
            val title = "Cabang: " + plain.title.removePrefix("Cabang: ")
            val keepSummary = plain.summaryUpToMessageId != null && plain.summaryUpToMessageId in pickedIds
            val idMap = HashMap<String, String>()
            picked.forEach { idMap[it.id] = newId() }
            convs.insert(
                sealConv(
                    plain.copy(
                        id = newId, title = title, pinned = false, createdAt = now, updatedAt = now,
                        forkedFromConversationId = src.id, forkedFromMessageId = messageId,
                        autoTitled = true,
                        summary = if (keepSummary) plain.summary else null,
                        summaryUpToMessageId = if (keepSummary) plain.summaryUpToMessageId?.let { idMap[it] } else null
                    )
                )
            )
            picked.forEach { m ->
                msgs.insert(m.copy(id = idMap.getValue(m.id), conversationId = newId, bookmarked = false))
            }
            val copies = atts.getForConversation(convId)
                .filter { idMap.containsKey(it.messageId) }
                .map { it.copy(id = newId(), messageId = idMap.getValue(it.messageId)) }
            if (copies.isNotEmpty()) atts.insertAll(copies)
            val tagLinks = ft.getLinks().filter { it.conversationId == convId }.map { it.copy(conversationId = newId) }
            if (tagLinks.isNotEmpty()) ft.insertLinks(tagLinks)
            newId
        }

    /**
     * Edit pesan user di tempat: isi diganti, semua pesan sesudahnya dihapus (lalu dijawab ulang).
     * Ringkasan dibuang bila mencakup pesan yang terhapus/diubah.
     */
    suspend fun editUserMessage(conv: ConversationEntity, messageId: String, newText: String) {
        val priv = conv.isPrivate
        val removedPaths = ArrayList<String>()
        db.withTransaction {
            val m = msgs.get(messageId) ?: return@withTransaction
            val all = msgs.getAll(conv.id)
            val idx = all.indexOfFirst { it.id == messageId }
            val after = all.drop(idx + 1).map { it.id }.toSet()
            atts.getForConversation(conv.id).filter { it.messageId in after }.forEach { removedPaths.add(it.localPath) }
            msgs.update(sealMsg(unsealMsg(m, priv).copy(content = newText.trim()), priv))
            msgs.deleteAfter(conv.id, m.createdAt)
            val sumIdx = all.indexOfFirst { it.id == conv.summaryUpToMessageId }
            if (sumIdx >= idx) convs.update(sealConv(conv.copy(summary = null, summaryUpToMessageId = null)))
        }
        cleanupFiles(removedPaths)
    }

    /** Hapus jawaban AI di akhir percakapan (setelah pesan user terakhir), untuk "ulangi". */
    suspend fun deleteTrailingAssistant(convId: String) {
        val all = msgs.getAll(convId)
        val lastUser = all.indexOfLast { it.role == "user" }
        all.drop(lastUser + 1).filter { it.role == "assistant" }.forEach { msgs.delete(it.id) }
    }

    suspend fun selectInGroup(groupId: String, messageId: String) = msgs.selectInGroup(groupId, messageId)

    // ---------- Pesan ----------

    fun observeMessages(convId: String, isPrivate: Boolean): Flow<List<MessageEntity>> =
        msgs.observe(convId).map { list -> list.map { unsealMsg(it, isPrivate) } }

    suspend fun getMessages(convId: String, isPrivate: Boolean): List<MessageEntity> =
        msgs.getAll(convId).map { unsealMsg(it, isPrivate) }

    suspend fun insertMessage(m: MessageEntity, isPrivate: Boolean) = msgs.insert(sealMsg(m, isPrivate))

    suspend fun updateMessage(m: MessageEntity, isPrivate: Boolean) = msgs.update(sealMsg(m, isPrivate))

    suspend fun updateStreaming(id: String, content: String, reasoning: String?, status: String, isPrivate: Boolean) =
        msgs.updateStreaming(
            id,
            if (isPrivate) crypto.seal(content) else content,
            reasoning?.let { if (isPrivate) crypto.seal(it) else it },
            status
        )

    suspend fun getMessage(id: String, isPrivate: Boolean): MessageEntity? = msgs.get(id)?.let { unsealMsg(it, isPrivate) }

    suspend fun deleteMessage(id: String) = msgs.delete(id)

    suspend fun setBookmark(id: String, b: Boolean) = msgs.setBookmark(id, b)

    fun observeBookmarked(): Flow<List<MessageEntity>> = msgs.observeBookmarked()

    // ---------- Lampiran ----------

    fun observeAttachments(convId: String, isPrivate: Boolean): Flow<List<AttachmentEntity>> =
        atts.observeForConversation(convId).map { list ->
            if (isPrivate) list.map { a -> a.copy(extractedText = a.extractedText?.let { crypto.unseal(it) }) } else list
        }

    suspend fun getAttachments(convId: String, isPrivate: Boolean): List<AttachmentEntity> =
        atts.getForConversation(convId).map { a ->
            if (isPrivate) a.copy(extractedText = a.extractedText?.let { crypto.unseal(it) }) else a
        }

    suspend fun insertAttachments(items: List<AttachmentEntity>, isPrivate: Boolean) {
        if (items.isEmpty()) return
        atts.insertAll(if (isPrivate) items.map { a -> a.copy(extractedText = a.extractedText?.let { crypto.seal(it) }) } else items)
    }

    // ---------- Folder & tag ----------

    fun observeFolders(): Flow<List<FolderEntity>> = ft.observeFolders()
    fun observeTags(): Flow<List<TagEntity>> = ft.observeTags()
    fun observeTagsFor(convId: String): Flow<List<TagEntity>> = ft.observeTagsFor(convId)

    suspend fun createFolder(name: String): FolderEntity {
        val f = FolderEntity("f_" + newId().take(8), name.trim(), (ft.getFolders().maxOfOrNull { it.sortOrder } ?: 0) + 1)
        ft.upsertFolder(f)
        return f
    }

    suspend fun renameFolder(f: FolderEntity, name: String) = ft.upsertFolder(f.copy(name = name.trim()))

    suspend fun deleteFolder(id: String) {
        db.withTransaction {
            convs.clearFolder(id)
            ft.deleteFolder(id)
        }
    }

    suspend fun setFolder(convId: String, folderId: String?) = convs.setFolder(convId, folderId)

    suspend fun createTag(name: String): TagEntity {
        val t = TagEntity("t_" + newId().take(8), name.trim().removePrefix("#"))
        ft.upsertTag(t)
        return t
    }

    suspend fun renameTag(t: TagEntity, name: String) = ft.upsertTag(t.copy(name = name.trim().removePrefix("#")))

    suspend fun deleteTag(id: String) {
        db.withTransaction {
            ft.deleteLinksForTag(id)
            ft.deleteTag(id)
        }
    }

    suspend fun setTags(convId: String, tagIds: Set<String>) {
        db.withTransaction {
            ft.deleteLinksForConversation(convId)
            ft.insertLinks(tagIds.map { ConversationTagEntity(convId, it) })
        }
    }

    // ---------- Pemakaian ----------

    suspend fun logUsage(u: UsageLogEntity) = usage.insert(u)
    fun usageByModel(since: Long): Flow<List<UsageRow>> = usage.byModel(since)
    fun usageByConversation(since: Long): Flow<List<UsageRow>> = usage.byConversation(since)
    fun usageInConversation(convId: String): Flow<List<UsageRow>> = usage.byModelInConversation(convId)
    suspend fun totalCostSince(since: Long): Long = usage.totalCostSince(since)
    fun observeTotalCostSince(since: Long): Flow<Long> = usage.observeTotalCostSince(since)
}
