package com.obrolin.domain

import android.util.Base64
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.ModelEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.Locale
import kotlin.math.ceil

object Tokens {
    /** Estimasi kasar: karakter ÷ 3,5. Angka pasti tetap dari usage penyedia. */
    fun estimate(text: String): Int = ceil(text.length / 3.5).toInt()
    const val PER_IMAGE = 1_000
}

object Cost {
    /** Biaya = token × harga per 1 juta token, dibulatkan ke atas. null bila harga tidak diketahui. */
    fun rupiah(input: Int, output: Int, model: ModelEntity?): Long? {
        val i = model?.inputPricePerM ?: return null
        val o = model.outputPricePerM ?: return null
        return ceil((input.toDouble() * i + output.toDouble() * o) / 1_000_000.0).toLong()
    }

    /** 1284 -> "Rp1.284", null -> "—" (format Indonesia, tidak tergantung bahasa HP). */
    fun format(rp: Long?): String {
        if (rp == null) return "—"
        return "Rp" + String.format(Locale.US, "%,d", rp).replace(',', '.')
    }

    /** 950 -> "950", 1240 -> "1,2K", 16000 -> "16K", 1050000 -> "1,1M" (",0" dibuang). */
    fun formatTokens(n: Long): String {
        fun short(v: Double, suffix: String): String {
            val t = String.format(Locale.US, "%.1f", v).removeSuffix(".0").replace('.', ',')
            return t + suffix
        }
        return when {
            n >= 1_000_000 -> short(n / 1_000_000.0, "M")
            n >= 1_000 -> short(n / 1_000.0, "K")
            else -> n.toString()
        }
    }
}

data class BuiltContext(
    val messages: JsonArray,
    val estTokens: Int,
    val trimmed: Boolean,
    /** Pesan yang tidak muat (setelah batas ringkasan); kandidat untuk diringkas. */
    val dropped: List<MessageEntity>
)

object ContextBuilder {

    /** Pesan yang ikut konteks: semua pesan user + jawaban AI yang valid dan dipilih (bukan alternatif Bandingkan). */
    fun usable(history: List<MessageEntity>): List<MessageEntity> = history.filter {
        it.role == "user" ||
            (it.role == "assistant" && it.content.isNotBlank() && it.status != "ERROR" && it.isSelected)
    }

    /**
     * Susun pesan yang dikirim:
     * system prompt (+ ringkasan pesan lama) + pesan setelah batas ringkasan yang muat dalam anggaran.
     * Gambar hanya dikirim pada pesan user terakhir (dan hanya untuk model vision).
     */
    fun build(
        systemPrompt: String?,
        history: List<MessageEntity>,
        attachments: Map<String, List<AttachmentEntity>>,
        budget: Int,
        vision: Boolean,
        summary: String? = null,
        summaryUpToId: String? = null
    ): BuiltContext {
        val all = usable(history)
        val sumIdx = if (summary.isNullOrBlank() || summaryUpToId == null) -1 else all.indexOfFirst { it.id == summaryUpToId }
        val useSummary = sumIdx >= 0
        val consider = if (useSummary) all.drop(sumIdx + 1) else all
        val lastUserId = consider.lastOrNull { it.role == "user" }?.id

        data class Item(val msg: MessageEntity, val json: JsonObject, val tokens: Int)

        val items = consider.map { m ->
            val files = attachments[m.id].orEmpty()
            if (m.role == "user") {
                val textFiles = files.filter { it.kind == "text" }
                val images = files.filter { it.kind == "image" }
                val sb = StringBuilder()
                textFiles.forEach { f ->
                    sb.append("<file name=\"").append(f.fileName).append("\"")
                    f.pageCount?.let { sb.append(" pages=\"").append(it).append("\"") }
                    sb.append(">\n").append(f.extractedText.orEmpty()).append("\n</file>\n\n")
                }
                val sendImages = vision && m.id == lastUserId && images.isNotEmpty()
                if (!sendImages) images.forEach { sb.append("[gambar terlampir: ").append(it.fileName).append("]\n") }
                sb.append(m.content)
                val text = sb.toString()
                if (sendImages) {
                    val json = buildJsonObject {
                        put("role", "user")
                        put("content", buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", text) })
                            images.forEach { img ->
                                val b64 = runCatching {
                                    Base64.encodeToString(File(img.localPath).readBytes(), Base64.NO_WRAP)
                                }.getOrNull()
                                if (b64 != null) add(buildJsonObject {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$b64") }
                                })
                            }
                        })
                    }
                    Item(m, json, Tokens.estimate(text) + images.size * Tokens.PER_IMAGE)
                } else {
                    Item(m, buildJsonObject { put("role", "user"); put("content", text) }, Tokens.estimate(text))
                }
            } else {
                Item(m, buildJsonObject { put("role", "assistant"); put("content", m.content) }, Tokens.estimate(m.content))
            }
        }

        val sysText = buildString {
            if (!systemPrompt.isNullOrBlank()) append(systemPrompt.trim())
            if (useSummary) {
                if (isNotEmpty()) append("\n\n")
                append("Ringkasan percakapan sebelumnya (pesan lama tidak dikirim ulang):\n").append(summary!!.trim())
            }
        }
        val sysTokens = if (sysText.isEmpty()) 0 else Tokens.estimate(sysText)

        val chosen = ArrayList<Item>()
        var total = sysTokens
        var trimmed = false
        for ((index, item) in items.withIndex().reversed()) {
            val isLast = index == items.lastIndex
            if (budget > 0 && !isLast && total + item.tokens > budget) {
                trimmed = true
                break
            }
            chosen.add(item)
            total += item.tokens
        }
        chosen.reverse()
        // Model chat mengharapkan giliran pertama (setelah system) dari user.
        while (chosen.isNotEmpty() && chosen.first().msg.role == "assistant") {
            total -= chosen.first().tokens
            chosen.removeAt(0)
            trimmed = true
        }
        val droppedCount = items.size - chosen.size
        val dropped = items.take(droppedCount).map { it.msg }

        val arr = buildJsonArray {
            if (sysText.isNotEmpty()) add(buildJsonObject { put("role", "system"); put("content", sysText) })
            chosen.forEach { add(it.json) }
        }
        return BuiltContext(arr, total, trimmed, dropped)
    }
}

/** Prompt untuk tugas utilitas (judul & ringkasan). */
object UtilityPrompts {
    fun title(firstUser: String, answer: String): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("role", "system")
            put("content", "Buat judul singkat 3-6 kata dalam bahasa yang sama dengan percakapan. Jawab hanya judulnya, tanpa tanda kutip atau titik.")
        })
        add(buildJsonObject {
            put("role", "user")
            put("content", "Pesan pengguna:\n${firstUser.take(1200)}\n\nJawaban:\n${answer.take(1200)}")
        })
    }

    fun summary(previous: String?, dropped: List<MessageEntity>): JsonArray {
        val transcript = buildString {
            dropped.forEach { m ->
                append(if (m.role == "user") "Pengguna: " else "Asisten: ")
                append(m.content.trim()).append("\n\n")
            }
        }.takeLast(48_000)
        return buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put(
                    "content",
                    "Kamu meringkas percakapan agar bisa dilanjutkan tanpa membaca ulang. Tulis ringkasan padat (maksimal 250 kata) " +
                        "dalam bahasa percakapan: fakta penting, keputusan, preferensi pengguna, angka, nama file, dan pertanyaan yang belum selesai. " +
                        "Gabungkan dengan ringkasan sebelumnya bila ada. Jawab hanya ringkasannya."
                )
            })
            add(buildJsonObject {
                put("role", "user")
                put("content", (previous?.let { "Ringkasan sebelumnya:\n$it\n\n" } ?: "") + "Percakapan baru yang perlu diringkas:\n$transcript")
            })
        }
    }

    fun cleanTitle(raw: String): String =
        raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            .trim().trim('"', '\'', '“', '”', '*', '#', ' ', '.').take(60)
}
