package com.obrolin.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.obrolin.AppContainer
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.FolderEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.data.db.ModelEntity
import com.obrolin.data.db.ProviderEntity
import com.obrolin.data.db.TagEntity
import com.obrolin.data.db.UsageRow
import com.obrolin.data.remote.AppError
import com.obrolin.data.repo.isKenari
import com.obrolin.domain.PendingAttachment
import com.obrolin.domain.Tokens
import com.obrolin.engine.StreamState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar

data class ChatUiState(
    val conversation: ConversationEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val attachments: Map<String, List<AttachmentEntity>> = emptyMap(),
    val provider: ProviderEntity? = null,
    val convProviderName: String? = null,
    val hasKey: Boolean = true,
    val models: List<ModelEntity> = emptyList(),
    val modelId: String? = null,
    /** Model kedua untuk "Bandingkan"; null = mode normal. */
    val compareModelId: String? = null,
    val pending: List<PendingAttachment> = emptyList(),
    /** Jawaban yang sedang ditulis di percakapan ini (id pesan -> isi sementara). */
    val streams: Map<String, StreamState> = emptyMap(),
    val convStatus: String? = null,
    val flash: String? = null,
    val error: String? = null,
    val contextTokens: Int = 0,
    val budget: Int = 16_000,
    val newPrivate: Boolean = false,
    val locked: Boolean = false,
    /** Pesan konfirmasi batas biaya (harian/bulanan) sebelum mengirim. */
    val limitPrompt: String? = null,
    val attaching: Boolean = false,
    val forkedFromTitle: String? = null,
    val draft: String? = null,
    val folders: List<FolderEntity> = emptyList(),
    val tags: List<TagEntity> = emptyList(),
    val convTags: List<TagEntity> = emptyList(),
    val toolWebSearch: Boolean = false,
    val toolWebFetch: Boolean = false,
    val toolXSearch: Boolean = false,
    val toolDatetime: Boolean = false
) {
    val isStreaming: Boolean get() = streams.isNotEmpty()
    val currentModel: ModelEntity? get() = models.firstOrNull { it.id == modelId }
    val compareModel: ModelEntity? get() = models.firstOrNull { it.id == compareModelId }
    val isPrivate: Boolean get() = conversation?.isPrivate ?: newPrivate
    val isKenari: Boolean get() = provider?.isKenari() == true
    val providerMismatch: Boolean
        get() = conversation != null && provider != null && conversation.providerId != provider.id
    val status: String? get() = streams.values.firstNotNullOfOrNull { it.status } ?: convStatus ?: flash
    val activeTools: Int get() = listOf(toolWebSearch, toolWebFetch, toolXSearch, toolDatetime).count { it }

    /** Pesan user yang boleh diedit di tempat: 5 pesan user terakhir. */
    val editableUserIds: Set<String>
        get() = messages.filter { it.role == "user" }.takeLast(5).map { it.id }.toSet()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val c: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(ChatUiState(budget = c.settings.state.value.contextBudget))
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private val convId = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            c.providers.active.collect { p ->
                _ui.update { it.copy(provider = p, hasKey = p?.let { pr -> c.providers.keyFor(pr) != null } ?: false) }
                pickModel()
            }
        }
        viewModelScope.launch {
            c.providers.active.map { it?.id }.distinctUntilChanged().flatMapLatest { id ->
                if (id == null) flowOf(emptyList<ModelEntity>()) else c.models.observe(id)
            }.collect { list ->
                _ui.update { it.copy(models = list) }
                pickModel()
            }
        }
        val conv = convId.flatMapLatest { id -> if (id == null) flowOf<ConversationEntity?>(null) else c.chats.observeConversation(id) }
        viewModelScope.launch {
            conv.collect { cv ->
                val name = cv?.let { c.providers.get(it.providerId)?.name }
                val origin = cv?.forkedFromConversationId?.let { oid -> c.chats.getConversation(oid)?.title ?: "(sudah dihapus)" }
                _ui.update {
                    it.copy(
                        conversation = cv, convProviderName = name, forkedFromTitle = origin,
                        locked = cv?.isPrivate == true && !c.vault.isOpen
                    )
                }
                pickModel()
            }
        }
        val key = conv.map { it?.id to (it?.isPrivate ?: false) }.distinctUntilChanged()
        viewModelScope.launch {
            key.flatMapLatest { (id, priv) -> if (id == null) flowOf(emptyList<MessageEntity>()) else c.chats.observeMessages(id, priv) }
                .collect { list ->
                    _ui.update { it.copy(messages = list) }
                    recomputeContext()
                }
        }
        viewModelScope.launch {
            key.flatMapLatest { (id, priv) -> if (id == null) flowOf(emptyList<AttachmentEntity>()) else c.chats.observeAttachments(id, priv) }
                .collect { list -> _ui.update { it.copy(attachments = list.groupBy { a -> a.messageId }) } }
        }
        viewModelScope.launch {
            key.flatMapLatest { (id, _) -> if (id == null) flowOf(emptyList<TagEntity>()) else c.chats.observeTagsFor(id) }
                .collect { list -> _ui.update { it.copy(convTags = list) } }
        }
        // Stream & status dari mesin chat (hidup di level app).
        viewModelScope.launch {
            combine(c.engine.streams, c.engine.convStatus, convId) { streams, statuses, id ->
                Triple(streams.filterValues { it.convId == id }, id?.let { statuses[it] }, id)
            }.collect { (streams, status, _) -> _ui.update { it.copy(streams = streams, convStatus = status) } }
        }
        viewModelScope.launch {
            c.settings.state.collect { s ->
                _ui.update {
                    it.copy(
                        budget = s.contextBudget, toolWebSearch = s.toolWebSearch, toolWebFetch = s.toolWebFetch,
                        toolXSearch = s.toolXSearch, toolDatetime = s.toolDatetime
                    )
                }
                recomputeContext()
            }
        }
        viewModelScope.launch { c.chats.observeFolders().collect { f -> _ui.update { it.copy(folders = f) } } }
        viewModelScope.launch { c.chats.observeTags().collect { t -> _ui.update { it.copy(tags = t) } } }
    }

    // ---------- Navigasi percakapan ----------

    fun openChat(id: String?, newPrivate: Boolean = false) {
        convId.value = id
        _ui.update {
            it.copy(
                conversation = if (id == null) null else it.conversation?.takeIf { cv -> cv.id == id },
                messages = if (id == null) emptyList() else it.messages,
                forkedFromTitle = if (id == null) null else it.forkedFromTitle,
                newPrivate = newPrivate, pending = emptyList(), error = null, compareModelId = null
            )
        }
        pickModel()
    }

    fun refresh() {
        val p = _ui.value.provider
        _ui.update {
            it.copy(
                hasKey = p?.let { pr -> c.providers.keyFor(pr) != null } ?: false,
                locked = it.conversation?.isPrivate == true && !c.vault.isOpen
            )
        }
    }

    fun unlocked() {
        c.vault.open()
        _ui.update { it.copy(locked = false) }
    }

    private fun pickModel() {
        val s = _ui.value
        val p = s.provider ?: return
        val cv = s.conversation
        val wanted = when {
            cv != null && cv.providerId == p.id -> cv.modelId
            s.modelId != null && s.models.any { it.id == s.modelId } -> s.modelId
            else -> p.lastModelId
        }
        val chosen = wanted?.takeIf { w -> s.models.isEmpty() || s.models.any { it.id == w } }
            ?: s.models.firstOrNull()?.id ?: wanted
        if (chosen != s.modelId) _ui.update { it.copy(modelId = chosen) }
        if (s.compareModelId != null && s.models.none { it.id == s.compareModelId }) _ui.update { it.copy(compareModelId = null) }
    }

    private fun recomputeContext() {
        val s = _ui.value
        val total = s.messages.filter { it.isSelected }.sumOf { Tokens.estimate(it.content) } +
            s.attachments.values.flatten().sumOf { it.estTokens }
        _ui.update { it.copy(contextTokens = total) }
    }

    private fun flash(text: String) {
        _ui.update { it.copy(flash = text) }
        viewModelScope.launch {
            delay(4_000)
            _ui.update { if (it.flash == text) it.copy(flash = null) else it }
        }
    }

    // ---------- Pengaturan percakapan ----------

    fun selectModel(id: String) {
        val s = _ui.value
        val p = s.provider ?: return
        _ui.update { it.copy(modelId = id) }
        viewModelScope.launch {
            c.providers.setLastModel(p.id, id)
            s.conversation?.let { cv -> if (cv.providerId == p.id) c.chats.updateConversation(cv.copy(modelId = id)) }
        }
    }

    fun setCompareModel(id: String?) = _ui.update { it.copy(compareModelId = id) }

    fun toggleTool(tool: String) {
        c.settings.update {
            when (tool) {
                "web_search" -> it.copy(toolWebSearch = !it.toolWebSearch)
                "web_fetch" -> it.copy(toolWebFetch = !it.toolWebFetch)
                "x_search" -> it.copy(toolXSearch = !it.toolXSearch)
                "datetime" -> it.copy(toolDatetime = !it.toolDatetime)
                else -> it
            }
        }
    }

    fun activateConversationProvider() {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch {
            if (c.providers.get(cv.providerId) != null) c.providers.activate(cv.providerId)
            else showError("Penyedia chat ini sudah dihapus.")
        }
    }

    fun continueWithActiveProvider() {
        val s = _ui.value
        val cv = s.conversation ?: return
        val p = s.provider ?: return
        val m = s.modelId ?: return
        viewModelScope.launch { c.chats.updateConversation(cv.copy(providerId = p.id, modelId = m)) }
    }

    fun attach(uri: Uri) {
        _ui.update { it.copy(attaching = true) }
        viewModelScope.launch {
            try {
                val a = c.files.extract(uri)
                _ui.update { it.copy(pending = it.pending + a, attaching = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(attaching = false, error = e.message ?: "File gagal diproses") }
            }
        }
    }

    fun removePending(id: String) = _ui.update { it.copy(pending = it.pending.filterNot { p -> p.id == id }) }
    fun dismissError() = _ui.update { it.copy(error = null) }
    fun dismissLimit() = _ui.update { it.copy(limitPrompt = null) }
    fun showError(msg: String) = _ui.update { it.copy(error = msg) }
    fun consumeDraft() = _ui.update { it.copy(draft = null) }
    fun setDraft(text: String) = _ui.update { it.copy(draft = text) }

    fun toggleBookmark(m: MessageEntity) {
        viewModelScope.launch { c.chats.setBookmark(m.id, !m.bookmarked) }
    }

    fun rename(title: String) {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.updateConversation(cv.copy(title = title.trim().ifBlank { cv.title }, autoTitled = true)) }
    }

    fun setSystemPrompt(prompt: String) {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.updateConversation(cv.copy(systemPrompt = prompt.ifBlank { null })) }
    }

    fun togglePin() {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.updateConversation(cv.copy(pinned = !cv.pinned)) }
    }

    fun setPrivate(makePrivate: Boolean) {
        val cv = _ui.value.conversation ?: return
        if (makePrivate) c.vault.open()
        viewModelScope.launch { c.chats.setPrivate(cv.id, makePrivate) }
    }

    fun setFolder(folderId: String?) {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.setFolder(cv.id, folderId) }
    }

    fun setTags(ids: Set<String>) {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.setTags(cv.id, ids) }
    }

    fun clearSummary() {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.updateConversation(cv.copy(summary = null, summaryUpToMessageId = null)) }
    }

    fun deleteConversation() {
        val cv = _ui.value.conversation ?: return
        c.engine.stop(cv.id)
        viewModelScope.launch {
            c.chats.deleteConversation(cv.id)
            openChat(null)
        }
    }

    fun usageInConversation(): Flow<List<UsageRow>> =
        _ui.value.conversation?.let { c.chats.usageInConversation(it.id) } ?: emptyFlow()

    fun stop() {
        _ui.value.conversation?.let { c.engine.stop(it.id) }
    }

    // ---------- Kirim, ulangi, edit, cabang ----------

    private fun dayStart(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun monthStart(): Long = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** null = boleh kirim; selain itu pesan konfirmasi. */
    private suspend fun limitMessage(): String? {
        val s = c.settings.state.value
        if (s.dailyLimit > 0 && c.chats.totalCostSince(dayStart()) >= s.dailyLimit)
            return "Perkiraan biaya hari ini sudah mencapai batas harian yang kamu atur."
        if (s.monthlyLimit > 0 && c.chats.totalCostSince(monthStart()) >= s.monthlyLimit)
            return "Perkiraan biaya bulan ini sudah mencapai batas bulanan yang kamu atur."
        return null
    }

    fun send(text: String, force: Boolean = false) {
        val s = _ui.value
        if (s.isStreaming) return
        if (text.isBlank() && s.pending.isEmpty()) return
        val p = s.provider ?: return
        val key = c.providers.keyFor(p) ?: run {
            _ui.update { it.copy(hasKey = false, error = AppError.MissingKey.message) }
            return
        }
        val modelId = s.modelId ?: run { showError("Pilih model dulu."); return }
        val compareId = s.compareModelId?.takeIf { it != modelId }
        viewModelScope.launch {
            if (!force) limitMessage()?.let { msg -> _ui.update { it.copy(limitPrompt = msg) }; return@launch }
            val model = c.models.get(p.id, modelId)
            val model2 = compareId?.let { c.models.get(p.id, it) }
            if (s.pending.any { it.kind == "image" } && (model?.vision != true || (compareId != null && model2?.vision != true))) {
                showError("Model yang dipilih tidak bisa membaca gambar. Ganti ke model yang mendukung gambar.")
                return@launch
            }
            val now = System.currentTimeMillis()
            val cv = s.conversation ?: ConversationEntity(
                id = c.chats.newId(),
                title = text.lineSequence().firstOrNull()?.take(48)?.ifBlank { null }
                    ?: s.pending.firstOrNull()?.fileName ?: "Percakapan baru",
                providerId = p.id, modelId = modelId, isPrivate = s.newPrivate,
                createdAt = now, updatedAt = now, autoTitled = false
            ).also {
                c.chats.createConversation(it)
                convId.value = it.id
            }
            val userMsg = MessageEntity(
                id = c.chats.newId(), conversationId = cv.id, role = "user",
                content = text.trim(), status = "DONE", createdAt = now
            )
            c.chats.insertMessage(userMsg, cv.isPrivate)
            c.chats.insertAttachments(s.pending.map { a ->
                AttachmentEntity(a.id, userMsg.id, a.fileName, a.mimeType, a.localPath, a.kind, a.text, a.pageCount, a.estTokens)
            }, cv.isPrivate)
            _ui.update { it.copy(pending = emptyList(), error = null) }
            startAnswer(cv.copy(modelId = modelId, providerId = p.id), p, key, modelId, model, compareId, model2)
        }
    }

    private suspend fun startAnswer(
        cv: ConversationEntity, p: ProviderEntity, key: String,
        modelId: String, model: ModelEntity?, compareId: String?, model2: ModelEntity?
    ) {
        val conv = c.engine.ensureSummary(cv, p, key, modelId)
        if (compareId != null) {
            val group = c.chats.newId()
            c.engine.generate(conv, p, key, modelId, model, groupId = group, selected = true)
            c.engine.generate(conv, p, key, compareId, model2, groupId = group, selected = false)
        } else {
            c.engine.generate(conv, p, key, modelId, model)
        }
    }

    /** Hapus jawaban terakhir lalu minta ulang dengan konteks yang sama. */
    fun regenerate() {
        val s = _ui.value
        if (s.isStreaming) return
        val cv = s.conversation ?: return
        val p = s.provider ?: return
        val key = c.providers.keyFor(p) ?: return
        val modelId = s.modelId ?: return
        viewModelScope.launch {
            c.chats.deleteTrailingAssistant(cv.id)
            val fresh = c.chats.getConversation(cv.id) ?: cv
            startAnswer(fresh, p, key, modelId, c.models.get(p.id, modelId), null, null)
        }
    }

    /** Edit pesan user di tempat: pesan sesudahnya dihapus lalu dijawab ulang. */
    fun editUserMessage(m: MessageEntity, newText: String) {
        val s = _ui.value
        if (s.isStreaming || newText.isBlank()) return
        val cv = s.conversation ?: return
        val p = s.provider ?: return
        val key = c.providers.keyFor(p) ?: run { showError(AppError.MissingKey.message ?: ""); return }
        val modelId = s.modelId ?: return
        viewModelScope.launch {
            c.chats.editUserMessage(cv, m.id, newText)
            val fresh = c.chats.getConversation(cv.id) ?: cv
            startAnswer(fresh, p, key, modelId, c.models.get(p.id, modelId), null, null)
        }
    }

    /** Edit isi jawaban AI (mis. merapikan sebelum dipakai sebagai konteks). */
    fun editAssistantMessage(m: MessageEntity, newText: String) {
        val cv = _ui.value.conversation ?: return
        viewModelScope.launch { c.chats.updateMessage(m.copy(content = newText), cv.isPrivate) }
    }

    /** Pilih jawaban mana dari "Bandingkan" yang dipakai sebagai konteks. */
    fun selectAlternative(m: MessageEntity) {
        val g = m.compareGroupId ?: return
        viewModelScope.launch { c.chats.selectInGroup(g, m.id) }
    }

    fun forkFrom(m: MessageEntity) {
        val cv = _ui.value.conversation ?: return
        if (_ui.value.isStreaming) return
        viewModelScope.launch {
            val id = c.chats.fork(cv.id, m.id, inclusive = true)
            if (id == null) { showError("Gagal membuat cabang."); return@launch }
            openChat(id)
            flash("Cabang dibuat. Chat asli tidak berubah.")
        }
    }

    fun editAndFork(m: MessageEntity) {
        val cv = _ui.value.conversation ?: return
        if (_ui.value.isStreaming) return
        viewModelScope.launch {
            val id = c.chats.fork(cv.id, m.id, inclusive = false)
            if (id == null) { showError("Gagal membuat cabang."); return@launch }
            openChat(id)
            _ui.update { it.copy(draft = m.content) }
            flash("Cabang dibuat. Ubah pesanmu lalu kirim.")
        }
    }

    fun openOrigin() {
        val oid = _ui.value.conversation?.forkedFromConversationId ?: return
        viewModelScope.launch { if (c.chats.getConversation(oid) != null) openChat(oid) }
    }
}
