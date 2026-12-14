package com.obrolin.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipFile

/** Lampiran yang sudah diproses di HP, belum disimpan ke database. */
data class PendingAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val localPath: String,
    val kind: String,           // "text" | "image"
    val text: String?,
    val pageCount: Int?,
    val estTokens: Int,
    val warning: String? = null
)

class FileTooLarge(msg: String) : Exception(msg)

/**
 * Mengubah file menjadi teks (TXT/MD/CSV/JSON/kode, PDF berteks, DOCX) atau gambar terkompresi.
 * Tidak butuh endpoint upload: teks disisipkan ke pesan, gambar dikirim sebagai base64.
 */
class FileExtractor(private val context: Context) {

    private val maxBytes = 20L * 1024 * 1024
    private val maxChars = 400_000
    private val textExt = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "ini", "toml",
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "html", "css", "c", "h", "cpp", "hpp",
        "cs", "go", "rs", "rb", "php", "swift", "dart", "sql", "sh", "gradle", "properties"
    )

    suspend fun extract(uri: Uri): PendingAttachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "file"
        var size = -1L
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        if (size > maxBytes) throw FileTooLarge("File lebih dari 20 MB")
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val ext = name.substringAfterLast('.', "").lowercase()

        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val out = File(dir, "${id}_$safeName")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { input.copyTo(it) }
        } ?: throw IllegalStateException("File tidak bisa dibuka")

        when {
            mime.startsWith("image/") -> image(id, name, out)
            mime == "application/pdf" || ext == "pdf" -> pdf(id, name, out)
            ext == "docx" -> docx(id, name, out)
            mime.startsWith("text/") || ext in textExt || mime == "application/json" -> plain(id, name, mime, out)
            else -> {
                out.delete()
                throw IllegalArgumentException("Jenis file belum didukung: .$ext")
            }
        }
    }

    private fun limit(text: String): Pair<String, String?> =
        if (text.length > maxChars) text.take(maxChars) to "Dipotong ke ${maxChars / 1000} ribu karakter pertama"
        else text to null

    private fun plain(id: String, name: String, mime: String, f: File): PendingAttachment {
        val (t, warn) = limit(f.readText(Charsets.UTF_8))
        return PendingAttachment(id, name, mime, f.absolutePath, "text", t, null, Tokens.estimate(t), warn)
    }

    private fun pdf(id: String, name: String, f: File): PendingAttachment {
        return PDDocument.load(f).use { doc ->
            val pages = doc.numberOfPages
            val raw = PDFTextStripper().getText(doc).trim()
            if (raw.length < 50 * maxOf(1, pages) / 4) {
                throw IllegalArgumentException("PDF ini tampaknya hasil scan (tanpa teks). Kirim halamannya sebagai gambar.")
            }
            val (t, warn) = limit(raw)
            PendingAttachment(id, name, "application/pdf", f.absolutePath, "text", t, pages, Tokens.estimate(t), warn)
        }
    }

    private fun docx(id: String, name: String, f: File): PendingAttachment {
        val sb = StringBuilder()
        ZipFile(f).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: throw IllegalArgumentException("DOCX tidak valid")
            zip.getInputStream(entry).use { input ->
                val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
                parser.setInput(input, "UTF-8")
                var ev = parser.eventType
                var inText = false
                while (ev != XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        XmlPullParser.START_TAG -> when (parser.name) {
                            "t" -> inText = true
                            "tab" -> sb.append('\t')
                            "br" -> sb.append('\n')
                        }
                        XmlPullParser.END_TAG -> when (parser.name) {
                            "t" -> inText = false
                            "p" -> sb.append('\n')
                        }
                        XmlPullParser.TEXT -> if (inText) sb.append(parser.text)
                    }
                    ev = parser.next()
                }
            }
        }
        val (t, warn) = limit(sb.toString().trim())
        return PendingAttachment(
            id, name, "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            f.absolutePath, "text", t, null, Tokens.estimate(t), warn
        )
    }

    /** Kompres ke sisi terpanjang ±1568 px, JPEG 85%. */
    private fun image(id: String, name: String, f: File): PendingAttachment {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1568) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("Gambar tidak bisa dibaca")
        val scale = minOf(1f, 1568f / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val jpg = File(f.parentFile, "${id}_img.jpg")
        FileOutputStream(jpg).use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        f.delete()
        return PendingAttachment(id, name, "image/jpeg", jpg.absolutePath, "image", null, null, Tokens.PER_IMAGE)
    }
}
