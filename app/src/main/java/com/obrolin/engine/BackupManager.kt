package com.obrolin.engine

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import com.obrolin.AppContainer
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.ConversationTagEntity
import com.obrolin.data.db.FolderEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.ModelEntity
import com.obrolin.data.db.ProviderEntity
import com.obrolin.data.db.TagEntity
import com.obrolin.data.db.UsageLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup ke satu file JSON (opsional bersandi AES-GCM + PBKDF2).
 * - API key TIDAK pernah ikut.
 * - Chat privat hanya ikut bila file diberi sandi (isinya didekripsi dari kunci HP ini,
 *   lalu dienkripsi ulang dengan kunci HP tujuan saat impor).
 * - Impor menggabungkan berdasarkan ID: data yang sudah ada tidak ditimpa, impor ulang tidak menggandakan.
 * - File gambar lampiran tidak ikut (hanya teks hasil ekstraksi & nama file).
 */
class BackupManager(private val ctx: Context, private val c: AppContainer) {

    data class Result(val conversations: Int, val messages: Int)

    class NeedPassword : Exception("File backup ini bersandi. Masukkan sandinya.")
    class WrongPassword : Exception("Sandi salah atau file rusak.")

    companion object {
        const val MAGIC = "OBROLIN-ENC1:"
        private const val ITER = 120_000
    }

    // ---------------- Ekspor ----------------

    suspend fun export(uri: Uri, includePrivate: Boolean, password: String?): Result = withContext(Dispatchers.IO) {
        val db = c.db
        val convs = db.conversations().getAll().filter { includePrivate && !password.isNullOrBlank() || !it.isPrivate }
        val convIds = convs.map { it.id }.toSet()
        val privIds = convs.filter { it.isPrivate }.map { it.id }.toSet()
        val msgs = db.messages().getEverything().filter { it.conversationId in convIds }
        val msgConv = msgs.associate { it.id to it.conversationId }
        val atts = db.attachments().getEverything().filter { it.messageId in msgConv.keys }
        val usage = db.usage().getEverything().filter { !it.isPrivate || privIds.isNotEmpty() }
        val ft = db.foldersTags()

        val root = buildJsonObject {
            put("app", "Obrolin")
            put("schemaVersion", 1)
            put("exportedAt", System.currentTimeMillis())
            put("providers", buildJsonArray { c.providers.getAll().forEach { add(providerJson(it)) } })
            put("models", buildJsonArray { db.models().getAllManual().forEach { add(modelJson(it)) } })
            put("folders", buildJsonArray { ft.getFolders().forEach { add(buildJsonObject { put("id", it.id); put("name", it.name); put("sortOrder", it.sortOrder) }) } })
            put("tags", buildJsonArray { ft.getTags().forEach { add(buildJsonObject { put("id", it.id); put("name", it.name) }) } })
            put("conversationTags", buildJsonArray {
                ft.getLinks().filter { it.conversationId in convIds }.forEach {
                    add(buildJsonObject { put("conversationId", it.conversationId); put("tagId", it.tagId) })
                }
            })
            put("conversations", buildJsonArray {
                convs.forEach { cv ->
                    val plain = if (cv.isPrivate) cv.copy(title = c.chats.unseal(cv.title), summary = cv.summary?.let { c.chats.unseal(it) }) else cv
                    add(convJson(plain))
                }
            })
            put("messages", buildJsonArray {
                msgs.forEach { m ->
                    val priv = m.conversationId in privIds
                    val plain = if (priv) m.copy(content = c.chats.unseal(m.content), reasoning = m.reasoning?.let { c.chats.unseal(it) }, toolTrace = m.toolTrace?.let { c.chats.unseal(it) }) else m
                    add(messageJson(plain))
                }
            })
            put("attachments", buildJsonArray {
                atts.forEach { a ->
                    val priv = msgConv[a.messageId] in privIds
                    add(attachmentJson(if (priv) a.copy(extractedText = a.extractedText?.let { c.chats.unseal(it) }) else a))
                }
            })
            put("usage", buildJsonArray { usage.forEach { add(usageJson(it)) } })
        }
        var text = root.toString()
        if (!password.isNullOrBlank()) text = encrypt(text, password)
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("File tidak bisa ditulis")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        Result(convs.size, msgs.size)
    }

    // ---------------- Impor ----------------

    suspend fun isEncrypted(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(MAGIC.length)
            val n = input.read(head)
            n == MAGIC.length && String(head, Charsets.UTF_8) == MAGIC
        } ?: false
    }

    suspend fun import(uri: Uri, password: String?): Result = withContext(Dispatchers.IO) {
        val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IOException("File tidak bisa dibaca")
        val text = if (raw.startsWith(MAGIC)) {
            if (password.isNullOrBlank()) throw NeedPassword()
            decrypt(raw, password)
        } else raw
        val root = runCatching { c.json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IOException("Bukan file backup Obrolin")
        if ((root["app"] as? JsonPrimitive)?.contentOrNull != "Obrolin") throw IOException("Bukan file backup Obrolin")

        fun arr(k: String): List<JsonObject> = (root[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

        val providers = arr("providers").mapNotNull { toProvider(it) }.map { it.copy(isActive = false) }
        val models = arr("models").mapNotNull { toModel(it) }
        val folders = arr("folders").mapNotNull { o -> o.s("id")?.let { FolderEntity(it, o.s("name") ?: "Folder", o.i("sortOrder") ?: 0) } }
        val tags = arr("tags").mapNotNull { o -> o.s("id")?.let { TagEntity(it, o.s("name") ?: "tag") } }
        val links = arr("conversationTags").mapNotNull { o ->
            val cid = o.s("conversationId"); val tid = o.s("tagId")
            if (cid != null && tid != null) ConversationTagEntity(cid, tid) else null
        }
        val convs = arr("conversations").mapNotNull { toConversation(it) }
        val privIds = convs.filter { it.isPrivate }.map { it.id }.toSet()
        val msgs = arr("messages").mapNotNull { toMessage(it) }
        val msgConv = msgs.associate { it.id to it.conversationId }
        val atts = arr("attachments").mapNotNull { toAttachment(it) }
        val usage = arr("usage").mapNotNull { toUsage(it) }

        var newConvs = 0
        var newMsgs = 0
        val db = c.db
        db.withTransaction {
            db.providers().insertIgnore(providers)
            db.models().insertIgnore(models)
            db.foldersTags().insertFoldersIgnore(folders)
            db.foldersTags().insertTagsIgnore(tags)
            val existingConv = db.conversations().getAll().map { it.id }.toSet()
            db.conversations().insertIgnore(convs.map { cv ->
                if (cv.isPrivate) cv.copy(title = c.chats.seal(cv.title), summary = cv.summary?.let { c.chats.seal(it) }) else cv
            })
            newConvs = convs.count { it.id !in existingConv }
            db.foldersTags().insertLinks(links)
            val existingMsg = db.messages().getEverything().map { it.id }.toSet()
            db.messages().insertIgnore(msgs.map { m ->
                if (m.conversationId in privIds) m.copy(content = c.chats.seal(m.content), reasoning = m.reasoning?.let { c.chats.seal(it) }, toolTrace = m.toolTrace?.let { c.chats.seal(it) }) else m
            })
            newMsgs = msgs.count { it.id !in existingMsg }
            db.attachments().insertIgnore(atts.filter { msgConv.containsKey(it.messageId) }.map { a ->
                if (msgConv[a.messageId] in privIds) a.copy(extractedText = a.extractedText?.let { c.chats.seal(it) }) else a
            })
            db.usage().insertIgnore(usage)
        }
        Result(newConvs, newMsgs)
    }

    // ---------------- Enkripsi file ----------------

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITER, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun encrypt(plain: String, password: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return MAGIC + Base64.encodeToString(salt + iv + ct, Base64.NO_WRAP)
    }

    private fun decrypt(text: String, password: String): String = try {
        val bytes = Base64.decode(text.removePrefix(MAGIC).trim(), Base64.NO_WRAP)
        val salt = bytes.copyOfRange(0, 16)
        val iv = bytes.copyOfRange(16, 28)
        val ct = bytes.copyOfRange(28, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    } catch (e: Exception) {
        throw WrongPassword()
    }

    // ---------------- JSON <-> entity ----------------

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.l(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.b(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull

    private fun providerJson(p: ProviderEntity) = buildJsonObject {
        put("id", p.id); put("name", p.name); put("baseUrl", p.baseUrl); put("keyStorage", p.keyStorage)
        put("builtIn", p.builtIn); put("lastModelId", p.lastModelId); put("createdAt", p.createdAt)
    }

    private fun toProvider(o: JsonObject): ProviderEntity? {
        val id = o.s("id") ?: return null
        return ProviderEntity(
            id = id, name = o.s("name") ?: id, baseUrl = o.s("baseUrl") ?: return null,
            keyStorage = o.s("keyStorage") ?: "secure", isActive = false, builtIn = o.b("builtIn") ?: false,
            lastModelId = o.s("lastModelId"), createdAt = o.l("createdAt") ?: System.currentTimeMillis()
        )
    }

    private fun modelJson(m: ModelEntity) = buildJsonObject {
        put("providerId", m.providerId); put("id", m.id); put("inputPricePerM", m.inputPricePerM)
        put("outputPricePerM", m.outputPricePerM); put("contextLength", m.contextLength); put("vision", m.vision)
    }

    private fun toModel(o: JsonObject): ModelEntity? {
        val pid = o.s("providerId") ?: return null
        val id = o.s("id") ?: return null
        return ModelEntity(pid, id, o.l("inputPricePerM"), o.l("outputPricePerM"), o.i("contextLength"), o.b("vision") ?: false, manual = true)
    }

    private fun convJson(cv: ConversationEntity) = buildJsonObject {
        put("id", cv.id); put("title", cv.title); put("providerId", cv.providerId); put("modelId", cv.modelId)
        put("systemPrompt", cv.systemPrompt); put("pinned", cv.pinned); put("isPrivate", cv.isPrivate)
        put("createdAt", cv.createdAt); put("updatedAt", cv.updatedAt)
        put("forkedFromConversationId", cv.forkedFromConversationId); put("forkedFromMessageId", cv.forkedFromMessageId)
        put("folderId", cv.folderId); put("summary", cv.summary); put("summaryUpToMessageId", cv.summaryUpToMessageId)
        put("autoTitled", cv.autoTitled)
    }

    private fun toConversation(o: JsonObject): ConversationEntity? {
        val id = o.s("id") ?: return null
        val now = System.currentTimeMillis()
        return ConversationEntity(
            id = id, title = o.s("title") ?: "Percakapan", providerId = o.s("providerId") ?: "nusagate",
            modelId = o.s("modelId") ?: "", systemPrompt = o.s("systemPrompt"), pinned = o.b("pinned") ?: false,
            isPrivate = o.b("isPrivate") ?: false, createdAt = o.l("createdAt") ?: now, updatedAt = o.l("updatedAt") ?: now,
            forkedFromConversationId = o.s("forkedFromConversationId"), forkedFromMessageId = o.s("forkedFromMessageId"),
            folderId = o.s("folderId"), summary = o.s("summary"), summaryUpToMessageId = o.s("summaryUpToMessageId"),
            autoTitled = o.b("autoTitled") ?: true
        )
    }

    private fun messageJson(m: MessageEntity) = buildJsonObject {
        put("id", m.id); put("conversationId", m.conversationId); put("role", m.role); put("content", m.content)
        put("status", m.status); put("providerId", m.providerId); put("modelId", m.modelId)
        put("promptTokens", m.promptTokens); put("completionTokens", m.completionTokens)
        put("costRupiah", m.costRupiah); put("costEstimated", m.costEstimated); put("errorMessage", m.errorMessage)
        put("bookmarked", m.bookmarked); put("createdAt", m.createdAt); put("reasoning", m.reasoning)
        put("sourcesJson", m.sourcesJson); put("compareGroupId", m.compareGroupId); put("isSelected", m.isSelected)
        put("toolTrace", m.toolTrace)
    }

    private fun toMessage(o: JsonObject): MessageEntity? {
        val id = o.s("id") ?: return null
        val status = o.s("status") ?: "DONE"
        return MessageEntity(
            id = id, conversationId = o.s("conversationId") ?: return null, role = o.s("role") ?: return null,
            content = o.s("content") ?: "", status = if (status == "STREAMING") "STOPPED" else status,
            providerId = o.s("providerId"), modelId = o.s("modelId"), promptTokens = o.i("promptTokens"),
            completionTokens = o.i("completionTokens"), costRupiah = o.l("costRupiah"),
            costEstimated = o.b("costEstimated") ?: false, errorMessage = o.s("errorMessage"),
            bookmarked = o.b("bookmarked") ?: false, createdAt = o.l("createdAt") ?: 0L,
            reasoning = o.s("reasoning"), sourcesJson = o.s("sourcesJson"),
            compareGroupId = o.s("compareGroupId"), isSelected = o.b("isSelected") ?: true,
            toolTrace = o.s("toolTrace")
        )
    }

    private fun attachmentJson(a: AttachmentEntity) = buildJsonObject {
        put("id", a.id); put("messageId", a.messageId); put("fileName", a.fileName); put("mimeType", a.mimeType)
        put("localPath", a.localPath); put("kind", a.kind); put("extractedText", a.extractedText)
        put("pageCount", a.pageCount); put("estTokens", a.estTokens)
    }

    private fun toAttachment(o: JsonObject): AttachmentEntity? {
        val id = o.s("id") ?: return null
        return AttachmentEntity(
            id = id, messageId = o.s("messageId") ?: return null, fileName = o.s("fileName") ?: "file",
            mimeType = o.s("mimeType") ?: "application/octet-stream", localPath = o.s("localPath") ?: "",
            kind = o.s("kind") ?: "text", extractedText = o.s("extractedText"), pageCount = o.i("pageCount"),
            estTokens = o.i("estTokens") ?: 0
        )
    }

    private fun usageJson(u: UsageLogEntity) = buildJsonObject {
        put("id", u.id); put("conversationId", u.conversationId); put("conversationTitle", u.conversationTitle)
        put("isPrivate", u.isPrivate); put("providerId", u.providerId); put("modelId", u.modelId); put("kind", u.kind)
        put("inputTokens", u.inputTokens); put("outputTokens", u.outputTokens); put("costRupiah", u.costRupiah)
        put("estimated", u.estimated); put("createdAt", u.createdAt)
    }

    private fun toUsage(o: JsonObject): UsageLogEntity? = UsageLogEntity(
        id = o.l("id") ?: 0L, conversationId = o.s("conversationId"), conversationTitle = o.s("conversationTitle"),
        isPrivate = o.b("isPrivate") ?: false, providerId = o.s("providerId") ?: return null,
        modelId = o.s("modelId") ?: return null, kind = o.s("kind") ?: "chat",
        inputTokens = o.i("inputTokens") ?: 0, outputTokens = o.i("outputTokens") ?: 0,
        costRupiah = o.l("costRupiah"), estimated = o.b("estimated") ?: false, createdAt = o.l("createdAt") ?: 0L
    )
}
