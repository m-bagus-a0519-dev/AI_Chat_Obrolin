package com.obrolin.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obrolin.AppContainer
import com.obrolin.data.db.ModelEntity
import com.obrolin.domain.Cost
import com.obrolin.ui.theme.Warn
import com.obrolin.ui.theme.WarnBg
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    container: AppContainer,
    s: ChatUiState,
    selectedId: String?,
    title: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
    clearLabel: String = "Matikan"
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var manualOpen by remember { mutableStateOf(false) }
    val list = s.models.filter {
        (query.isBlank() || it.id.contains(query, ignoreCase = true)) &&
            when (filter) {
                "vision" -> it.vision
                "free" -> it.isFree()
                else -> true
            }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("${s.provider?.name ?: "-"} · harga per 1 juta token", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (onClear != null) TextButton(onClick = onClear) { Text(clearLabel) }
                IconButton(onClick = {
                    val p = s.provider ?: return@IconButton
                    val key = container.providers.keyFor(p)
                    if (key == null) { message = "Isi API key dulu."; return@IconButton }
                    loading = true
                    scope.launch {
                        message = try {
                            "${container.models.refresh(p, key)} model chat dimuat"
                        } catch (e: Exception) {
                            e.message ?: "Gagal memuat"
                        }
                        loading = false
                    }
                }) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.Refresh, "Muat ulang daftar model")
                }
            }
            message?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text("Cari model") },
                shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill("Semua", filter == "all") { filter = "all" }
                FilterPill("Bisa gambar", filter == "vision") { filter = "vision" }
                FilterPill("Gratis", filter == "free") { filter = "free" }
                FilterPill("+ Model manual", false) { manualOpen = true }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(480.dp)) {
            if (list.isEmpty()) item {
                Text(
                    "Belum ada model. Tekan muat ulang, atau tambahkan model manual.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(list, key = { it.id }) { m -> ModelRow(m, m.id == selectedId) { onPick(m.id) } }
        }
    }

    if (manualOpen) ManualModelDialog(
        onDismiss = { manualOpen = false },
        onSave = { id, inP, outP, vision ->
            val p = s.provider
            if (p != null) scope.launch { container.models.addManual(p.id, id, inP, outP, vision) }
            manualOpen = false
        }
    )
}

fun ModelEntity.isFree(): Boolean = id.endsWith(":free") || (inputPricePerM == 0L && outputPricePerM == 0L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            label, fontSize = 13.sp,
            color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun ModelRow(m: ModelEntity, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(m.id, fontFamily = FontFamily.Monospace, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                if (m.isFree()) Badge("Gratis", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                else if ((m.outputPricePerM ?: 0) >= 100_000) Badge("Mahal", Warn, WarnBg)
                if (m.manual) Badge("Manual", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
            }
            val ctx = m.contextLength?.let { " · ${Cost.formatTokens(it.toLong())}" } ?: ""
            Text((if (m.vision) "Teks, gambar" else "Teks") + ctx, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${Cost.format(m.inputPricePerM)} masuk", fontSize = 12.sp)
            Text("${Cost.format(m.outputPricePerM)} keluar", fontSize = 12.sp)
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.Check, "Dipilih", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun Badge(text: String, fg: Color, bg: Color) {
    Text(
        text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun ManualModelDialog(onDismiss: () -> Unit, onSave: (String, Long?, Long?, Boolean) -> Unit) {
    var id by remember { mutableStateOf("") }
    var inP by remember { mutableStateOf("") }
    var outP by remember { mutableStateOf("") }
    var vision by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tambah model manual") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(id, { id = it }, label = { Text("ID model") }, singleLine = true)
                OutlinedTextField(inP, { inP = it.filter(Char::isDigit) }, label = { Text("Harga masuk (Rp/1 jt token, opsional)") }, singleLine = true)
                OutlinedTextField(outP, { outP = it.filter(Char::isDigit) }, label = { Text("Harga keluar (Rp/1 jt token, opsional)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(vision, { vision = it })
                    Text("Bisa membaca gambar")
                }
            }
        },
        confirmButton = { TextButton(enabled = id.isNotBlank(), onClick = { onSave(id, inP.toLongOrNull(), outP.toLongOrNull(), vision) }) { Text("Simpan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoSheet(container: AppContainer, vm: ChatViewModel, s: ChatUiState, onDismiss: () -> Unit) {
    val cv = s.conversation ?: return
    val rows by remember(cv.id) { vm.usageInConversation() }.collectAsState(initial = emptyList())
    var rename by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickFolder by remember { mutableStateOf(false) }
    var pickTags by remember { mutableStateOf(false) }
    var showSummary by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text(cv.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val folder = s.folders.firstOrNull { it.id == cv.folderId }?.name
                Text(
                    "${s.messages.size} pesan" + (if (cv.isPrivate) " · privat" else "") + (folder?.let { " · folder $it" } ?: ""),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (s.convTags.isNotEmpty()) Text(s.convTags.joinToString("  ") { "#${it.name}" }, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            }
            val totalCost = rows.mapNotNull { it.cost }.sum()
            val totalTok = rows.sumOf { it.input + it.output }
            val totalReq = rows.sumOf { it.requests }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBox("≈Biaya", Cost.format(totalCost), Modifier.weight(1f))
                StatBox("Token", Cost.formatTokens(totalTok), Modifier.weight(1f))
                StatBox("Request", totalReq.toString(), Modifier.weight(1f))
            }
            Text("PER MODEL DI CHAT INI", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column {
                    InfoRow("Model", "Req", "Masuk/Keluar", "≈Biaya", header = true)
                    rows.forEach { r ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        InfoRow(r.key + if (r.estimated > 0) " ~" else "", r.requests.toString(),
                            "${Cost.formatTokens(r.input)}/${Cost.formatTokens(r.output)}", Cost.format(r.cost))
                    }
                    if (rows.isEmpty()) Text("Belum ada pemakaian.", Modifier.padding(12.dp), fontSize = 13.sp)
                }
            }
            Text("Termasuk judul & ringkasan otomatis. Semua biaya perkiraan; angka pasti di Console penyedia. Tanda ~ = token diestimasi.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (cv.summary != null) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Ringkasan otomatis aktif", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Pesan lama diganti ringkasan agar hemat token.", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { showSummary = true }) { Text("Lihat") }
                            TextButton(onClick = { vm.clearSummary() }) { Text("Buat ulang nanti") }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { rename = true }, Modifier.weight(1f)) { Text("Ganti nama") }
                OutlinedButton(onClick = { prompt = true }, Modifier.weight(1f)) { Text("System prompt") }
            }
            if (!cv.isPrivate) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickFolder = true }, Modifier.weight(1f)) { Text("Folder") }
                OutlinedButton(onClick = { pickTags = true }, Modifier.weight(1f)) { Text("Tag") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.togglePin() }, Modifier.weight(1f)) { Text(if (cv.pinned) "Lepas sematan" else "Sematkan") }
                OutlinedButton(onClick = { vm.setPrivate(!cv.isPrivate); onDismiss() }, Modifier.weight(1f)) {
                    Text(if (cv.isPrivate) "Jadikan biasa" else "Jadikan privat")
                }
            }
            OutlinedButton(onClick = { confirmDelete = true }, Modifier.fillMaxWidth()) { Text("Hapus percakapan", color = MaterialTheme.colorScheme.error) }
        }
    }

    if (rename) TextDialog("Ganti nama", cv.title, onDismiss = { rename = false }) { vm.rename(it); rename = false }
    if (prompt) TextDialog("System prompt untuk chat ini", cv.systemPrompt ?: "", multiline = true, onDismiss = { prompt = false }) { vm.setSystemPrompt(it); prompt = false }
    if (pickFolder) FolderPickerDialog(container, cv.folderId, onDismiss = { pickFolder = false }) { vm.setFolder(it); pickFolder = false }
    if (pickTags) TagPickerDialog(container, cv.id, onDismiss = { pickTags = false })
    if (showSummary) AlertDialog(
        onDismissRequest = { showSummary = false },
        title = { Text("Ringkasan percakapan") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(cv.summary.orEmpty()) } },
        confirmButton = { TextButton(onClick = { showSummary = false }) { Text("Tutup") } }
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Hapus percakapan?") },
        text = { Text("Pesan dan lampiran dihapus. Catatan pemakaian tetap tersimpan.") },
        confirmButton = { TextButton(onClick = { vm.deleteConversation(); confirmDelete = false; onDismiss() }) { Text("Hapus") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Batal") } }
    )
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(10.dp)) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun InfoRow(a: String, b: String, c: String, d: String, header: Boolean = false) {
    val size = if (header) 11.5.sp else 13.sp
    val color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(a, Modifier.weight(1.6f), fontSize = size, color = color, fontFamily = if (header) null else FontFamily.Monospace, maxLines = 1)
        Text(b, Modifier.weight(0.5f), fontSize = size, color = color)
        Text(c, Modifier.weight(1.1f), fontSize = size, color = color)
        Text(d, Modifier.weight(0.8f), fontSize = size, color = color)
    }
}

@Composable
fun TextDialog(title: String, initial: String, multiline: Boolean = false, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                t, { t = it }, singleLine = !multiline, minLines = if (multiline) 4 else 1,
                maxLines = if (multiline) 12 else 1, modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = { onSave(t) }) { Text("Simpan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}
