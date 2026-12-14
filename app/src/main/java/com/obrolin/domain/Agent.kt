package com.obrolin.domain

import com.obrolin.data.remote.ChatEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Satu function call lengkap dari model. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** Menggabungkan potongan delta.tool_calls (per index) menjadi panggilan utuh. */
class ToolCallAccumulator {
    private class Part(var id: String? = null, var name: String = "", val args: StringBuilder = StringBuilder())
    private val parts = sortedMapOf<Int, Part>()

    fun add(d: ChatEvent.ToolCallDelta) {
        val p = parts.getOrPut(d.index) { Part() }
        if (!d.id.isNullOrEmpty()) p.id = d.id
        // Sebagian penyedia mengirim nama utuh tiap chunk, sebagian bertahap.
        if (!d.name.isNullOrEmpty()) p.name = if (p.name.isEmpty() || d.name.startsWith(p.name)) d.name else p.name + d.name
        if (!d.arguments.isNullOrEmpty()) p.args.append(d.arguments)
    }

    fun isEmpty() = parts.isEmpty()

    fun result(): List<ToolCall> = parts.entries.filter { it.value.name.isNotBlank() }.map { (i, p) ->
        ToolCall(p.id ?: "call_$i", p.name, p.args.toString().ifBlank { "{}" })
    }
}

/** Satu langkah alat yang ditampilkan di UI & disimpan di MessageEntity.toolTrace. */
data class ToolStep(
    val name: String,
    val code: String,
    val output: String = "",
    val error: Boolean = false,
    val ms: Long = 0,
    val running: Boolean = false
)

object ToolTrace {
    fun encode(steps: List<ToolStep>): String? = if (steps.isEmpty()) null else buildJsonArray {
        steps.forEach { s ->
            add(buildJsonObject {
                put("name", s.name); put("code", s.code); put("output", s.output); put("error", s.error); put("ms", s.ms)
            })
        }
    }.toString()

    fun decode(json: String?): List<ToolStep> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            (Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                ToolStep(
                    name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: "alat",
                    code = (o["code"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    output = (o["output"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    error = (o["error"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    ms = (o["ms"] as? JsonPrimitive)?.longOrNull ?: 0
                )
            }
        }.getOrDefault(emptyList())
    }
}

object AgentPrompts {
    const val RUN_JS = "run_javascript"

    /** Definisi function tool untuk sandbox JavaScript. */
    fun runJsTool(): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", RUN_JS)
            put(
                "description",
                "Jalankan JavaScript (ES2020) di sandbox terisolasi tanpa internet untuk menghitung dengan tepat. " +
                    "Kode sinkron; tampilkan hasil dengan console.log(...) atau biarkan ekspresi terakhir sebagai hasil. " +
                    "Tersedia: Math, Date, Intl, JSON, BigInt, Decimal (decimal.js, untuk uang/desimal presisi), " +
                    "dan ATTACHMENTS (objek nama berkas -> isi teks lampiran chat). Batas waktu 10 detik."
            )
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("code") {
                        put("type", "string")
                        put("description", "Kode JavaScript yang dijalankan")
                    }
                }
                putJsonArray("required") { add(JsonPrimitive("code")) }
            }
        }
    }

    /** Panduan format tampilan (grafik/diagram/HTML) + cara memakai alat. Ditambahkan ke system prompt. */
    fun guide(runCode: Boolean): String = buildString {
        append("Aplikasi ini bisa menampilkan:\n")
        append("- Grafik: blok ```chart berisi JSON murni {\"type\":\"bar|line|area|pie|doughnut|scatter|radar|horizontalBar\",")
        append("\"title\":\"...\",\"labels\":[...],\"datasets\":[{\"label\":\"...\",\"data\":[...]}],\"xLabel\":\"...\",\"yLabel\":\"...\",\"stacked\":false}. ")
        append("Untuk scatter, data berisi {\"x\":..,\"y\":..}. Tanpa komentar atau fungsi.\n")
        append("- Diagram (flowchart, sequence, gantt, mindmap, ER, state, timeline, pie): blok ```mermaid. Beri tanda kutip pada label yang berisi simbol.\n")
        append("- Halaman web: blok ```html (boleh dipisah ```css dan ```js); pengguna bisa menekan Pratinjau. ")
        append("Internet diblokir di pratinjau, jadi utamakan kode tanpa library luar.\n")
        append("Gunakan ini hanya bila membantu; jangan membuat grafik bila tidak diminta atau tidak perlu.")
        if (runCode) {
            append("\nUntuk perhitungan yang harus tepat (uang, bunga, statistik, tanggal, konversi, data lampiran), ")
            append("panggil alat run_javascript alih-alih menghitung di kepala, lalu jelaskan hasilnya.")
        }
    }

    /** Pesan ke model ketika batas langkah/biaya tercapai. */
    const val LIMIT_NOTE = "Batas langkah atau biaya alat sudah tercapai. Jangan memanggil alat lagi; " +
        "jawab sekarang dengan informasi yang sudah ada dan sebutkan bila ada yang belum selesai."
}

/**
 * Pembungkus kode untuk sandbox: console.log ditangkap, ekspresi terakhir dikembalikan,
 * error ditangkap, hasil dikembalikan sebagai satu JSON string {out, value, error}.
 * Kode dikirim sebagai string literal JSON lalu dijalankan dengan indirect eval di scope global.
 */
object JsWrapper {
    const val MAX_OUTPUT = 8000

    fun wrap(code: String, attachments: Map<String, String>): String {
        val src = JsonPrimitive(code).toString()
        val att = buildJsonObject { attachments.forEach { (k, v) -> put(k, v) } }.toString()
        return """
(function () {
  var out = [];
  function fmt(v) {
    if (typeof v === 'string') return v;
    if (typeof v === 'undefined') return 'undefined';
    if (typeof v === 'bigint') return v.toString() + 'n';
    if (typeof v === 'function') return '[fungsi]';
    if (v && typeof v.toFixed === 'function' && typeof v.isFinite === 'function' && typeof v.toString === 'function' && v.constructor && v.constructor.name === 'Decimal') return v.toString();
    try {
      return JSON.stringify(v, function (k, x) {
        if (typeof x === 'bigint') return x.toString() + 'n';
        if (x && x.constructor && x.constructor.name === 'Decimal') return x.toString();
        if (x instanceof Map) return Object.fromEntries(x);
        if (x instanceof Set) return Array.from(x);
        return x;
      }, 2);
    } catch (e) { return String(v); }
  }
  function log() { out.push(Array.prototype.map.call(arguments, fmt).join(' ')); }
  globalThis.console = { log: log, info: log, warn: log, error: log, debug: log, table: log };
  globalThis.ATTACHMENTS = $att;
  var value, error = null;
  try { value = (0, eval)($src); } catch (e) { error = String(e && e.stack ? e.stack.split('\n').slice(0, 3).join('\n') : e); }
  var text = out.join('\n');
  return JSON.stringify({ out: text, value: (typeof value === 'undefined' || error) ? null : fmt(value), error: error });
})()
""".trimIndent()
    }

    /** Ubah JSON hasil sandbox jadi teks untuk model & UI. */
    fun format(raw: String?): Pair<String, Boolean> {
        val o = runCatching { Json.parseToJsonElement(raw ?: "") as JsonObject }.getOrNull()
            ?: return (raw ?: "").take(MAX_OUTPUT) to false
        val out = (o["out"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val value = (o["value"] as? JsonPrimitive)?.contentOrNull
        val error = (o["error"] as? JsonPrimitive)?.contentOrNull
        val text = buildString {
            if (out.isNotEmpty()) append(out)
            if (value != null && value != "undefined") {
                if (isNotEmpty()) append('\n')
                append("⇒ ").append(value)
            }
            if (error != null) {
                if (isNotEmpty()) append('\n')
                append("Error: ").append(error)
            }
            if (isEmpty()) append("(tidak ada keluaran — pakai console.log untuk menampilkan hasil)")
        }
        val clipped = if (text.length > MAX_OUTPUT) text.take(MAX_OUTPUT) + "\n…(dipotong, ${text.length} karakter)" else text
        return clipped to (error != null)
    }

    /** Ambil argumen "code" dari JSON argumen function call (toleran terhadap teks polos). */
    fun codeFrom(arguments: String): String {
        val o = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
        val c = (o?.get("code") as? JsonPrimitive)?.contentOrNull
            ?: (o?.get("script") as? JsonPrimitive)?.contentOrNull
            ?: (o?.get("source") as? JsonPrimitive)?.contentOrNull
        return c ?: if (o == null) arguments else ""
    }
}
