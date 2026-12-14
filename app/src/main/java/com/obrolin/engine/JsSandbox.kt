package com.obrolin.engine

import android.content.Context
import android.util.Log
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import com.obrolin.domain.JsWrapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class JsResult(val output: String, val error: Boolean, val ms: Long)

/**
 * Sandbox JavaScript berbasis androidx.javascriptengine (V8 dari WebView, berjalan di proses
 * terisolasi milik sistem): tanpa internet, tanpa akses file, tanpa akses ke data app.
 * Setiap eksekusi memakai isolate baru agar tidak ada sisa variabel antar-eksekusi.
 */
class JsSandbox(private val context: Context) {

    private val mutex = Mutex()
    private var sandbox: JavaScriptSandbox? = null
    private val decimalJs: String by lazy {
        runCatching { context.assets.open("sandbox/decimal.js").bufferedReader().use { it.readText() } }.getOrDefault("")
    }

    /** false bila WebView di HP terlalu lama / tidak mendukung sandbox. */
    val supported: Boolean by lazy { runCatching { JavaScriptSandbox.isSupported() }.getOrDefault(false) }

    private suspend fun obtain(): JavaScriptSandbox {
        sandbox?.let { return it }
        val s = JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext).await()
        sandbox = s
        return s
    }

    suspend fun run(code: String, attachments: Map<String, String>, timeoutMs: Long = 10_000): JsResult = mutex.withLock {
        if (!supported) return@withLock JsResult("Sandbox JavaScript tidak didukung di perangkat ini (perbarui Android System WebView).", true, 0)
        val start = System.currentTimeMillis()
        var isolate: JavaScriptIsolate? = null
        try {
            val sb = withContext(Dispatchers.Main) { obtain() }
            isolate = if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                sb.createIsolate(IsolateStartupParameters().apply { maxHeapSizeBytes = 64L * 1024 * 1024 })
            } else sb.createIsolate()
            val iso = isolate
            if (decimalJs.isNotEmpty()) iso.evaluateJavaScriptAsync(decimalJs).await()
            val raw = withTimeoutOrNull(timeoutMs) {
                iso.evaluateJavaScriptAsync(JsWrapper.wrap(code, attachments)).await()
            }
            val ms = System.currentTimeMillis() - start
            if (raw == null) return@withLock JsResult("Error: waktu habis (${timeoutMs / 1000} detik). Kemungkinan perulangan tanpa akhir.", true, ms)
            val (text, isErr) = JsWrapper.format(raw)
            JsResult(text, isErr, ms)
        } catch (e: Exception) {
            Log.w("JsSandbox", "eksekusi gagal", e)
            val ms = System.currentTimeMillis() - start
            val msg = when (e.javaClass.simpleName) {
                "MemoryLimitExceededException" -> "Error: memori sandbox habis (maks 64 MB)."
                "SandboxDeadException", "IsolateTerminatedException" -> { reset(); "Error: sandbox berhenti (${e.message ?: "tanpa pesan"})." }
                else -> "Error: ${e.message ?: e.javaClass.simpleName}"
            }
            JsResult(msg, true, ms)
        } finally {
            runCatching { isolate?.close() }
        }
    }

    private fun reset() {
        runCatching { sandbox?.close() }
        sandbox = null
    }

    /** Tutup koneksi sandbox saat tidak dipakai (dipanggil saat tidak ada jawaban yang sedang ditulis). */
    suspend fun release() = mutex.withLock { reset() }
}
