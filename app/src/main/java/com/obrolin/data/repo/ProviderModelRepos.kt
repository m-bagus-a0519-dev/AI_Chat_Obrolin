package com.obrolin.data.repo

import androidx.room.withTransaction
import com.obrolin.data.db.AppDatabase
import com.obrolin.data.db.ModelEntity
import com.obrolin.data.db.ProviderEntity
import com.obrolin.data.remote.ApiClient
import com.obrolin.data.remote.AppError
import com.obrolin.data.secure.ApiKeyStore
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.UUID
import kotlin.math.roundToLong

const val NUSAGATE_ID = "nusagate"
const val NUSAGATE_URL = "https://api.nusagate.com/v1"

/** Kenari punya server tools (web search dll) dan harga dalam micro-IDR. */
fun ProviderEntity.isKenari(): Boolean = baseUrl.contains("kenari.id", ignoreCase = true)

class ProviderRepository(
    private val db: AppDatabase,
    private val keys: ApiKeyStore
) {
    private val dao = db.providers()

    val all: Flow<List<ProviderEntity>> = dao.observeAll()
    val active: Flow<ProviderEntity?> = dao.observeActive()

    /** Pastikan NusaGate bawaan ada dan ada satu penyedia aktif. */
    suspend fun ensureDefaults() {
        if (dao.get(NUSAGATE_ID) == null) {
            dao.upsert(
                ProviderEntity(
                    id = NUSAGATE_ID, name = "NusaGate", baseUrl = NUSAGATE_URL,
                    keyStorage = "secure", isActive = dao.getActive() == null, builtIn = true,
                    lastModelId = "gpt-6-luna"
                )
            )
        }
        if (dao.getActive() == null) activate(NUSAGATE_ID)
    }

    suspend fun getActive(): ProviderEntity? = dao.getActive()
    suspend fun get(id: String): ProviderEntity? = dao.get(id)
    suspend fun getAll(): List<ProviderEntity> = dao.getAll()

    suspend fun activate(id: String) {
        db.withTransaction {
            dao.deactivateAll()
            dao.activate(id)
        }
    }

    fun keyFor(p: ProviderEntity): String? = keys.get(p.id, p.keyStorage)

    suspend fun save(p: ProviderEntity, newKey: String?, oldStorage: String?) {
        if (oldStorage != null && oldStorage != p.keyStorage) keys.move(p.id, oldStorage, p.keyStorage)
        if (newKey != null) keys.set(p.id, p.keyStorage, newKey)
        dao.upsert(p)
    }

    suspend fun insertIgnore(items: List<ProviderEntity>) = dao.insertIgnore(items)

    suspend fun delete(p: ProviderEntity) {
        if (p.builtIn) return
        val wasActive = p.isActive
        keys.clear(p.id)
        db.models().deleteAllFor(p.id)
        dao.delete(p.id)
        if (wasActive) activate(NUSAGATE_ID)
    }

    fun clearKey(p: ProviderEntity) = keys.clear(p.id)

    suspend fun setLastModel(providerId: String, modelId: String) = dao.setLastModel(providerId, modelId)

    fun newId(): String = "p_" + UUID.randomUUID().toString().take(8)
}

class ModelRepository(
    private val db: AppDatabase,
    private val api: ApiClient
) {
    private val dao = db.models()

    fun observe(providerId: String): Flow<List<ModelEntity>> = dao.observe(providerId)
    suspend fun get(providerId: String, id: String): ModelEntity? = dao.get(providerId, id)
    suspend fun getAll(providerId: String): List<ModelEntity> = dao.getAll(providerId)

    /** Isi tabel model NusaGate dari tabel harga penyedia bila masih kosong (agar jalan offline). */
    suspend fun seedFallback() {
        if (dao.getAll(NUSAGATE_ID).isEmpty()) dao.upsertAll(NusaGateCatalog.models)
    }

    /** Muat ulang dari GET /models. Mengembalikan jumlah model chat yang tersimpan. */
    suspend fun refresh(p: ProviderEntity, apiKey: String): Int {
        val raw = api.listModels(p.baseUrl, apiKey, p.id == NUSAGATE_ID)
        val old = dao.getAll(p.id).associateBy { it.id }
        val fallback = if (p.id == NUSAGATE_ID) NusaGateCatalog.models.associateBy { it.id } else emptyMap()
        val parsed = ModelParser.parse(raw, p.id, p.id == NUSAGATE_ID, fallback, old, System.currentTimeMillis())
        if (parsed.isEmpty()) throw AppError.Unknown(200, "Daftar model kosong atau formatnya tidak dikenali")
        db.withTransaction {
            dao.deleteFetched(p.id)
            dao.upsertAll(parsed)
        }
        return parsed.size
    }

    suspend fun addManual(providerId: String, id: String, inPrice: Long?, outPrice: Long?, vision: Boolean) {
        dao.upsertAll(listOf(ModelEntity(providerId, id.trim(), inPrice, outPrice, null, vision, manual = true)))
    }

    suspend fun delete(providerId: String, id: String) = dao.delete(providerId, id)
}

/**
 * Parser GET /models yang defensif (fungsi murni, mudah dites).
 * - Format OpenAI ({"data":[...]}) atau array langsung.
 * - Model yang punya "endpoints" tanpa "chat" (gambar/audio/video) dilewati.
 * - Harga Kenari: pricing.unit = "micro_idr_per_1m_tokens" -> dibagi 1.000.000 jadi Rp per 1 juta token;
 *   pricing.free = true -> Rp0.
 * - NusaGate: tabel harga resmi didahulukan (satuan API belum terdokumentasi).
 * - Penyedia lain tanpa satuan jelas: harga lama/manual dipertahankan.
 */
object ModelParser {
    const val MICRO_IDR_PER_1M = "micro_idr_per_1m_tokens"

    fun parse(
        raw: JsonElement,
        providerId: String,
        isNusaGate: Boolean,
        fallback: Map<String, ModelEntity>,
        old: Map<String, ModelEntity>,
        now: Long
    ): List<ModelEntity> {
        val list: List<JsonObject> = when (raw) {
            is JsonArray -> raw.mapNotNull { it as? JsonObject }
            is JsonObject -> ((raw["data"] ?: raw["models"]) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            else -> emptyList()
        }
        return list.mapNotNull { o ->
            val id = o.str("id", "model", "name") ?: return@mapNotNull null
            val endpoints = o["endpoints"] as? JsonArray
            if (endpoints != null && endpoints.none { (it as? JsonPrimitive)?.contentOrNull == "chat" }) return@mapNotNull null

            val pricing = (o["pricing"] as? JsonObject) ?: (o["price"] as? JsonObject)
            val unit = pricing?.str("unit")
            val free = (pricing?.get("free") as? JsonPrimitive)?.booleanOrNull == true || id.endsWith(":free")
            val fb = fallback[id]
            val prev = old[id]

            val (inP, outP) = when {
                fb != null -> fb.inputPricePerM to fb.outputPricePerM
                unit == MICRO_IDR_PER_1M && pricing != null ->
                    pricing.num("input")?.let { (it / 1_000_000.0).roundToLong() } to
                        pricing.num("output")?.let { (it / 1_000_000.0).roundToLong() }
                free -> 0L to 0L
                isNusaGate && pricing != null ->
                    pricing.num("input", "prompt")?.takeIf { it >= 1 }?.toLong() to
                        pricing.num("output", "completion")?.takeIf { it >= 1 }?.toLong()
                else -> prev?.inputPricePerM to prev?.outputPricePerM
            }

            ModelEntity(
                providerId = providerId,
                id = id,
                inputPricePerM = inP ?: prev?.inputPricePerM,
                outputPricePerM = outP ?: prev?.outputPricePerM,
                contextLength = o.num("context_length", "context_window", "max_context", "context")?.toInt()
                    ?: fb?.contextLength ?: prev?.contextLength,
                vision = detectVision(o) ?: fb?.vision ?: prev?.vision ?: false,
                manual = prev?.manual ?: false,
                rawJson = o.toString(),
                fetchedAt = now,
                toolCall = detectToolCall(o) ?: prev?.toolCall
            )
        }
    }

    /** Kenari: "tool_call": true/false. Gaya OpenRouter: supported_parameters berisi "tools". */
    fun detectToolCall(o: JsonObject): Boolean? {
        for (k in listOf("tool_call", "tool_calls", "function_calling", "supports_tools")) {
            (o[k] as? JsonPrimitive)?.booleanOrNull?.let { return it }
        }
        (o["capabilities"] as? JsonObject)?.let { cap ->
            for (k in listOf("tool_call", "tools", "function_calling")) (cap[k] as? JsonPrimitive)?.booleanOrNull?.let { return it }
        }
        (o["supported_parameters"] as? JsonArray)?.let { arr ->
            return arr.any { (it as? JsonPrimitive)?.contentOrNull == "tools" }
        }
        return null
    }

    /** modalities.input (Kenari) lebih akurat; selain itu cari kata image/vision di field modalitas. */
    fun detectVision(o: JsonObject): Boolean? {
        val mod = o["modalities"]
        if (mod is JsonObject) {
            val input = mod["input"] as? JsonArray
            if (input != null) return input.any { (it as? JsonPrimitive)?.contentOrNull == "image" }
        }
        for (k in listOf("modalities", "input_modalities", "modality")) {
            val v = o[k] ?: (o["architecture"] as? JsonObject)?.get(k) ?: continue
            val text = v.toString().lowercase()
            return text.contains("image") || text.contains("vision") || text.contains("gambar")
        }
        return null
    }

    private fun JsonObject.str(vararg ks: String): String? =
        ks.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }

    private fun JsonObject.num(vararg ks: String): Double? =
        ks.firstNotNullOfOrNull { k ->
            (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
        }
}

/** Tabel harga dari penyedia (Rp per 1 juta token). Dipakai sebagai fallback. */
object NusaGateCatalog {
    private fun m(id: String, i: Long, o: Long, ctx: Int, vision: Boolean) =
        ModelEntity(NUSAGATE_ID, id, i, o, ctx, vision, manual = false)

    val models = listOf(
        m("gpt-6-luna", 850, 4_300, 1_049_000, true),
        m("qwen3.8-27b", 1_000, 10_000, 262_000, false),
        m("glm-5.3-flash", 1_100, 3_000, 1_049_000, true),
        m("deepseek-v4.1-flash", 1_500, 6_000, 1_049_000, true),
        m("qwen3.8-flash", 1_550, 4_800, 1_049_000, true),
        m("glm-5.3-flash:fenrir", 1_600, 5_000, 1_049_000, true),
        m("gpt-5.6-luna", 2_000, 14_900, 1_050_000, true),
        m("minimax-m3.1-flash", 2_300, 8_300, 1_049_000, true),
        m("deepseek-v4.1-flash:fenrir", 3_500, 13_000, 1_049_000, true),
        m("minimax-m3", 4_500, 18_000, 1_049_000, true),
        m("deepseek-v4.1-flash:netra", 5_200, 20_800, 1_049_000, true),
        m("deepseek-v4.1-flash-uncensored", 7_500, 23_000, 1_049_000, true),
        m("deepseek-v4-pro", 7_700, 23_000, 1_049_000, false),
        m("gemini-3.8-flash", 8_000, 30_500, 1_049_000, true),
        m("gpt-6.2-sol", 9_500, 58_000, 1_050_000, true),
        m("gpt-6.1-terra", 12_000, 40_000, 1_049_000, true),
        m("gpt-6.1-sol", 13_000, 78_000, 1_049_000, true),
        m("glm-5.3", 14_400, 45_000, 1_049_000, false),
        m("glm-5.4", 14_400, 45_000, 1_049_000, true),
        m("qwen3.8-max", 20_500, 62_000, 131_000, false),
        m("qwen3.8-max-0902", 20_500, 62_000, 1_049_000, true),
        m("grok-4.7", 21_000, 53_500, 1_049_000, true),
        m("gpt-5.6-terra", 21_000, 92_000, 1_050_000, true),
        m("kimi-k3.1-pro", 30_000, 150_000, 1_049_000, true),
        m("kimi-k3", 30_500, 160_000, 1_049_000, true),
        m("gpt-5.6-sol", 46_000, 131_000, 1_050_000, true),
        m("gpt-6.2-astra", 60_000, 310_000, 272_000, true)
    )
}
