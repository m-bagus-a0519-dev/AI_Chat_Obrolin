package com.obrolin.ui.screens

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import com.obrolin.engine.BackupManager
import com.obrolin.ui.chat.ManageFoldersTagsDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obrolin.AppContainer
import com.obrolin.data.db.ProviderEntity
import com.obrolin.data.repo.NUSAGATE_ID
import com.obrolin.ui.Routes
import com.obrolin.ui.chat.TextDialog
import com.obrolin.ui.theme.Danger
import kotlinx.coroutines.launch

// ---------------- Pengaturan ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit, onNavigate: (String) -> Unit) {
    val settings by container.settings.state.collectAsState()
    val active by container.providers.active.collectAsState(initial = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editPrompt by remember { mutableStateOf(false) }
    var monthText by remember(settings.monthlyLimit) { mutableStateOf(if (settings.monthlyLimit > 0) settings.monthlyLimit.toString() else "") }
    var dayText by remember(settings.dailyLimit) { mutableStateOf(if (settings.dailyLimit > 0) settings.dailyLimit.toString() else "") }
    var manageFolders by remember { mutableStateOf(false) }
    var exportDialog by remember { mutableStateOf(false) }
    var exportPrivate by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var askImportPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) info = "Izin notifikasi ditolak. Aktifkan di Pengaturan Android › Aplikasi › Obrolin › Notifikasi."
    }
    fun ensureNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !container.notifier.canPost()) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                info = try {
                    val r = container.backup.export(uri, exportPrivate, exportPassword.ifBlank { null })
                    "Backup tersimpan: ${r.conversations} percakapan, ${r.messages} pesan" +
                        (if (exportPassword.isNotBlank()) " (bersandi)." else ".") + " API key tidak ikut."
                } catch (e: Exception) {
                    "Backup gagal: ${e.message}"
                }
                exportPassword = ""
                busy = false
            }
        }
    }

    fun runImport(uri: Uri, password: String?) {
        busy = true
        scope.launch {
            info = try {
                val r = container.backup.import(uri, password)
                "Impor selesai: ${r.conversations} percakapan baru, ${r.messages} pesan baru. Data yang sudah ada tidak ditimpa."
            } catch (e: BackupManager.NeedPassword) {
                askImportPassword = true
                null
            } catch (e: Exception) {
                "Impor gagal: ${e.message}"
            }
            busy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importUri = uri
            scope.launch {
                if (container.backup.isEncrypted(uri)) { importPassword = ""; askImportPassword = true }
                else runImport(uri, null)
            }
        }
    }

    BackScaffold("Pengaturan", onBack) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            info?.let {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(it, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { info = null }) { Text("OK") }
                    }
                }
            }

            SectionLabel("Penyedia aktif")
            CardBox {
                val p = active
                Text(p?.name ?: "-", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(p?.baseUrl ?: "", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                val hasKey = p?.let { container.providers.keyFor(it) != null } ?: false
                Text(
                    if (hasKey) "API key tersimpan (${if (p?.keyStorage == "plain") "Mudah" else "Aman"})" else "API key belum diisi",
                    fontSize = 13.sp, color = if (hasKey) MaterialTheme.colorScheme.primary else Danger
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { p?.let { onNavigate(Routes.providerEdit(it.id)) } }) { Text("Atur API key") }
                    OutlinedButton(onClick = { onNavigate(Routes.PROVIDERS) }) { Text("Kelola penyedia") }
                }
            }

            SectionLabel("Akses dari iPhone / perangkat lain")
            CardBox {
                val webRunning by container.web.running.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (webRunning) "Server aktif" else "Server mati", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Buka Obrolin dari Safari iPhone lewat Wi-Fi/hotspot yang sama atau Tailscale.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onNavigate(Routes.WEB) }) { Text("Atur") }
                }
            }

            SectionLabel("Tampilan")
            CardBox {
                Text("Tema", fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                val opts = listOf("system" to "Ikuti sistem", "light" to "Terang", "dark" to "Gelap")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (v, label) ->
                        SegmentedButton(
                            selected = settings.theme == v,
                            onClick = { container.settings.update { it.copy(theme = v) } },
                            shape = SegmentedButtonDefaults.itemShape(i, opts.size)
                        ) { Text(label, fontSize = 12.sp) }
                    }
                }
            }

            SectionLabel("Chat")
            CardBox {
                Text("Anggaran konteks", fontSize = 14.sp)
                Text("Pesan lama di luar anggaran tidak dikirim, agar biaya input tidak membengkak.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                val opts = listOf(8_000 to "8K", 16_000 to "16K", 32_000 to "32K", 0 to "Maks")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (v, label) ->
                        SegmentedButton(
                            selected = settings.contextBudget == v,
                            onClick = { container.settings.update { it.copy(contextBudget = v) } },
                            shape = SegmentedButtonDefaults.itemShape(i, opts.size)
                        ) { Text(label) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow("Ringkasan otomatis", "Pesan lama yang tidak muat diringkas sekali, agar AI tetap ingat tanpa membayar seluruh riwayat.", settings.autoSummary) { v ->
                    container.settings.update { it.copy(autoSummary = v) }
                }
                SwitchRow("Judul otomatis", "Setelah jawaban pertama, AI memberi judul singkat (biaya sangat kecil).", settings.autoTitle) { v ->
                    container.settings.update { it.copy(autoTitle = v) }
                }
                Row(Modifier.fillMaxWidth().clickable { editPrompt = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("System prompt global", fontSize = 14.sp)
                        Text(settings.systemPrompt.ifBlank { "Belum diatur" }, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                    Text("Ubah", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth().clickable { manageFolders = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Folder & tag", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("Kelola", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                }
            }

            SectionLabel("Agen & alat")
            CardBox {
                val sandboxOk = remember { container.sandbox.supported }
                SwitchRow(
                    "Jalankan kode untuk menghitung",
                    if (sandboxOk) "Model boleh menjalankan JavaScript di sandbox terisolasi (tanpa internet & tanpa akses data app) agar hitungan tepat. Hanya untuk model yang mendukung function calling."
                    else "Tidak didukung di HP ini. Perbarui \"Android System WebView\" di Play Store lalu buka ulang app.",
                    settings.agentRunCode && sandboxOk
                ) { v -> if (sandboxOk) container.settings.update { it.copy(agentRunCode = v) } }
                Spacer(Modifier.height(6.dp))
                Text("Maksimal langkah per jawaban", fontSize = 14.sp)
                Text("Satu langkah = satu permintaan ke model. Lebih banyak langkah = bisa mengerjakan tugas lebih panjang, tapi lebih mahal.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                val stepOpts = listOf(3, 5, 8)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    stepOpts.forEachIndexed { i, v ->
                        SegmentedButton(
                            selected = settings.agentMaxSteps == v,
                            onClick = { container.settings.update { it.copy(agentMaxSteps = v) } },
                            shape = SegmentedButtonDefaults.itemShape(i, stepOpts.size)
                        ) { Text("$v") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Batas biaya per jawaban agen", fontSize = 14.sp)
                Text("Bila tercapai, model diminta langsung menjawab tanpa menjalankan kode lagi.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                val capOpts = listOf(200L to "Rp200", 500L to "Rp500", 2_000L to "Rp2.000", 0L to "Bebas")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    capOpts.forEachIndexed { i, (v, label) ->
                        SegmentedButton(
                            selected = settings.agentCostCap == v,
                            onClick = { container.settings.update { it.copy(agentCostCap = v) } },
                            shape = SegmentedButtonDefaults.itemShape(i, capOpts.size)
                        ) { Text(label, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    "Panduan grafik, diagram & HTML",
                    "Beri tahu model cara membuat grafik (Chart.js), diagram/flowchart (Mermaid), dan halaman HTML yang bisa dipratinjau. Menambah ±250 token per pesan.",
                    settings.formatGuide
                ) { v -> container.settings.update { it.copy(formatGuide = v) } }
                TextButton(onClick = { container.engine.resetNoTools() }) { Text("Coba lagi alat di semua model") }
                Text("Model yang pernah menolak alat diingat dan tidak dikirimi alat. Tombol di atas menghapus ingatan itu.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionLabel("Biaya")
            CardBox {
                OutlinedTextField(
                    value = dayText,
                    onValueChange = { v ->
                        dayText = v.filter(Char::isDigit)
                        container.settings.update { it.copy(dailyLimit = dayText.toLongOrNull() ?: 0) }
                    },
                    label = { Text("Batas harian (Rp, kosong = tanpa batas)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = monthText,
                    onValueChange = { v ->
                        monthText = v.filter(Char::isDigit)
                        container.settings.update { it.copy(monthlyLimit = monthText.toLongOrNull() ?: 0) }
                    },
                    label = { Text("Batas bulanan (Rp, kosong = tanpa batas)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text("Saat batas tercapai, app meminta konfirmasi sebelum mengirim. Biaya di app adalah perkiraan; saldo asli ada di Console penyedia.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionLabel("Notifikasi")
            CardBox {
                SwitchRow("Jawaban selesai", "Saat app ditinggal, beri tahu ketika jawaban selesai ditulis.", settings.notifyOnFinish) { v ->
                    if (v) ensureNotifPermission()
                    container.settings.update { it.copy(notifyOnFinish = v) }
                }
                SwitchRow("Saldo habis", "Beri tahu saat penyedia menolak karena saldo habis (402).", settings.notifyBalance) { v ->
                    if (v) ensureNotifPermission()
                    container.settings.update { it.copy(notifyBalance = v) }
                }
                if (!container.notifier.canPost()) {
                    TextButton(onClick = { ensureNotifPermission() }) { Text("Izinkan notifikasi") }
                }
            }

            SectionLabel("Chat privat")
            CardBox {
                Text("Kunci otomatis setelah app di latar belakang", fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                val opts = listOf(1 to "1 mnt", 5 to "5 mnt", 15 to "15 mnt")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (v, label) ->
                        SegmentedButton(
                            selected = settings.privateTimeoutMin == v,
                            onClick = { container.settings.update { it.copy(privateTimeoutMin = v) } },
                            shape = SegmentedButtonDefaults.itemShape(i, opts.size)
                        ) { Text(label) }
                    }
                }
            }

            SectionLabel("Backup")
            CardBox {
                Text("Semua data hanya ada di HP ini. Simpan backup agar chat tidak hilang saat ganti HP atau app terhapus.",
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(enabled = !busy, onClick = { exportDialog = true }) { Text("Ekspor backup") }
                    OutlinedButton(enabled = !busy, onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Impor") }
                    if (busy) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                }
                Spacer(Modifier.height(6.dp))
                Text("API key tidak pernah ikut. File gambar lampiran tidak ikut (teks hasil ekstraksi ikut).",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editPrompt) TextDialog("System prompt global", settings.systemPrompt, multiline = true, onDismiss = { editPrompt = false }) { v ->
        container.settings.update { it.copy(systemPrompt = v.trim()) }
        editPrompt = false
    }
    if (manageFolders) ManageFoldersTagsDialog(container, onDismiss = { manageFolders = false })

    if (exportDialog) AlertDialog(
        onDismissRequest = { exportDialog = false },
        title = { Text("Ekspor backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    exportPassword, { exportPassword = it }, singleLine = true,
                    label = { Text("Sandi file (opsional)") },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = exportPrivate, onCheckedChange = { exportPrivate = it })
                    Text("Sertakan chat privat (wajib pakai sandi)", fontSize = 13.sp)
                }
                Text("Tanpa sandi, siapa pun yang memegang file bisa membaca isi chat.", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !exportPrivate || exportPassword.isNotBlank(),
                onClick = {
                    exportDialog = false
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                    exportLauncher.launch("obrolin-backup-$stamp.json")
                }
            ) { Text("Pilih lokasi") }
        },
        dismissButton = { TextButton(onClick = { exportDialog = false }) { Text("Batal") } }
    )

    if (askImportPassword) AlertDialog(
        onDismissRequest = { askImportPassword = false },
        title = { Text("File bersandi") },
        text = {
            OutlinedTextField(
                importPassword, { importPassword = it }, singleLine = true, label = { Text("Sandi") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(enabled = importPassword.isNotBlank(), onClick = {
                askImportPassword = false
                importUri?.let { runImport(it, importPassword) }
            }) { Text("Impor") }
        },
        dismissButton = { TextButton(onClick = { askImportPassword = false }) { Text("Batal") } }
    )
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ---------------- Daftar penyedia ----------------

@Composable
fun ProvidersScreen(container: AppContainer, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val list by container.providers.all.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<ProviderEntity?>(null) }

    BackScaffold(
        "Penyedia", onBack,
        floating = {
            ExtendedFloatingActionButton(onClick = { onEdit("new") }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Tambah penyedia") })
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Hanya satu penyedia aktif. Pemilih model hanya menampilkan model dari penyedia aktif, jadi model bernama sama di penyedia lain tidak tercampur.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            list.forEach { p ->
                val hasKey = container.providers.keyFor(p) != null
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (p.isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(if (p.isActive) 2.dp else 1.dp, if (p.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = p.isActive, onClick = { if (!p.isActive) confirm = p })
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                if (p.builtIn) { Spacer(Modifier.width(6.dp)); Text("Bawaan", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }
                            }
                            Text(p.baseUrl, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Text(if (hasKey) "Key tersimpan · ${if (p.keyStorage == "plain") "Mudah" else "Aman"}" else "Belum ada API key",
                                fontSize = 12.sp, color = if (hasKey) MaterialTheme.colorScheme.onSurfaceVariant else Danger)
                        }
                        TextButton(onClick = { onEdit(p.id) }) { Text("Atur") }
                    }
                }
            }
            Spacer(Modifier.height(80.dp))
        }
    }

    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Aktifkan ${p.name}?") },
            text = { Text("Daftar model diganti ke milik ${p.name}. Jawaban yang sedang ditulis tetap diselesaikan, dan chat lama tetap bisa dibaca.") },
            confirmButton = { TextButton(onClick = { scope.launch { container.providers.activate(p.id) }; confirm = null }) { Text("Aktifkan") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}

// ---------------- Tambah / ubah penyedia ----------------

@Composable
fun ProviderEditScreen(container: AppContainer, id: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val isNew = id == "new"
    val newId = remember { container.providers.newId() }
    var loaded by remember { mutableStateOf<ProviderEntity?>(null) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf("secure") }
    var hasStoredKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (!isNew) container.providers.get(id)?.let { p ->
            loaded = p; name = p.name; url = p.baseUrl; storage = p.keyStorage
            hasStoredKey = container.providers.keyFor(p) != null
        }
    }

    fun current(): ProviderEntity = (loaded ?: ProviderEntity(id = newId, name = "", baseUrl = "")).copy(
        name = name.trim().ifBlank { "Penyedia" },
        baseUrl = url.trim().trimEnd('/'),
        keyStorage = storage
    )

    BackScaffold(if (isNew) "Tambah penyedia" else (loaded?.name ?: "Penyedia"), onBack) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Nama") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                enabled = loaded?.builtIn != true)
            OutlinedTextField(url, { url = it }, label = { Text("Base URL (mis. https://host/v1)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Text("Format API: OpenAI-compatible (/chat/completions + SSE).", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                key, { key = it },
                label = { Text(if (hasStoredKey) "API key baru (kosongkan = tetap)" else "API key") },
                placeholder = { if (hasStoredKey) Text("••••••••  tersimpan") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showKey) "Sembunyikan" else "Tampilkan")
                    }
                }
            )
            Text("Cara menyimpan key", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            StorageOption("Mudah", "Disimpan biasa di data app. Cukup untuk saldo kecil di HP pribadi.", storage == "plain") { storage = "plain" }
            StorageOption("Aman", "Dienkripsi dengan Android Keystore. Tidak ada langkah tambahan bagimu.", storage == "secure") { storage = "secure" }

            result?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(enabled = !busy && url.isNotBlank(), onClick = {
                    val p = current()
                    val k = key.ifBlank { loaded?.let { container.providers.keyFor(it) } ?: "" }
                    if (k.isBlank()) { result = "Isi API key dulu."; return@OutlinedButton }
                    busy = true
                    scope.launch {
                        result = try {
                            if (isNew) container.providers.save(p, k, null)
                            "Terhubung · ${container.models.refresh(p, k)} model ditemukan"
                        } catch (e: Exception) {
                            "Gagal: ${e.message}. Jika penyedia tidak punya /models, tambahkan model manual di pemilih model."
                        }
                        busy = false
                    }
                }) { Text("Tes koneksi") }
                if (busy) CircularProgressIndicator(Modifier.padding(start = 4.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
            }

            Button(
                enabled = url.isNotBlank() && (name.isNotBlank() || loaded?.builtIn == true),
                onClick = {
                    scope.launch {
                        container.providers.save(current(), key.ifBlank { null }, loaded?.keyStorage)
                        onBack()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Simpan") }

            if (hasStoredKey) OutlinedButton(onClick = {
                loaded?.let { container.providers.clearKey(it) }
                hasStoredKey = false
                result = "API key dihapus dari perangkat."
            }, modifier = Modifier.fillMaxWidth()) { Text("Hapus API key", color = Danger) }

            if (loaded != null && loaded?.builtIn != true) OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Hapus penyedia", color = Danger)
            }
            if (loaded?.id == NUSAGATE_ID) Text(
                "Key NusaGate dibuat di Console › API keys dan hanya tampil sekali. Jika key bocor, cabut di Console lalu tempel key baru di sini.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Hapus penyedia?") },
        text = { Text("Key dan daftar modelnya dihapus. Chat lama tetap ada.") },
        confirmButton = { TextButton(onClick = {
            scope.launch { loaded?.let { container.providers.delete(it) }; onBack() }
            confirmDelete = false
        }) { Text("Hapus") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Batal") } }
    )
}

@Composable
private fun StorageOption(title: String, desc: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.padding(top = 10.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(desc, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
