package com.obrolin.engine

import android.app.Application
import com.obrolin.AppContainer
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.ModelEntity
import com.obrolin.data.db.ProviderEntity
import com.obrolin.data.db.UsageLogEntity
import com.obrolin.data.remote.AppError
import com.obrolin.data.remote.ChatEvent
import com.obrolin.data.remote.UsageTokens
import com.obrolin.data.remote.WebSource
import com.obrolin.data.repo.NUSAGATE_ID
import com.obrolin.data.repo.isKenari
import com.obrolin.domain.ContextBuilder
import com.obrolin.domain.Cost
import com.obrolin.domain.Tokens
import com.obrolin.domain.UtilityPrompts
import com.obrolin.domain.AgentPrompts
import com.obrolin.domain.JsWrapper
import com.obrolin.domain.ToolCallAccumulator
import com.obrolin.domain.ToolStep
import com.obrolin.domain.ToolTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/** Satu jawaban yang sedang ditulis. */
data class StreamState(
    val messageId: String,
    val convId: String,
    val modelId: String,
    val text: String = "",
    val reasoning: String = "",
    val status: String? = null,
    /** Langkah alat (kode yang dijalankan) selama jawaban ini. */
    val steps: List<ToolStep> = emptyList()
)

/**
 * Mesin chat yang hidup di level aplikasi (bukan layar), sehingga jawaban tetap ditulis saat
 * layar diputar atau app ditinggal (dibantu StreamService). Juga mengurus ringkasan otomatis,
 * judul otomatis, notifikasi, dan pencatatan pemakaian.
 */
class ChatEngine(private val app: Application, private val c: AppContainer) {

    private val _streams = MutableStateFlow<Map<String, StreamState>>(emptyMap())
    val streams: StateFlow<Map<String, StreamState>> = _streams.asStateFlow()
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Diisi MainActivity (onStart/onStop) untuk memutuskan perlu notifikasi atau tidak. */
    @Volatile var appVisible: Boolean = true

    fun isBusy(convId: String): Boolean = _streams.value.values.any { it.convId == convId }

    fun stop(convId: String) {
        _streams.value.values.filter { it.convId == convId }.forEach { jobs[it.messageId]?.cancel() }
    }

    /** Model untuk tugas ringan (judul, ringkasan): gpt-6-luna di NusaGate, selain itu model chat. */
    suspend fun utilityModelId(p: ProviderEntity, chatModelId: String): String =
        if (p.id == NUSAGATE_ID && c.models.get(p.id, "gpt-6-luna") != null) "gpt-6-luna" else chatModelId

    private fun systemPromptFor(conv: ConversationEntity): String? =
        conv.systemPrompt ?: c.settings.state.value.systemPrompt.ifBlank { null }

    private fun toolsFor(p: ProviderEntity): List<String> {
        if (!p.isKenari()) return emptyList()
        val s = c.settings.state.value
        return buildList {
            if (s.toolWebSearch) add("kenari:web_search")
            if (s.toolWebFetch) add("kenari:web_fetch")
            if (s.toolXSearch) add("kenari:x_search")
            if (s.toolDatetime) add("kenari:datetime")
        }
    }

    // ---------------- Ringkasan otomatis ----------------

    /**
     * Bila ada ≥ 6 pesan yang tidak lagi muat dalam anggaran konteks, ringkas pesan-pesan itu (sekali)
     * dengan model utilitas, lalu simpan. Pesan berikutnya cukup membawa ringkasan + pesan terbaru.
     * Gagal meringkas tidak menghentikan chat (pesan lama cukup dipotong).
     */
    suspend fun ensureSummary(conv: ConversationEntity, p: ProviderEntity, key: String, chatModelId: String): ConversationEntity {
        val s = c.settings.state.value
        if (!s.autoSummary || s.contextBudget <= 0) return conv
        val priv = conv.isPrivate
        val history = c.chats.getMessages(conv.id, priv)
        val atts = c.chats.getAttachments(conv.id, priv).groupBy { it.messageId }
        val ctx = ContextBuilder.build(systemPromptFor(conv), history, atts, s.contextBudget, false, conv.summary, conv.summaryUpToMessageId)
        if (ctx.dropped.size < 6) return conv
        val utilId = utilityModelId(p, chatModelId)
        return try {
            setStatusFor(conv.id, "Meringkas pesan lama…")
            val body = buildJsonObject {
                put("model", utilId)
                put("stream", false)
                put("messages", UtilityPrompts.summary(conv.summary, ctx.dropped))
            }
            val res = c.api.complete(p.baseUrl, key, body, p.id == NUSAGATE_ID)
            val text = res.text.trim()
            if (text.isEmpty()) return conv
            val fresh = c.chats.getConversation(conv.id) ?: conv
            val updated = fresh.copy(summary = text, summaryUpToMessageId = ctx.dropped.last().id)
            c.chats.updateConversation(updated)
            logUtility(updated, p, utilId, res.usage, Tokens.estimate(body.toString()), Tokens.estimate(text), "summary")
            updated
        } catch (e: Exception) {
            conv
        } finally {
            setStatusFor(conv.id, null)
        }
    }

    private val pendingStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Status per percakapan di luar stream (mis. "Meringkas…"). */
    val convStatus: StateFlow<Map<String, String>> = pendingStatus.asStateFlow()

    private fun setStatusFor(convId: String, text: String?) {
        pendingStatus.update { if (text == null) it - convId else it + (convId to text) }
    }

    // ---------------- Streaming jawaban + agen ----------------

    private val agentPrefs by lazy { app.getSharedPreferences("agent", android.content.Context.MODE_PRIVATE) }

    /** Model yang terbukti menolak function calling (400) diingat agar tidak dicoba ulang. */
    private fun noTools(providerId: String, modelId: String): Boolean =
        agentPrefs.getStringSet("noTools", emptySet())?.contains("$providerId/$modelId") == true

    private fun rememberNoTools(providerId: String, modelId: String) {
        val set = agentPrefs.getStringSet("noTools", emptySet()).orEmpty().toMutableSet()
        set.add("$providerId/$modelId")
        agentPrefs.edit().putStringSet("noTools", set).apply()
    }

    /** Hapus daftar "model tanpa alat" (Pengaturan › Agen & alat). */
    fun resetNoTools() = agentPrefs.edit().remove("noTools").apply()

    private fun canRunCode(p: ProviderEntity, modelId: String, model: ModelEntity?): Boolean {
        val s = c.settings.state.value
        return s.agentRunCode && model?.toolCall != false && !noTools(p.id, modelId) && c.sandbox.supported
    }

    private fun fullSystemPrompt(conv: ConversationEntity, runCode: Boolean): String? {
        val base = systemPromptFor(conv)
        if (!c.settings.state.value.formatGuide) return base
        val guide = AgentPrompts.guide(runCode)
        return if (base.isNullOrBlank()) guide else base.trim() + "\n\n" + guide
    }

    /**
     * Sisipkan placeholder jawaban lalu mulai streaming di latar belakang. Mengembalikan id pesan.
     * groupId/selected dipakai untuk "Bandingkan model".
     */
    suspend fun generate(
        conv: ConversationEntity,
        p: ProviderEntity,
        key: String,
        modelId: String,
        model: ModelEntity?,
        groupId: String? = null,
        selected: Boolean = true
    ): String {
        val priv = conv.isPrivate
        val s = c.settings.state.value
        val runCode = canRunCode(p, modelId, model)
        val history = c.chats.getMessages(conv.id, priv)
        val attList = c.chats.getAttachments(conv.id, priv)
        val atts = attList.groupBy { it.messageId }
        val ctx = ContextBuilder.build(
            fullSystemPrompt(conv, runCode), history, atts, s.contextBudget, model?.vision == true,
            conv.summary, conv.summaryUpToMessageId
        )
        // Lampiran teks untuk sandbox (ATTACHMENTS), maks ~500 ribu karakter total (batas transaksi ke proses sandbox).
        val attMap = LinkedHashMap<String, String>()
        if (runCode) {
            var total = 0
            attList.forEach { a ->
                val t = a.extractedText ?: return@forEach
                if (total + t.length > 500_000) return@forEach
                var name = a.fileName
                var n = 2
                while (attMap.containsKey(name)) name = "${a.fileName} ($n)".also { n++ }
                attMap[name] = t
                total += t.length
            }
        }
        val serverTools = toolsFor(p)
        val aMsg = MessageEntity(
            id = c.chats.newId(), conversationId = conv.id, role = "assistant", content = "",
            status = "STREAMING", providerId = p.id, modelId = modelId,
            createdAt = System.currentTimeMillis(), compareGroupId = groupId, isSelected = selected
        )
        c.chats.insertMessage(aMsg, priv)
        val wasEmpty = _streams.value.isEmpty()
        val initialStatus = when {
            serverTools.isNotEmpty() -> "Menyiapkan jawaban (alat: ${serverTools.joinToString { it.removePrefix("kenari:") }})…"
            ctx.trimmed && conv.summary == null -> "Pesan lama tidak dikirim (anggaran konteks)"
            else -> null
        }
        _streams.update { it + (aMsg.id to StreamState(aMsg.id, conv.id, modelId, status = initialStatus)) }
        if (wasEmpty) StreamService.start(app)

        val plan = AgentPlan(ctx.messages.toList(), serverTools, runCode, attMap)
        val job = c.appScope.launch { runStream(conv, p, key, model, modelId, plan, aMsg, selected) }
        jobs[aMsg.id] = job
        return aMsg.id
    }

    private class AgentPlan(
        val messages: List<JsonElement>,
        val serverTools: List<String>,
        val runCode: Boolean,
        val attachments: Map<String, String>
    )

    private fun updateStream(id: String, block: (StreamState) -> StreamState) {
        _streams.update { m -> m[id]?.let { m + (id to block(it)) } ?: m }
    }

    private suspend fun runStream(
        conv: ConversationEntity, p: ProviderEntity, key: String, model: ModelEntity?, modelId: String,
        plan: AgentPlan, aMsg: MessageEntity, selected: Boolean
    ) {
        val priv = conv.isPrivate
        val s = c.settings.state.value
        val buf = StringBuilder()
        val think = StringBuilder()
        val sources = ArrayList<WebSource>()
        val steps = ArrayList<ToolStep>()
        val messages = plan.messages.toMutableList()
        var fnEnabled = plan.runCode
        val maxRounds = s.agentMaxSteps.coerceIn(1, 12)
        var totalIn = 0
        var totalOut = 0
        var anyEstimated = false
        var lastUi = 0L
        var lastDb = 0L
        var execCount = 0
        // Langkah yang sedang berjalan (untuk estimasi biaya bila berhenti/gagal di tengah).
        var curBodyEst = 0
        val curText = StringBuilder()
        var inStep = false
        var fallbackTried = false

        fun pushUi(status: String? = null) {
            val t = buf.toString()
            val r = think.toString()
            val st = steps.toList()
            updateStream(aMsg.id) { it.copy(text = t, reasoning = r, steps = st, status = status) }
        }

        suspend fun finish(status: String, err: AppError?, errMsg: String?) {
            if (inStep) {
                totalIn += curBodyEst
                totalOut += Tokens.estimate(curText.toString())
                anyEstimated = true
                inStep = false
            }
            val text = buf.toString()
            val reasoning = think.toString().ifBlank { null }
            val failedEmpty = status == "ERROR" && text.isEmpty() && steps.isEmpty() && totalIn == 0
            val u = UsageTokens(totalIn, totalOut)
            val cost = if (failedEmpty) null else Cost.rupiah(u.prompt, u.completion, model)
            val srcJson = if (sources.isEmpty()) null else buildJsonArray {
                sources.distinctBy { it.url }.forEach { src ->
                    add(buildJsonObject { put("url", src.url); put("title", src.title) })
                }
            }.toString()
            runCatching {
                c.chats.updateMessage(
                    aMsg.copy(
                        content = text, status = status, reasoning = reasoning, sourcesJson = srcJson,
                        promptTokens = if (failedEmpty) null else u.prompt,
                        completionTokens = if (failedEmpty) null else u.completion,
                        costRupiah = cost, costEstimated = anyEstimated, errorMessage = errMsg,
                        toolTrace = ToolTrace.encode(steps)
                    ), priv
                )
                if (!failedEmpty) {
                    c.chats.logUsage(
                        UsageLogEntity(
                            conversationId = conv.id, conversationTitle = if (priv) null else conv.title,
                            isPrivate = priv, providerId = p.id, modelId = modelId, kind = "chat",
                            inputTokens = u.prompt, outputTokens = u.completion, costRupiah = cost,
                            estimated = anyEstimated, createdAt = System.currentTimeMillis()
                        )
                    )
                }
                c.chats.touch(conv.id)
                c.providers.setLastModel(p.id, modelId)
            }
            jobs.remove(aMsg.id)
            _streams.update { it - aMsg.id }
            if (steps.isNotEmpty() && _streams.value.isEmpty()) c.appScope.launch { runCatching { c.sandbox.release() } }

            val st = c.settings.state.value
            if (!appVisible) {
                if (status == "DONE" && st.notifyOnFinish) c.notifier.done(if (priv) "Chat privat" else conv.title)
                if (err is AppError.NoBalance && st.notifyBalance) c.notifier.balance(p.name)
            }
            if (status == "DONE" && selected && st.autoTitle && !conv.autoTitled) maybeTitle(conv, p, key, modelId)
        }

        fun bodyFor(lastRound: Boolean): JsonObject = buildJsonObject {
            put("model", modelId)
            put("stream", true)
            put("messages", JsonArray(messages))
            val hasTools = plan.serverTools.isNotEmpty() || fnEnabled
            if (hasTools) put("tools", buildJsonArray {
                plan.serverTools.forEach { t -> add(buildJsonObject { put("type", t) }) }
                if (fnEnabled) add(AgentPrompts.runJsTool())
            })
            // Putaran terakhir (batas langkah/biaya): alat tetap didefinisikan, tapi model diminta langsung menjawab.
            if (fnEnabled && lastRound) put("tool_choice", "none")
        }

        try {
            var round = 0
            while (true) {
                round++
                val costSoFar = Cost.rupiah(totalIn, totalOut, model) ?: 0L
                val capHit = s.agentCostCap > 0 && round > 1 && costSoFar >= s.agentCostCap
                val lastRound = !fnEnabled || round >= maxRounds || capHit
                if (round > 1) pushUi(if (lastRound && fnEnabled) "Batas langkah/biaya tercapai, menyusun jawaban…" else "Melanjutkan dengan hasil kode…")

                val body = bodyFor(lastRound)
                val acc = ToolCallAccumulator()
                var stepUsage: UsageTokens? = null
                var attempt = 0
                curText.clear()
                curBodyEst = Tokens.estimate(JsonArray(messages).toString())
                inStep = true

                var retryWithoutTools = false
                while (true) {
                    try {
                        c.api.stream(p.baseUrl, key, body, p.id == NUSAGATE_ID).collect { ev ->
                            var forceUi = false
                            when (ev) {
                                is ChatEvent.Delta -> {
                                    if (curText.isEmpty() && buf.isNotEmpty() && !buf.endsWith("\n\n")) buf.append("\n\n")
                                    curText.append(ev.text)
                                    buf.append(ev.text)
                                }
                                is ChatEvent.Reasoning -> think.append(ev.text)
                                is ChatEvent.Sources -> sources.addAll(ev.items)
                                is ChatEvent.ToolCallDelta -> {
                                    val firstPiece = acc.isEmpty()
                                    acc.add(ev)
                                    if (firstPiece) { forceUi = true }
                                }
                                is ChatEvent.Done -> stepUsage = ev.usage
                            }
                            val now = System.currentTimeMillis()
                            if (forceUi || now - lastUi > 60) {
                                lastUi = now
                                pushUi(if (!acc.isEmpty()) "Menulis kode…" else null)
                            }
                            if (now - lastDb > 400) {
                                lastDb = now
                                c.chats.updateStreaming(aMsg.id, buf.toString(), think.toString().ifBlank { null }, "STREAMING", priv)
                            }
                        }
                        break
                    } catch (e: AppError) {
                        val nothingYet = curText.isEmpty() && acc.isEmpty()
                        // Model/penyedia menolak function calling: ingat, lalu ulangi tanpa alat kode.
                        if (nothingYet && fnEnabled && round == 1 && e is AppError.Unknown && (e.code == 400 || e.code == 422)) {
                            fnEnabled = false
                            fallbackTried = true
                            retryWithoutTools = true
                            break
                        }
                        // Retry otomatis hanya sebelum token pertama langkah ini, agar tidak tertagih ganda.
                        if (nothingYet && think.isEmpty() && e is AppError.RateLimited && attempt < 2) {
                            attempt++
                            for (sec in e.retryAfterSec downTo 1) {
                                updateStream(aMsg.id) { it.copy(status = "Terlalu banyak permintaan. Mencoba lagi dalam $sec dtk…") }
                                delay(1000)
                            }
                            continue
                        }
                        if (nothingYet && e is AppError.UpstreamBusy && attempt < 3) {
                            attempt++
                            updateStream(aMsg.id) { it.copy(status = "Penyedia sibuk, mencoba lagi ($attempt/3)…") }
                            delay((2000L shl (attempt - 1)) + (0..500).random())
                            continue
                        }
                        throw e
                    }
                }
                if (retryWithoutTools) {
                    inStep = false
                    round--
                    // Panduan sistem masih menyebut run_javascript; tidak apa, model tidak punya alatnya.
                    continue
                }

                // Catat biaya langkah ini.
                val su = stepUsage
                if (su != null) { totalIn += su.prompt; totalOut += su.completion }
                else {
                    totalIn += curBodyEst
                    totalOut += Tokens.estimate(curText.toString()) + Tokens.estimate(acc.result().joinToString { it.arguments })
                    anyEstimated = true
                }
                inStep = false

                val calls = acc.result()
                if (calls.isEmpty() || lastRound) {
                    if (calls.isNotEmpty() && buf.isBlank()) buf.append("(Batas langkah alat tercapai sebelum jawaban selesai. Coba naikkan batas di Pengaturan › Agen & alat.)")
                    break
                }

                // Simpan permintaan alat dari model ke riwayat putaran ini.
                messages.add(buildJsonObject {
                    put("role", "assistant")
                    if (curText.isEmpty()) put("content", JsonNull) else put("content", curText.toString())
                    put("tool_calls", buildJsonArray {
                        calls.forEach { call ->
                            add(buildJsonObject {
                                put("id", call.id)
                                put("type", "function")
                                put("function", buildJsonObject { put("name", call.name); put("arguments", call.arguments) })
                            })
                        }
                    })
                })

                for (call in calls) {
                    val result: String
                    if (call.name == AgentPrompts.RUN_JS && execCount < MAX_EXECUTIONS) {
                        execCount++
                        val code = JsWrapper.codeFrom(call.arguments)
                        steps.add(ToolStep(call.name, code, running = true))
                        pushUi("Menjalankan kode…")
                        val r = if (code.isBlank()) JsResult("Error: argumen code kosong", true, 0)
                        else c.sandbox.run(code, plan.attachments)
                        steps[steps.lastIndex] = ToolStep(call.name, code, r.output, r.error, r.ms)
                        pushUi("Menjalankan kode…")
                        result = r.output
                    } else {
                        result = if (call.name == AgentPrompts.RUN_JS) "Batas $MAX_EXECUTIONS eksekusi per jawaban tercapai. Jawab dengan hasil yang sudah ada."
                        else "Alat '${call.name}' tidak tersedia."
                        steps.add(ToolStep(call.name, JsWrapper.codeFrom(call.arguments), result, true, 0))
                    }
                    messages.add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", call.id)
                        put("name", call.name)
                        put("content", result)
                    })
                }
                c.chats.updateStreaming(aMsg.id, buf.toString(), think.toString().ifBlank { null }, "STREAMING", priv)
            }
            // Berhasil tanpa alat setelah ditolak: model ini memang tidak mendukung function calling.
            if (fallbackTried) rememberNoTools(p.id, modelId)
            finish("DONE", null, null)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { finish("STOPPED", null, null) }
            throw e
        } catch (e: AppError) {
            finish("ERROR", e, e.message)
        } catch (e: Exception) {
            finish("ERROR", null, e.message ?: "Terjadi kesalahan")
        }
    }

    // ---------------- Judul otomatis ----------------

    private fun maybeTitle(conv: ConversationEntity, p: ProviderEntity, key: String, chatModelId: String) {
        c.appScope.launch {
            val fresh = c.chats.getConversation(conv.id) ?: return@launch
            if (fresh.autoTitled) return@launch
            c.chats.updateConversation(fresh.copy(autoTitled = true))
            val msgs = c.chats.getMessages(conv.id, fresh.isPrivate)
            val firstUser = msgs.firstOrNull { it.role == "user" }?.content.orEmpty()
            val answer = msgs.firstOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
            if (firstUser.isBlank() && answer.isBlank()) return@launch
            val utilId = utilityModelId(p, chatModelId)
            try {
                val body = buildJsonObject {
                    put("model", utilId)
                    put("stream", false)
                    put("max_tokens", 40)
                    put("messages", UtilityPrompts.title(firstUser, answer))
                }
                val res = c.api.complete(p.baseUrl, key, body, p.id == NUSAGATE_ID)
                val title = UtilityPrompts.cleanTitle(res.text)
                if (title.isNotBlank()) {
                    val latest = c.chats.getConversation(conv.id) ?: return@launch
                    c.chats.updateConversation(latest.copy(title = title))
                }
                logUtility(fresh, p, utilId, res.usage, Tokens.estimate(body.toString()), Tokens.estimate(res.text), "title")
            } catch (e: Exception) {
                // Judul tetap dari pesan pertama.
            }
        }
    }

    private suspend fun logUtility(
        conv: ConversationEntity, p: ProviderEntity, modelId: String, usage: UsageTokens?,
        estIn: Int, estOut: Int, kind: String
    ) {
        val model = c.models.get(p.id, modelId)
        val u = usage ?: UsageTokens(estIn, estOut)
        runCatching {
            c.chats.logUsage(
                UsageLogEntity(
                    conversationId = conv.id, conversationTitle = if (conv.isPrivate) null else conv.title,
                    isPrivate = conv.isPrivate, providerId = p.id, modelId = modelId, kind = kind,
                    inputTokens = u.prompt, outputTokens = u.completion,
                    costRupiah = Cost.rupiah(u.prompt, u.completion, model), estimated = usage == null,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    companion object {
        /** Maksimal eksekusi kode per jawaban. */
        const val MAX_EXECUTIONS = 8

        /** Baca kembali sourcesJson untuk ditampilkan. */
        fun parseSources(json: String?): List<WebSource> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                (kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
                    val o = e as? JsonObject ?: return@mapNotNull null
                    val url = (o["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                    WebSource(url, (o["title"] as? JsonPrimitive)?.contentOrNull)
                }
            }.getOrDefault(emptyList())
        }
    }
}
