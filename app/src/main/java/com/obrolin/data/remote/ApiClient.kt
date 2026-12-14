package com.obrolin.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

data class UsageTokens(val prompt: Int, val completion: Int)

data class WebSource(val url: String, val title: String?)

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent
    data class Reasoning(val text: String) : ChatEvent
    data class Sources(val items: List<WebSource>) : ChatEvent
    data class Done(val usage: UsageTokens?, val finishReason: String?) : ChatEvent
    /** Potongan function call (stream mengirim nama & argumen sedikit demi sedikit per index). */
    data class ToolCallDelta(val index: Int, val id: String?, val name: String?, val arguments: String?) : ChatEvent
}

data class Completion(val text: String, val usage: UsageTokens?)

/** Error yang sudah dipetakan ke pesan manusiawi. */
sealed class AppError(message: String) : Exception(message) {
    object InvalidKey : AppError("API key tidak valid atau sudah dicabut.")
    object MissingKey : AppError("API key belum diisi. Buka Pengaturan › Penyedia.")
    object NoBalance : AppError("Saldo habis. Topup di Console penyedia.")
    object VisionUnsupported : AppError("Model ini tidak bisa membaca gambar.")
    object ModelNotFound : AppError("Model tidak ditemukan. Muat ulang daftar model lalu pilih lagi.")
    object TooLarge : AppError("Permintaan terlalu besar. Kurangi lampiran atau panjang chat.")
    data class RateLimited(val retryAfterSec: Int) : AppError("Terlalu banyak permintaan. Coba lagi sebentar.")
    data class PlanLimit(val code: String) : AppError("Batas paket tercapai ($code).")
    object UpstreamBusy : AppError("Penyedia sedang sibuk.")
    data class Network(val causeMsg: String?) : AppError("Koneksi bermasalah${causeMsg?.let { ": $it" } ?: ""}.")
    data class Unknown(val code: Int, val body: String?) : AppError("Error $code${body?.take(160)?.let { ": $it" } ?: ""}")
}

object ApiErrorParser {
    /** Baca status HTTP dulu, lalu cari code/retry_after secara defensif (root, "error", header). */
    fun parse(res: Response, json: Json, isNusaGate: Boolean): AppError {
        val text = try { res.body?.string().orEmpty() } catch (e: Exception) { "" }
        return parse(res.code, text, res.header("Retry-After"), json, isNusaGate)
    }

    fun parse(status: Int, text: String, retryAfterHeader: String?, json: Json, isNusaGate: Boolean): AppError {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val err = root?.get("error") as? JsonObject
        fun find(key: String): String? =
            ((err?.get(key) ?: root?.get(key)) as? JsonPrimitive)?.contentOrNull
        val code = find("code") ?: find("type")
        val retryAfter = find("retry_after")?.toDoubleOrNull()?.let { ceil(it).toInt() }
            ?: retryAfterHeader?.toIntOrNull() ?: 5

        if (code == "model_not_found") return AppError.ModelNotFound
        if (code == "insufficient_balance") return AppError.NoBalance
        return when (status) {
            401 -> if (code == "missing_api_key") AppError.MissingKey else AppError.InvalidKey
            402 -> AppError.NoBalance
            400 -> if (code == "vision_unsupported") AppError.VisionUnsupported
                else AppError.Unknown(400, find("message") ?: text.ifBlank { null })
            404 -> AppError.ModelNotFound
            413 -> AppError.TooLarge
            429 -> if (isNusaGate && (code == "pass_window_cap" || code == "pass_value_exhausted"))
                AppError.PlanLimit(code) else AppError.RateLimited(retryAfter)
            503 -> AppError.UpstreamBusy
            else -> AppError.Unknown(status, find("message") ?: text.ifBlank { null })
        }
    }
}

class ApiClient(private val json: Json) {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json".toMediaType()

    private fun request(baseUrl: String, path: String, apiKey: String) =
        Request.Builder()
            .url(baseUrl.trimEnd('/') + path)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")

    /**
     * Streaming SSE: data: {...} per chunk, diakhiri data: [DONE].
     * Usage ada di chunk terakhir; proses berpikir di delta.reasoning_content / delta.reasoning;
     * sumber web (Kenari server tools) di delta.sources tepat sebelum [DONE].
     */
    fun stream(baseUrl: String, apiKey: String, body: JsonObject, isNusaGate: Boolean): Flow<ChatEvent> =
        callbackFlow {
            val call = http.newCall(
                request(baseUrl, "/chat/completions", apiKey)
                    .header("Accept", "text/event-stream")
                    .post(body.toString().toRequestBody(jsonType))
                    .build()
            )
            val job = launch(Dispatchers.IO) {
                try {
                    call.execute().use { res ->
                        if (!res.isSuccessful) throw ApiErrorParser.parse(res, json, isNusaGate)
                        val src = res.body?.source() ?: throw AppError.Network("respons kosong")
                        var usage: UsageTokens? = null
                        var finish: String? = null
                        while (!src.exhausted()) {
                            val line = src.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val payload = line.removePrefix("data:").trim()
                            if (payload == "[DONE]") break
                            if (payload.isEmpty()) continue
                            val chunk = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                            (chunk["error"] as? JsonObject)?.let { e ->
                                val msg = (e["message"] as? JsonPrimitive)?.contentOrNull ?: e.toString()
                                throw AppError.Unknown(500, msg)
                            }
                            parseUsage(chunk["usage"])?.let { usage = it }
                            parseSources(chunk["sources"])?.let { trySend(ChatEvent.Sources(it)) }
                            val choice = (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                            if (choice != null) {
                                val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject)
                                val reasoning = (delta?.get("reasoning_content") as? JsonPrimitive)?.contentOrNull
                                    ?: (delta?.get("reasoning") as? JsonPrimitive)?.contentOrNull
                                reasoning?.takeIf { it.isNotEmpty() }?.let { trySend(ChatEvent.Reasoning(it)) }
                                (delta?.get("content") as? JsonPrimitive)?.contentOrNull
                                    ?.takeIf { it.isNotEmpty() }?.let { trySend(ChatEvent.Delta(it)) }
                                parseSources(delta?.get("sources"))?.let { trySend(ChatEvent.Sources(it)) }
                                parseToolCallDeltas(delta).forEach { trySend(it) }
                                (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull?.let { finish = it }
                            }
                        }
                        trySend(ChatEvent.Done(usage, finish))
                    }
                    close()
                } catch (e: AppError) {
                    close(e)
                } catch (e: IOException) {
                    close(if (call.isCanceled()) e else AppError.Network(e.message))
                } catch (e: Exception) {
                    close(AppError.Network(e.message))
                }
            }
            awaitClose {
                call.cancel()
                job.cancel()
            }
        }.flowOn(Dispatchers.IO)

    /** Request non-stream (judul & ringkasan otomatis). */
    suspend fun complete(baseUrl: String, apiKey: String, body: JsonObject, isNusaGate: Boolean): Completion =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(
                    request(baseUrl, "/chat/completions", apiKey)
                        .post(body.toString().toRequestBody(jsonType)).build()
                ).execute().use { res ->
                    if (!res.isSuccessful) throw ApiErrorParser.parse(res, json, isNusaGate)
                    val o = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                    val choice = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                    val msg = choice?.get("message") as? JsonObject
                    val text = (msg?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty()
                    Completion(text, parseUsage(o["usage"]))
                }
            } catch (e: AppError) {
                throw e
            } catch (e: Exception) {
                throw AppError.Network(e.message)
            }
        }

    /** GET /models, dikembalikan mentah agar parser bisa defensif. */
    suspend fun listModels(baseUrl: String, apiKey: String, isNusaGate: Boolean): JsonElement =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request(baseUrl, "/models", apiKey).get().build()).execute().use { res ->
                    if (!res.isSuccessful) throw ApiErrorParser.parse(res, json, isNusaGate)
                    json.parseToJsonElement(res.body?.string().orEmpty())
                }
            } catch (e: AppError) {
                throw e
            } catch (e: Exception) {
                throw AppError.Network(e.message)
            }
        }

    companion object {
        /** delta.tool_calls: [{index, id, type, function:{name, arguments}}]. Pure, juga dipakai tes. */
        fun parseToolCallDeltas(delta: JsonObject?): List<ChatEvent.ToolCallDelta> {
            val arr = delta?.get("tool_calls") as? JsonArray ?: return emptyList()
            return arr.mapIndexedNotNull { pos, item ->
                val o = item as? JsonObject ?: return@mapIndexedNotNull null
                val fn = o["function"] as? JsonObject
                ChatEvent.ToolCallDelta(
                    index = (o["index"] as? JsonPrimitive)?.intOrNull ?: pos,
                    id = (o["id"] as? JsonPrimitive)?.contentOrNull,
                    name = (fn?.get("name") as? JsonPrimitive)?.contentOrNull,
                    arguments = when (val a = fn?.get("arguments")) {
                        is JsonPrimitive -> a.contentOrNull
                        is JsonObject -> a.toString()
                        else -> null
                    }
                )
            }
        }
    }

    private fun parseUsage(e: JsonElement?): UsageTokens? {
        val o = e as? JsonObject ?: return null
        val p = (o["prompt_tokens"] as? JsonPrimitive)?.intOrNull ?: (o["input_tokens"] as? JsonPrimitive)?.intOrNull
        val c = (o["completion_tokens"] as? JsonPrimitive)?.intOrNull ?: (o["output_tokens"] as? JsonPrimitive)?.intOrNull
        if (p == null && c == null) return null
        return UsageTokens(p ?: 0, c ?: 0)
    }

    private fun parseSources(e: JsonElement?): List<WebSource>? {
        val arr = e as? JsonArray ?: return null
        val list = arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val url = (o["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            WebSource(url, (o["title"] as? JsonPrimitive)?.contentOrNull)
        }
        return list.ifEmpty { null }
    }
}
