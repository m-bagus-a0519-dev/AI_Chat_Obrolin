package com.obrolin.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Penyedia API. Hanya satu yang boleh aktif (dijaga di ProviderRepository). */
@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseUrl: String,
    /** "plain" (opsi Mudah) atau "secure" (opsi Aman). */
    val keyStorage: String = "secure",
    val isActive: Boolean = false,
    val builtIn: Boolean = false,
    val lastModelId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "models", primaryKeys = ["providerId", "id"])
data class ModelEntity(
    val providerId: String,
    val id: String,
    /** Rupiah per 1 juta token. null = harga tidak diketahui. */
    val inputPricePerM: Long? = null,
    val outputPricePerM: Long? = null,
    val contextLength: Int? = null,
    val vision: Boolean = false,
    val manual: Boolean = false,
    val rawJson: String? = null,
    val fetchedAt: Long = 0,
    /** v5: model mendukung function calling? null = belum diketahui (dicoba, lalu diingat bila gagal). */
    val toolCall: Boolean? = null
)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    /** Untuk chat privat, judul disimpan terenkripsi. */
    val title: String,
    val providerId: String,
    val modelId: String,
    val systemPrompt: String? = null,
    val pinned: Boolean = false,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    /** Diisi bila percakapan ini cabang dari percakapan lain (v2). */
    val forkedFromConversationId: String? = null,
    val forkedFromMessageId: String? = null,
    // ---- v4 ----
    val folderId: String? = null,
    /** Ringkasan pesan lama (terenkripsi bila privat). */
    val summary: String? = null,
    /** Pesan terakhir yang sudah tercakup dalam ringkasan. */
    val summaryUpToMessageId: String? = null,
    @ColumnInfo(defaultValue = "0") val autoTitled: Boolean = false
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** "user" | "assistant" */
    val role: String,
    /** Untuk chat privat, isi disimpan terenkripsi. */
    val content: String,
    /** SENDING | STREAMING | DONE | STOPPED | ERROR */
    val status: String,
    val providerId: String? = null,
    val modelId: String? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val costRupiah: Long? = null,
    val costEstimated: Boolean = false,
    val errorMessage: String? = null,
    val bookmarked: Boolean = false,
    val createdAt: Long,
    // ---- v4 ----
    /** Proses berpikir model (reasoning), terenkripsi bila privat. */
    val reasoning: String? = null,
    /** JSON array [{url,title}] dari tool pencarian web. */
    val sourcesJson: String? = null,
    /** Dua jawaban hasil "Bandingkan" punya grup yang sama. */
    val compareGroupId: String? = null,
    /** Jawaban yang dipakai sebagai konteks (yang tidak dipilih = false). */
    @ColumnInfo(defaultValue = "1") val isSelected: Boolean = true,
    // ---- v5 ----
    /** JSON array langkah agen [{name,code,output,error,ms}], terenkripsi bila privat. */
    val toolTrace: String? = null
)

@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(
        entity = MessageEntity::class,
        parentColumns = ["id"],
        childColumns = ["messageId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("messageId")]
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val fileName: String,
    val mimeType: String,
    val localPath: String,
    /** "text" | "image" */
    val kind: String,
    /** Teks hasil ekstraksi (terenkripsi bila chat privat). */
    val extractedText: String?,
    val pageCount: Int?,
    val estTokens: Int
)

/** Log pemakaian terpisah: tidak ikut terhapus saat percakapan dihapus. */
@Entity(tableName = "usage_log", indices = [Index("createdAt"), Index("conversationId")])
data class UsageLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String?,
    val conversationTitle: String?,
    val isPrivate: Boolean,
    val providerId: String,
    val modelId: String,
    /** "chat" | "title" | "summary" */
    val kind: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val costRupiah: Long?,
    val estimated: Boolean,
    val createdAt: Long
)

// ---- v4: folder & tag ----

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String
)

@Entity(tableName = "conversation_tags", primaryKeys = ["conversationId", "tagId"])
data class ConversationTagEntity(
    val conversationId: String,
    val tagId: String
)

/** Hasil agregasi untuk layar Pemakaian. */
data class UsageRow(
    val key: String,
    val label: String?,
    val requests: Int,
    val input: Long,
    val output: Long,
    val cost: Long?,
    val estimated: Int
)
