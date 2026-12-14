package com.obrolin.server

import com.obrolin.domain.ToolStep
import com.obrolin.domain.ToolTrace
import android.content.Context
import com.obrolin.AppContainer
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.UsageRow
import com.obrolin.data.remote.AppError
import com.obrolin.data.repo.isKenari
import com.obrolin.domain.Tokens
import com.obrolin.engine.ChatEngine
import com.obrolin.ui.chat.isFree
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.UUID

/**
 * Server web Obrolin: Android jadi server, perangkat lain (iPhone) membuka tampilan web lewat
 * Wi-Fi/hotspot yang sama atau Tailscale. API key tidak pernah keluar dari Android.
 */
class WebServer(private val ctx: Context, private val c: AppContainer) {

    val access = WebAccess(ctx)
    private val http = MiniHttpServer(c.appScope) { handle(it) }

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @Volatile var lastActivity: Long = System.currentTimeMillis()
        private set

    fun start(): Boolean {
        return try {
            http.start(access.port)
            access.regeneratePin()
            lastActivity = System.currentTimeMillis()
            _error.value = null
            _running.value = true
            true
        } catch (e: IOException) {
            _error.value = "Port ${access.port} tidak bisa dipakai: ${e.message}"
            _running.value = false
            false
        }
    }

    fun stop() {
        http.stop()
        access.clearSessions()
        _running.value = false
    }

    // ---------------- Routing ----------------

    private suspend fun handle(req: HttpRequest): HttpResponse {
        if (!IpFilter.isAllowed(req.remote)) return HttpResponse.text(403, "Hanya untuk jaringan lokal / Tailscale")
        lastActivity = System.currentTimeMillis()

        // Halaman web (tanpa login; data diminta lewat API yang butuh token).
        if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) return asset("web/index.html", "text/html; charset=utf-8")
        if (req.method == "GET" && req.path == "/manifest.json") return asset("web/manifest.json", "application/manifest+json")
        // Library grafik/diagram (MIT, publik): boleh tanpa token, di-cache browser.
        if (req.method == "GET" && req.path.startsWith("/lib/")) {
            val name = req.path.removePrefix("/lib/")
            return if (name in LIB_FILES) asset("web/lib/$name", "application/javascript; charset=utf-8", cache = true)
            else HttpResponse.text(404, "Tidak ditemukan")
        }
        if (req.path == "/api/pair" && req.method == "POST") return pair(req)

        if (!req.path.startsWith("/api/")) return HttpResponse.text(404, "Tidak ditemukan")
        val device = c.webServerAccessCheck(req) ?: return err(401, "unauthorized", "Perangkat belum dipasangkan. Masukkan PIN dari HP Android.")

        val priv = access.checkPrivate(req.header("x-private-session"))
        val p = req.path
        return when {
            p == "/api/me" -> ok(buildJsonObject { put("device", device.name) })
            p == "/api/state" -> state()
            p == "/api/conversations" && req.method == "GET" -> conversations(req.query["q"].orEmpty())
            p.startsWith("/api/conversations/") && req.method == "GET" -> conversation(p.removePrefix("/api/conversations/"), priv)
            p.startsWith("/api/conversations/") && req.method == "DELETE" -> deleteConversation(p.removePrefix("/api/conversations/"), priv)
            p == "/api/chat" && req.method == "POST" -> chat(req, priv)
            p == "/api/stop" && req.method == "POST" -> stop(req)
            p == "/api/model" && req.method == "POST" -> setModel(req)
            p == "/api/tools" && req.method == "POST" -> tools(req)
            p == "/api/usage" -> usage(req.query["period"]?.toIntOrNull() ?: 2)
            p == "/api/private/unlock" && req.method == "POST" -> unlockPrivate(req)
            p == "/api/private/conversations" -> if (priv) privateConversations() else err(403, "private_locked", "Masukkan PIN chat privat.")
            else -> err(404, "not_found", "Endpoint tidak ada")
        }
    }

    private fun AppContainer.webServerAccessCheck(req: HttpRequest): PairedDevice? =
        access.verify(req.header("authorization")?.removePrefix("Bearer ")?.trim())

    private fun asset(path: String, type: String, cache: Boolean = false): HttpResponse = try {
        val bytes = ctx.assets.open(path).use { it.readBytes() }
        val headers = if (cache) mapOf("Referrer-Policy" to "no-referrer", "Cache-Control" to "public, max-age=604800")
        else mapOf("Referrer-Policy" to "no-referrer")
        HttpResponse.Bytes(200, type, bytes, headers)
    } catch (e: IOException) {
        HttpResponse.text(404, "Tidak ditemukan")
    }

    private fun stepsJson(steps: List<ToolStep>) = buildJsonArray {
        steps.forEach { st ->
            add(buildJsonObject {
                put("name", st.name); put("code", st.code); put("output", st.output)
                put("error", st.error); put("ms", st.ms); put("running", st.running)
            })
        }
    }

    private fun ok(o: JsonObject): HttpResponse = HttpResponse.json(200, o.toString())

    private fun err(status: Int, code: String, message: String): HttpResponse =
        HttpResponse.json(status, buildJsonObject { put("error", code); put("message", message) }.toString())

    private fun body(req: HttpRequest): JsonObject =
        runCatching { c.json.parseToJsonElement(req.bodyText()).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    // ---------------- Pairing & privat ----------------

    private fun pair(req: HttpRequest): HttpResponse {
        val b = body(req)
        val locked = access.lockedSeconds()
        if (locked > 0) return err(423, "locked", "Terlalu banyak PIN salah. Coba lagi dalam ${locked / 60 + 1} menit.")
        val token = access.pair(b.s("pin").orEmpty(), b.s("name").orEmpty())
            ?: return err(401, "wrong_pin", "PIN salah. Lihat PIN di layar Akses perangkat lain di HP Android.")
        return ok(buildJsonObject { put("token", token) })
    }

    private fun unlockPrivate(req: HttpRequest): HttpResponse {
        if (!access.privatePinSet.value) return err(403, "no_private_pin", "PIN chat privat belum diatur di HP Android.")
        val locked = access.lockedSeconds()
        if (locked > 0) return err(423, "locked", "Terlalu banyak PIN salah. Coba lagi dalam ${locked / 60 + 1} menit.")
        val session = access.unlockPrivate(body(req).s("pin").orEmpty()) ?: return err(401, "wrong_pin", "PIN chat privat salah.")
        return ok(buildJsonObject { put("session", session); put("ttlMinutes", 15) })
    }

    // ---------------- Data ----------------

    private suspend fun state(): HttpResponse {
        val p = c.providers.getActive()
        val s = c.settings.state.value
        val models = p?.let { c.models.getAll(it.id) }.orEmpty().sortedWith(compareBy({ it.inputPricePerM ?: Long.MAX_VALUE }, { it.id }))
        return ok(buildJsonObject {
            put("provider", buildJsonObject {
                put("id", p?.id); put("name", p?.name); put("isKenari", p?.isKenari() == true)
            })
            put("hasKey", p?.let { c.providers.keyFor(it) != null } == true)
            put("defaultModel", p?.lastModelId)
            put("models", buildJsonArray {
                models.forEach { m ->
                    add(buildJsonObject {
                        put("id", m.id); put("input", m.inputPricePerM); put("output", m.outputPricePerM)
                        put("vision", m.vision); put("free", m.isFree()); put("context", m.contextLength)
                    })
                }
            })
            put("tools", buildJsonObject { put("web_search", s.toolWebSearch); put("web_fetch", s.toolWebFetch) })
            put("budget", s.contextBudget)
            put("privatePinSet", access.privatePinSet.value)
        })
    }

    private fun convJson(cv: ConversationEntity) = buildJsonObject {
        put("id", cv.id); put("title", cv.title); put("updatedAt", cv.updatedAt); put("pinned", cv.pinned)
        put("isPrivate", cv.isPrivate); put("modelId", cv.modelId); put("hasSummary", cv.summary != null)
    }

    private fun msgJson(m: MessageEntity, atts: List<AttachmentEntity>) = buildJsonObject {
        put("id", m.id); put("role", m.role); put("content", m.content); put("reasoning", m.reasoning)
        put("modelId", m.modelId); put("status", m.status); put("error", m.errorMessage)
        put("tokens", (m.promptTokens ?: 0) + (m.completionTokens ?: 0)); put("cost", m.costRupiah)
        put("costEstimated", m.costEstimated); put("createdAt", m.createdAt); put("isSelected", m.isSelected)
        put("compareGroupId", m.compareGroupId)
        put("toolTrace", stepsJson(ToolTrace.decode(m.toolTrace)))
        put("sources", buildJsonArray {
            ChatEngine.parseSources(m.sourcesJson).forEach { s -> add(buildJsonObject { put("url", s.url); put("title", s.title) }) }
        })
        put("attachments", buildJsonArray {
            atts.forEach { a -> add(buildJsonObject { put("name", a.fileName); put("kind", a.kind); put("tokens", a.estTokens) }) }
        })
    }

    private suspend fun conversations(q: String): HttpResponse {
        val list = c.chats.observeNormal(q).first()
        return ok(buildJsonObject { put("conversations", buildJsonArray { list.take(300).forEach { add(convJson(it)) } }) })
    }

    private suspend fun privateConversations(): HttpResponse {
        val list = c.chats.observePrivate().first()
        return ok(buildJsonObject { put("conversations", buildJsonArray { list.forEach { add(convJson(it)) } }) })
    }

    private suspend fun conversation(id: String, priv: Boolean): HttpResponse {
        val cv = c.chats.getConversation(id) ?: return err(404, "not_found", "Percakapan tidak ditemukan")
        if (cv.isPrivate && !priv) return err(403, "private_locked", "Masukkan PIN chat privat.")
        val msgs = c.chats.getMessages(id, cv.isPrivate)
        val atts = c.chats.getAttachments(id, cv.isPrivate).groupBy { it.messageId }
        val streaming = c.engine.streams.value.values.filter { it.convId == id }.associateBy { it.messageId }
        return ok(buildJsonObject {
            put("conversation", convJson(cv))
            put("busy", streaming.isNotEmpty())
            put("messages", buildJsonArray {
                msgs.forEach { m ->
                    val st = streaming[m.id]
                    val shown = if (st != null) m.copy(content = st.text, reasoning = st.reasoning) else m
                    add(msgJson(shown, atts[m.id].orEmpty()))
                }
            })
        })
    }

    private suspend fun deleteConversation(id: String, priv: Boolean): HttpResponse {
        val cv = c.chats.getConversation(id) ?: return err(404, "not_found", "Percakapan tidak ditemukan")
        if (cv.isPrivate && !priv) return err(403, "private_locked", "Masukkan PIN chat privat.")
        c.engine.stop(id)
        c.chats.deleteConversation(id)
        return ok(buildJsonObject { put("ok", true) })
    }

    private fun stop(req: HttpRequest): HttpResponse {
        body(req).s("conversationId")?.let { c.engine.stop(it) }
        return ok(buildJsonObject { put("ok", true) })
    }

    private suspend fun setModel(req: HttpRequest): HttpResponse {
        val p = c.providers.getActive() ?: return err(400, "no_provider", "Belum ada penyedia aktif")
        val id = body(req).s("modelId") ?: return err(400, "bad_request", "modelId kosong")
        c.providers.setLastModel(p.id, id)
        return ok(buildJsonObject { put("ok", true) })
    }

    private fun tools(req: HttpRequest): HttpResponse {
        val b = body(req)
        c.settings.update { s ->
            s.copy(
                toolWebSearch = b.b("web_search") ?: s.toolWebSearch,
                toolWebFetch = b.b("web_fetch") ?: s.toolWebFetch
            )
        }
        return ok(buildJsonObject { put("ok", true) })
    }

    private suspend fun usage(period: Int): HttpResponse {
        val since = periodStart(period)
        val byModel = c.chats.usageByModel(since).first()
        val byConv = c.chats.usageByConversation(since).first()
        fun rows(list: List<UsageRow>) = buildJsonArray {
            list.forEach { r ->
                add(buildJsonObject {
                    put("key", r.key); put("label", r.label); put("requests", r.requests); put("input", r.input)
                    put("output", r.output); put("cost", r.cost); put("estimated", r.estimated)
                })
            }
        }
        val s = c.settings.state.value
        return ok(buildJsonObject {
            put("total", byModel.mapNotNull { it.cost }.sum())
            put("requests", byModel.sumOf { it.requests })
            put("input", byModel.sumOf { it.input })
            put("output", byModel.sumOf { it.output })
            put("byModel", rows(byModel))
            put("byConversation", rows(byConv))
            put("monthlyLimit", s.monthlyLimit)
            put("dailyLimit", s.dailyLimit)
        })
    }

    private fun periodStart(p: Int): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return when (p) {
            0 -> cal.timeInMillis
            1 -> cal.timeInMillis - 6 * 86_400_000L
            2 -> cal.apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
            else -> 0L
        }
    }

    // ---------------- Chat (streaming NDJSON) ----------------

    private suspend fun chat(req: HttpRequest, priv: Boolean): HttpResponse {
        val b = body(req)
        val text = b.s("text").orEmpty().trim()
        val files = (b["files"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val name = o.s("name") ?: return@mapNotNull null
            val content = o.s("text") ?: return@mapNotNull null
            name.take(80) to content
        }
        if (text.isEmpty() && files.isEmpty()) return err(400, "empty", "Pesan kosong")
        if (files.size > 3 || files.any { it.second.length > MAX_FILE_CHARS })
            return err(413, "file_too_big", "Maksimal 3 file teks, masing-masing ±200 KB.")

        val p = c.providers.getActive() ?: return err(400, "no_provider", "Belum ada penyedia aktif")
        val key = c.providers.keyFor(p) ?: return err(400, "no_key", AppError.MissingKey.message ?: "API key belum diisi")
        val convIdIn = b.s("conversationId")
        val existing = convIdIn?.let { c.chats.getConversation(it) ?: return err(404, "not_found", "Percakapan tidak ditemukan") }
        val wantPrivate = b.b("private") == true
        if ((existing?.isPrivate == true || wantPrivate) && !priv) return err(403, "private_locked", "Masukkan PIN chat privat.")
        if (existing != null && c.engine.isBusy(existing.id)) return err(409, "busy", "Masih menulis jawaban di percakapan ini.")
        if (existing != null && existing.providerId != p.id)
            return err(409, "provider_mismatch", "Chat ini dibuat dengan penyedia lain. Lanjutkan dari HP Android atau aktifkan penyedianya.")

        val modelId = b.s("modelId") ?: existing?.modelId ?: p.lastModelId
            ?: c.models.getAll(p.id).firstOrNull()?.id ?: return err(400, "no_model", "Pilih model dulu.")
        if (b.b("force") != true) limitMessage()?.let { return err(409, "limit", it) }

        val model = c.models.get(p.id, modelId)
        val now = System.currentTimeMillis()
        val conv = existing?.copy(modelId = modelId) ?: ConversationEntity(
            id = c.chats.newId(),
            title = text.lineSequence().firstOrNull()?.take(48)?.ifBlank { null } ?: files.firstOrNull()?.first ?: "Percakapan baru",
            providerId = p.id, modelId = modelId, isPrivate = wantPrivate, createdAt = now, updatedAt = now, autoTitled = false
        )
        if (existing == null) c.chats.createConversation(conv) else if (existing.modelId != modelId) c.chats.updateConversation(conv)
        c.providers.setLastModel(p.id, modelId)

        val userMsg = MessageEntity(id = c.chats.newId(), conversationId = conv.id, role = "user", content = text, status = "DONE", createdAt = now)
        c.chats.insertMessage(userMsg, conv.isPrivate)
        val atts = files.map { (name, content) -> saveTextFile(userMsg.id, name, content) }
        c.chats.insertAttachments(atts, conv.isPrivate)

        return HttpResponse.Stream("application/x-ndjson; charset=utf-8") { w ->
            var connected = true
            fun send(o: JsonObject) {
                if (!connected) return
                try { w.line(o.toString()) } catch (e: IOException) { connected = false }
            }
            send(buildJsonObject {
                put("type", "conv"); put("conversation", convJson(conv)); put("userMessage", msgJson(userMsg, atts))
            })
            try {
                val conv2 = c.engine.ensureSummary(conv, p, key, modelId)
                val msgId = c.engine.generate(conv2, p, key, modelId, model)
                send(buildJsonObject { put("type", "start"); put("messageId", msgId); put("modelId", modelId) })
                var sentText = 0
                var sentReason = 0
                var lastStatus: String? = null
                var lastSteps: List<ToolStep> = emptyList()
                while (true) {
                    val st = c.engine.streams.value[msgId] ?: break
                    if (st.steps != lastSteps) {
                        lastSteps = st.steps
                        send(buildJsonObject { put("type", "steps"); put("steps", stepsJson(st.steps)) })
                    }
                    if (st.reasoning.length > sentReason) {
                        send(buildJsonObject { put("type", "reasoning"); put("text", st.reasoning.substring(sentReason)) })
                        sentReason = st.reasoning.length
                    }
                    if (st.text.length > sentText) {
                        send(buildJsonObject { put("type", "delta"); put("text", st.text.substring(sentText)) })
                        sentText = st.text.length
                    }
                    if (st.status != lastStatus) {
                        lastStatus = st.status
                        send(buildJsonObject { put("type", "status"); put("text", st.status) })
                    }
                    delay(90)
                }
                val final = c.chats.getMessage(msgId, conv.isPrivate)
                if (final != null) send(buildJsonObject { put("type", "done"); put("message", msgJson(final, emptyList())) })
                else send(buildJsonObject { put("type", "error"); put("message", "Jawaban tidak ditemukan") })
            } catch (e: Exception) {
                send(buildJsonObject { put("type", "error"); put("message", e.message ?: "Terjadi kesalahan") })
            }
        }
    }

    private fun saveTextFile(messageId: String, name: String, content: String): AttachmentEntity {
        val id = UUID.randomUUID().toString()
        val dir = File(ctx.filesDir, "attachments").apply { mkdirs() }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val f = File(dir, "${id}_$safe")
        runCatching { f.writeText(content) }
        return AttachmentEntity(id, messageId, name, "text/plain", f.absolutePath, "text", content, null, Tokens.estimate(content))
    }

    private suspend fun limitMessage(): String? {
        val s = c.settings.state.value
        val day = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        if (s.dailyLimit > 0 && c.chats.totalCostSince(day) >= s.dailyLimit) return "Perkiraan biaya hari ini sudah mencapai batas harian."
        if (s.monthlyLimit > 0 && c.chats.totalCostSince(periodStart(2)) >= s.monthlyLimit) return "Perkiraan biaya bulan ini sudah mencapai batas bulanan."
        return null
    }

    companion object {
        const val MAX_FILE_CHARS = 200_000
        val LIB_FILES = setOf("chart.umd.min.js", "mermaid.min.js", "obrolin-visual.js")
    }
}
