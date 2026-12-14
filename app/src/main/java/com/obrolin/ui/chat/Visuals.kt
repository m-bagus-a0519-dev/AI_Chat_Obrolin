package com.obrolin.ui.chat

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import kotlin.coroutines.resume

/** Jenis visual di dalam jawaban. */
enum class VisualKind { CHART, MERMAID }

private const val ASSET_HOST = "https://appassets.androidplatform.net/"

/** Halaman HTML untuk satu grafik/diagram. Data dikirim sebagai base64 agar tidak bisa menyisipkan script. */
fun visualHtml(kind: VisualKind, source: String, dark: Boolean, fullscreen: Boolean): String {
    val b64 = Base64.encodeToString(source.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val fg = if (dark) "#E3E4E8" else "#1A1C1E"
    val lib = if (kind == VisualKind.CHART) "chart.umd.min.js" else "mermaid.min.js"
    val viewport = if (fullscreen) "width=device-width, initial-scale=1, maximum-scale=6, user-scalable=yes" else "width=device-width, initial-scale=1, user-scalable=no"
    val body = if (kind == VisualKind.CHART)
        """<div style="position:relative;width:100%;height:${if (fullscreen) "92vh" else "100vh"}"><canvas id="c"></canvas></div>"""
    else """<div id="root" style="padding:4px 0"></div>"""
    val script = if (kind == VisualKind.CHART) """
        try {
          var spec = JSON.parse(ObrolinVisual.decodeB64(B64));
          window.__chart = ObrolinVisual.renderChart(document.getElementById('c'), spec, DARK);
          window.__done = true;
        } catch (e) { window.__error = String(e && e.message || e); window.__done = true; }
        window.__prepPng = function () { window.__png = window.__chart ? window.__chart.toBase64Image('image/png', 1) : ''; };
    """ else """
        ObrolinVisual.renderMermaid(document.getElementById('root'), ObrolinVisual.decodeB64(B64), DARK)
          .then(function () { window.__done = true; })
          .catch(function (e) { window.__error = String(e && e.message || e); window.__done = true; });
        window.__prepPng = function () {
          window.__png = null;
          var svg = document.querySelector('#root svg');
          if (!svg) { window.__png = ''; return; }
          ObrolinVisual.svgToPng(svg, DARK, 2).then(function (u) { window.__png = u; }).catch(function () { window.__png = ''; });
        };
        window.__svg = function () { var s = document.querySelector('#root svg'); return s ? new XMLSerializer().serializeToString(s) : ''; };
    """
    return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="$viewport">
<style>html,body{margin:0;background:transparent;color:$fg;font:14px sans-serif;overflow:${if (fullscreen) "auto" else "hidden"}}</style>
</head><body>$body
<script src="${ASSET_HOST}assets/web/lib/$lib"></script>
<script src="${ASSET_HOST}assets/web/lib/obrolin-visual.js"></script>
<script>var B64 = "$b64"; var DARK = $dark;
$script</script></body></html>"""
}

/** WebView terkunci: hanya boleh memuat aset app, tanpa akses file, tanpa jembatan ke Android. */
@SuppressLint("SetJavaScriptEnabled")
fun lockedWebView(context: Context, zoom: Boolean): WebView {
    val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(0)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        settings.setSupportZoom(zoom)
        settings.builtInZoomControls = zoom
        settings.displayZoomControls = false
        isVerticalScrollBarEnabled = zoom
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host == "appassets.androidplatform.net") return loader.shouldInterceptRequest(url)
                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
        }
    }
}

/** evaluateJavascript sebagai suspend; mengembalikan string polos (tanpa tanda kutip JSON). */
suspend fun WebView.evalString(js: String): String? = suspendCancellableCoroutine { cont ->
    evaluateJavascript(js) { raw ->
        val v = runCatching { (Json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull }.getOrNull()
        if (cont.isActive) cont.resume(v)
    }
}

/** Tunggu render selesai. Mengembalikan Pair(tinggi px CSS, error). */
private suspend fun WebView.awaitRender(): Pair<Int?, String?> {
    repeat(60) {
        delay(120)
        val r = evalString("(function(){if(!window.__done)return '';if(window.__error)return 'E:'+window.__error;var r=document.getElementById('root');return String(r?r.scrollHeight:0)})()")
        if (!r.isNullOrEmpty()) return if (r.startsWith("E:")) null to r.removePrefix("E:") else r.toIntOrNull() to null
    }
    return null to "Waktu render habis"
}

/** Ekspor PNG lalu bagikan lewat menu Bagikan Android. */
private suspend fun WebView.sharePng(context: Context, name: String) {
    evaluateJavascript("window.__prepPng && window.__prepPng()", null)
    var url: String? = null
    for (i in 0 until 40) {
        delay(100)
        val v = evalString("window.__png === undefined || window.__png === null ? '' : ('P:' + window.__png)")
        if (!v.isNullOrEmpty()) { url = v.removePrefix("P:"); break }
    }
    if (url.isNullOrBlank() || !url.startsWith("data:image/png;base64,")) return
    val bytes = Base64.decode(url.substringAfter(","), Base64.DEFAULT)
    shareFile(context, bytes, "$name.png", "image/png")
}

fun shareFile(context: Context, bytes: ByteArray, fileName: String, mime: String) {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val f = File(dir, fileName)
    f.writeBytes(bytes)
    val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Bagikan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Grafik (```chart) atau diagram (```mermaid) di dalam jawaban.
 * closed = false berarti blok masih ditulis (streaming): tampilkan placeholder dulu.
 */
@Composable
fun VisualBlock(kind: VisualKind, source: String, closed: Boolean, onFix: ((String) -> Unit)?) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scope = rememberCoroutineScope()
    var height by remember(source) { mutableStateOf(if (kind == VisualKind.CHART) 280 else 160) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    var loading by remember(source) { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var full by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    val label = if (kind == VisualKind.CHART) "grafik" else "diagram"

    if (!closed) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Menyiapkan $label…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth()) {
            if (error == null) {
                Box(Modifier.fillMaxWidth().height(height.dp)) {
                    AndroidView(
                        factory = { ctx ->
                            lockedWebView(ctx, zoom = false).also { wv ->
                                webView = wv
                                wv.loadDataWithBaseURL(ASSET_HOST, visualHtml(kind, source, dark, false), "text/html", "utf-8", null)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp), strokeWidth = 2.dp)
                }
            } else {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp)) {
                    Text("Gagal menggambar $label", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(error.orEmpty().take(300), fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (onFix != null) TextButton(onClick = {
                        onFix("Blok ```${if (kind == VisualKind.CHART) "chart" else "mermaid"} gagal digambar dengan error: ${error.orEmpty().take(300)}\nTolong perbaiki dan tulis ulang bloknya.")
                    }) { Text("Perbaiki") }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (error == null) {
                    TextButton(onClick = { full = true }) {
                        Icon(Icons.Outlined.Fullscreen, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Layar penuh", fontSize = 12.5.sp)
                    }
                    TextButton(onClick = { webView?.let { wv -> scope.launch { wv.sharePng(context, "obrolin_$label") } } }) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("PNG", fontSize = 12.5.sp)
                    }
                    if (kind == VisualKind.MERMAID) TextButton(onClick = {
                        webView?.let { wv ->
                            scope.launch {
                                val svg = wv.evalString("window.__svg ? window.__svg() : ''")
                                if (!svg.isNullOrBlank()) shareFile(context, svg.toByteArray(), "obrolin_diagram.svg", "image/svg+xml")
                            }
                        }
                    }) { Text("SVG", fontSize = 12.5.sp) }
                }
                TextButton(onClick = { showSource = !showSource }) {
                    Text(if (showSource) "Sembunyikan ${if (kind == VisualKind.CHART) "data" else "kode"}" else "Lihat ${if (kind == VisualKind.CHART) "data" else "kode"}", fontSize = 12.5.sp)
                }
            }
            if (showSource) Text(
                source, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                softWrap = false
            )
        }
    }

    LaunchedEffect(webView, source) {
        val wv = webView ?: return@LaunchedEffect
        val (h, err) = wv.awaitRender()
        loading = false
        if (err != null) error = err
        else if (kind == VisualKind.MERMAID && h != null && h > 0) height = (h + 8).coerceIn(80, 1400)
    }

    if (full) FullscreenVisual(kind, source, dark) { full = false }
}

@Composable
private fun FullscreenVisual(kind: VisualKind, source: String, dark: Boolean, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Tutup") }
                    Text(if (kind == VisualKind.CHART) "Grafik" else "Diagram · cubit untuk zoom", fontSize = 15.sp)
                }
                AndroidView(
                    factory = { ctx ->
                        lockedWebView(ctx, zoom = true).also { wv ->
                            wv.loadDataWithBaseURL(ASSET_HOST, visualHtml(kind, source, dark, true), "text/html", "utf-8", null)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Gabungkan blok html/css/js dari satu jawaban jadi satu dokumen untuk pratinjau.
 * Blok html terakhir dipakai sebagai kerangka; css disisipkan di <head>, js sebelum </body>.
 */
object PreviewBuilder {
    fun build(blocks: List<MdBlock>): String? {
        val codes = blocks.filterIsInstance<MdBlock.Code>()
        val html = codes.lastOrNull { it.lang.lowercase() in setOf("html", "htm", "xhtml") }?.code ?: return null
        val css = codes.filter { it.lang.lowercase() == "css" }.joinToString("\n") { it.code }
        val js = codes.filter { it.lang.lowercase() in setOf("js", "javascript") }.joinToString("\n;\n") { it.code }
        var doc = if (html.contains("<html", ignoreCase = true) || html.contains("<body", ignoreCase = true)) html
        else "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head><body>\n$html\n</body></html>"
        if (css.isNotBlank()) {
            val style = "<style>\n$css\n</style>"
            doc = if (doc.contains("</head>", ignoreCase = true)) doc.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$style</head>") else style + doc
        }
        if (js.isNotBlank()) {
            val script = "<script>\n$js\n</script>"
            val idx = doc.lastIndexOf("</body>", ignoreCase = true)
            doc = if (idx >= 0) doc.substring(0, idx) + script + doc.substring(idx) else doc + script
        }
        return doc
    }
}
