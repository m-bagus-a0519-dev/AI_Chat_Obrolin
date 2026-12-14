package com.obrolin.data.repo

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    /** Anggaran konteks dalam token; 0 = maksimal (tanpa pemangkasan). */
    val contextBudget: Int = 16_000,
    val systemPrompt: String = "",
    /** Batas biaya bulanan / harian dalam Rupiah; 0 = tanpa batas. */
    val monthlyLimit: Long = 0,
    val dailyLimit: Long = 0,
    val privateTimeoutMin: Int = 5,
    /** "system" | "light" | "dark" */
    val theme: String = "system",
    val autoTitle: Boolean = true,
    val autoSummary: Boolean = true,
    val notifyOnFinish: Boolean = true,
    val notifyBalance: Boolean = true,
    // Server tools Kenari (hanya dipakai saat penyedia aktif = Kenari)
    val toolWebSearch: Boolean = false,
    val toolWebFetch: Boolean = false,
    val toolXSearch: Boolean = false,
    val toolDatetime: Boolean = false,
    val askedNotificationPermission: Boolean = false,
    // ---- Agen & alat (v0.4) ----
    /** Izinkan model menjalankan JavaScript di sandbox untuk menghitung. */
    val agentRunCode: Boolean = true,
    /** Maksimal putaran model per jawaban (3/5/8). */
    val agentMaxSteps: Int = 5,
    /** Batas biaya satu jawaban agen dalam Rupiah; 0 = tanpa batas. */
    val agentCostCap: Long = 500,
    /** Beri tahu model cara membuat grafik, diagram, dan halaman HTML. */
    val formatGuide: Boolean = true
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    private fun load() = AppSettings(
        contextBudget = prefs.getInt("contextBudget", 16_000),
        systemPrompt = prefs.getString("systemPrompt", "") ?: "",
        monthlyLimit = prefs.getLong("monthlyLimit", 0),
        dailyLimit = prefs.getLong("dailyLimit", 0),
        privateTimeoutMin = prefs.getInt("privateTimeoutMin", 5),
        theme = prefs.getString("theme", "system") ?: "system",
        autoTitle = prefs.getBoolean("autoTitle", true),
        autoSummary = prefs.getBoolean("autoSummary", true),
        notifyOnFinish = prefs.getBoolean("notifyOnFinish", true),
        notifyBalance = prefs.getBoolean("notifyBalance", true),
        toolWebSearch = prefs.getBoolean("toolWebSearch", false),
        toolWebFetch = prefs.getBoolean("toolWebFetch", false),
        toolXSearch = prefs.getBoolean("toolXSearch", false),
        toolDatetime = prefs.getBoolean("toolDatetime", false),
        askedNotificationPermission = prefs.getBoolean("askedNotificationPermission", false),
        agentRunCode = prefs.getBoolean("agentRunCode", true),
        agentMaxSteps = prefs.getInt("agentMaxSteps", 5),
        agentCostCap = prefs.getLong("agentCostCap", 500),
        formatGuide = prefs.getBoolean("formatGuide", true)
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_state.value)
        prefs.edit()
            .putInt("contextBudget", s.contextBudget)
            .putString("systemPrompt", s.systemPrompt)
            .putLong("monthlyLimit", s.monthlyLimit)
            .putLong("dailyLimit", s.dailyLimit)
            .putInt("privateTimeoutMin", s.privateTimeoutMin)
            .putString("theme", s.theme)
            .putBoolean("autoTitle", s.autoTitle)
            .putBoolean("autoSummary", s.autoSummary)
            .putBoolean("notifyOnFinish", s.notifyOnFinish)
            .putBoolean("notifyBalance", s.notifyBalance)
            .putBoolean("toolWebSearch", s.toolWebSearch)
            .putBoolean("toolWebFetch", s.toolWebFetch)
            .putBoolean("toolXSearch", s.toolXSearch)
            .putBoolean("toolDatetime", s.toolDatetime)
            .putBoolean("askedNotificationPermission", s.askedNotificationPermission)
            .putBoolean("agentRunCode", s.agentRunCode)
            .putInt("agentMaxSteps", s.agentMaxSteps)
            .putLong("agentCostCap", s.agentCostCap)
            .putBoolean("formatGuide", s.formatGuide)
            .apply()
        _state.value = s
    }
}
