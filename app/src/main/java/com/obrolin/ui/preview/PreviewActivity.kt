package com.obrolin.ui.preview

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.obrolin.ui.chat.shareFile
import com.obrolin.ui.theme.ObrolinTheme
import java.io.File

/**
 * Pratinjau HTML/CSS/JS buatan AI.
 *
 * Keamanan:
 * - Berjalan di proses terpisah (":preview") dengan folder data WebView sendiri, jadi tidak bisa
 *   menyentuh API key, database, atau cookie app utama.
 * - Tanpa jembatan JavaScript ke Android, tanpa akses file/content.
 * - Internet diblokir (CSP + pencegat request). Bisa diizinkan khusus CDN populer.
 * - Link dibuka di browser luar, bukan di dalam pratinjau.
 */
class PreviewActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FIX = "fix"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_PRIVATE = "private"
        private const val BASE = "https://preview.obrolin.invalid/"
        val CDN_HOSTS = setOf("cdnjs.cloudflare.com", "cdn.jsdelivr.net", "unpkg.com", "fonts.googleapis.com", "fonts.gstatic.com")

        fun intent(context: Context, html: String, isPriv: Boolean): Intent {
            val dir = File(context.cacheDir, "preview").apply { mkdirs() }
            val f = File(dir, "pratinjau.html")
            f.writeText(html)
            return Intent(context, PreviewActivity::class.java)
                .putExtra(EXTRA_PATH, f.absolutePath)
                .putExtra(EXTRA_PRIVATE, isPriv)
        }

        /** Siapkan dokumen: CSP, viewport sesuai ukuran layar, dan penangkap error ke konsol. */
        fun prepare(html: String, width: Int?, allowCdn: Boolean): String {
            val hosts = if (allowCdn) CDN_HOSTS.joinToString(" ") { "https://$it" } else ""
            val csp = "default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' data: blob: $hosts; " +
                "style-src 'unsafe-inline' data: $hosts; img-src data: blob: $hosts; font-src data: $hosts; " +
                "media-src data: blob:; connect-src 'none'; frame-src 'none'; form-action 'none'"
            val viewport = if (width == null) "width=device-width, initial-scale=1" else "width=$width"
            val head = """<meta http-equiv="Content-Security-Policy" content="$csp">""" +
                """<meta name="viewport" content="$viewport">""" +
                "<script>window.addEventListener('error',function(e){console.error((e.message||'Error')+(e.lineno?' (baris '+e.lineno+')':''))});" +
                "window.addEventListener('unhandledrejection',function(e){console.error('Promise ditolak: '+(e.reason&&e.reason.message||e.reason))});" +
                "window.alert=function(m){console.log('[alert] '+m)};window.confirm=function(m){console.log('[confirm] '+m);return true};" +
                "window.prompt=function(m,d){console.log('[prompt] '+m);return d||''};</script>"
            var doc = html.replace(Regex("<meta[^>]+name=[\"']viewport[\"'][^>]*>", RegexOption.IGNORE_CASE), "")
            val headTag = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(doc)
            doc = when {
                headTag != null -> doc.substring(0, headTag.range.last + 1) + head + doc.substring(headTag.range.last + 1)
                else -> {
                    val htmlTag = Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(doc)
                    if (htmlTag != null) doc.substring(0, htmlTag.range.last + 1) + "<head>$head</head>" + doc.substring(htmlTag.range.last + 1)
                    else "<head>$head</head>$doc"
                }
            }
            return doc
        }
    }

    data class LogLine(val level: String, val text: String)

    private val logs = mutableStateListOf<LogLine>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_PRIVATE, false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val path = intent.getStringExtra(EXTRA_PATH)
        val original = runCatching { path?.let { File(it).readText() } }.getOrNull().orEmpty()
        setContent { ObrolinTheme { PreviewScreen(original) } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PreviewScreen(original: String) {
        var code by remember { mutableStateOf(original) }
        var width by remember { mutableStateOf<Int?>(null) }
        var allowCdn by remember { mutableStateOf(false) }
        var tab by remember { mutableStateOf(0) }
        var reloadKey by remember { mutableStateOf(0) }
        var menu by remember { mutableStateOf(false) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri: Uri? ->
            uri?.let { u -> runCatching { contentResolver.openOutputStream(u)?.use { it.write(code.toByteArray()) } } }
        }
        val errors = logs.count { it.level == "ERROR" }

        Scaffold(topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Kembali") } },
                title = { Text("Pratinjau", fontSize = 17.sp) },
                actions = {
                    if (errors > 0) TextButton(onClick = {
                        val msg = buildString {
                            append("Pratinjau HTML menampilkan error berikut di konsol:\n")
                            logs.filter { it.level == "ERROR" }.take(10).forEach { append("- ").append(it.text.take(300)).append('\n') }
                            append("Tolong perbaiki kodenya dan tulis ulang lengkap.")
                        }
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_FIX, msg))
                        finish()
                    }) { Text("Perbaiki") }
                    IconButton(onClick = { logs.clear(); reloadKey++ }) { Icon(Icons.Outlined.Refresh, "Muat ulang") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Lainnya") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Simpan .html") }, onClick = { menu = false; save.launch("halaman.html") })
                            DropdownMenuItem(text = { Text("Bagikan .html") }, onClick = {
                                menu = false; shareFile(this@PreviewActivity, code.toByteArray(), "halaman.html", "text/html")
                            })
                            DropdownMenuItem(
                                text = { Text(if (allowCdn) "✓ Izinkan CDN (cdnjs, jsdelivr, unpkg)" else "Izinkan CDN (cdnjs, jsdelivr, unpkg)") },
                                onClick = { menu = false; allowCdn = !allowCdn; logs.clear(); reloadKey++ }
                            )
                        }
                    }
                }
            )
        }) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Tampilan") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = {
                        BadgedBox(badge = { if (errors > 0) Badge { Text("$errors") } }) { Text("Konsol") }
                    })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Kode") })
                }
                when (tab) {
                    0 -> {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                            listOf<Pair<String, Int?>>("Penuh" to null, "HP 390" to 390, "Tablet 768" to 768, "Desktop 1280" to 1280).forEach { (label, w) ->
                                FilterChip(selected = width == w, onClick = { width = w; logs.clear(); reloadKey++ },
                                    label = { Text(label, fontSize = 12.5.sp) }, modifier = Modifier.padding(end = 6.dp))
                            }
                        }
                        if (!allowCdn) Text(
                            "Internet diblokir. Kalau halaman butuh library dari CDN, aktifkan lewat menu ⋮.",
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        PreviewWeb(code, width, allowCdn, reloadKey)
                    }
                    1 -> ConsolePanel()
                    else -> Column(Modifier.fillMaxSize().padding(8.dp)) {
                        Row {
                            TextButton(onClick = { logs.clear(); reloadKey++; tab = 0 }) { Text("▶ Jalankan ulang") }
                            TextButton(onClick = { code = original }) { Text("Kembalikan asli") }
                        }
                        OutlinedTextField(
                            value = code, onValueChange = { code = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun PreviewWeb(code: String, width: Int?, allowCdn: Boolean, reloadKey: Int) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.setSupportMultipleWindows(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.setGeolocationEnabled(false)
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                            val lvl = when (m.messageLevel()) {
                                ConsoleMessage.MessageLevel.ERROR -> "ERROR"
                                ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                else -> "LOG"
                            }
                            if (logs.size < 500) logs.add(LogLine(lvl, m.message()))
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val u = request.url
                            val ok = u.scheme == "data" || u.scheme == "blob" || u.scheme == "about" ||
                                (allowCdnNow && u.scheme == "https" && u.host in CDN_HOSTS)
                            if (ok) return null
                            if (u.toString() != BASE) runOnUiThread { if (logs.size < 500) logs.add(LogLine("WARN", "Diblokir: $u")) }
                            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url
                            if (u.scheme == "http" || u.scheme == "https" || u.scheme == "mailto") {
                                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: ActivityNotFoundException) {}
                            }
                            return true
                        }
                    }
                }
            },
            update = { wv ->
                allowCdnNow = allowCdn
                val tag = "$reloadKey|$width|$allowCdn|${code.hashCode()}"
                if (wv.tag != tag) {
                    wv.tag = tag
                    wv.loadDataWithBaseURL(BASE, prepare(code, width, allowCdn), "text/html", "utf-8", null)
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White)
        )
    }

    @Volatile private var allowCdnNow = false

    @Composable
    private fun ConsolePanel() {
        if (logs.isEmpty()) {
            Text("Belum ada pesan konsol.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            items(logs) { l ->
                val color = when (l.level) {
                    "ERROR" -> MaterialTheme.colorScheme.error
                    "WARN" -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(
                    "${l.level.padEnd(5)} ${l.text}", color = color, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(vertical = 3.dp)
                )
            }
        }
    }
}
