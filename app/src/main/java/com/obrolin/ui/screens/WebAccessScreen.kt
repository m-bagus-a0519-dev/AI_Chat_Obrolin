package com.obrolin.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.obrolin.AppContainer
import com.obrolin.server.ServerAddress
import com.obrolin.server.WebServerService
import com.obrolin.ui.theme.Warn
import com.obrolin.ui.theme.WarnBg
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Akses Obrolin dari iPhone/perangkat lain lewat Wi-Fi/hotspot yang sama atau Tailscale. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebAccessScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val web = container.web
    val running by web.running.collectAsState()
    val error by web.error.collectAsState()
    val pin by web.access.pairingPin.collectAsState()
    val devices by web.access.devices.collectAsState()
    val privatePinSet by web.access.privatePinSet.collectAsState()
    var addresses by remember { mutableStateOf(emptyList<ServerAddress>()) }
    var autoStop by remember { mutableIntStateOf(web.access.autoStopMin) }
    var portText by remember { mutableStateOf(web.access.port.toString()) }
    var editPrivatePin by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")) }

    // Alamat bisa berubah (ganti Wi-Fi, Tailscale menyala): perbarui berkala.
    LaunchedEffect(running) {
        while (true) {
            addresses = web.access.addresses()
            delay(5_000)
        }
    }

    BackScaffold("Akses dari perangkat lain", onBack) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Aktifkan server", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(
                            if (running) "Aktif di port ${web.access.port}" else "Mati",
                            fontSize = 13.sp, color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = running, onCheckedChange = { on ->
                        if (on) WebServerService.start(context) else WebServerService.stop(context)
                    })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Android menjadi server; iPhone membuka Obrolin di Safari. API key tetap di HP ini. " +
                        "Selama aktif, HP memakai baterai lebih banyak.",
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (running) {
                SectionLabel("PIN pairing")
                CardBox {
                    Text(pin.chunked(3).joinToString(" "), fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("Masukkan di iPhone saat pertama kali membuka alamat di bawah. PIN berganti setelah dipakai.",
                        fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { web.access.regeneratePin() }) { Text("Ganti PIN") }
                }

                SectionLabel("Alamat")
                if (addresses.isEmpty()) CardBox {
                    Text("Belum ada jaringan. Sambungkan HP ke Wi-Fi, nyalakan hotspot, atau aktifkan Tailscale.", fontSize = 13.sp)
                }
                addresses.forEach { a -> AddressCard(a, web.access.port) }
                if (addresses.none { it.isTailscale }) {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            "Alamat Tailscale belum terlihat. Nyalakan app Tailscale di HP ini untuk akses dari jauh.",
                            fontSize = 12.5.sp, modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            SectionLabel("Perangkat terpasang")
            CardBox {
                if (devices.isEmpty()) Text("Belum ada.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                devices.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.Medium)
                            Text("Terakhir aktif ${fmt.format(Date(d.lastSeen))}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { web.access.revoke(d.id) }) { Text("Cabut", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            SectionLabel("Chat privat dari perangkat lain")
            CardBox {
                Text(
                    if (privatePinSet) "Aktif: chat privat bisa dibuka dari iPhone dengan PIN khusus (sesi 15 menit)."
                    else "Mati: chat privat tidak bisa dibuka dari perangkat lain.",
                    fontSize = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editPrivatePin = true }) { Text(if (privatePinSet) "Ganti PIN privat" else "Atur PIN privat") }
                    if (privatePinSet) TextButton(onClick = { web.access.setPrivatePin(null) }) { Text("Matikan") }
                }
            }

            SectionLabel("Server")
            CardBox {
                Text("Matikan otomatis bila tidak dipakai", fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                val opts = listOf(15 to "15 mnt", 30 to "30 mnt", 60 to "1 jam", 0 to "Tidak")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (v, label) ->
                        SegmentedButton(
                            selected = autoStop == v,
                            onClick = { autoStop = v; web.access.autoStopMin = v },
                            shape = SegmentedButtonDefaults.itemShape(i, opts.size)
                        ) { Text(label, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    portText,
                    { v ->
                        portText = v.filter(Char::isDigit).take(5)
                        portText.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { web.access.port = it }
                    },
                    label = { Text("Port (1024–65535, berlaku saat server dinyalakan ulang)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Surface(color = WarnBg, shape = RoundedCornerShape(12.dp)) {
                Text(
                    "Gunakan hanya di Wi-Fi rumah, hotspot HP ini, atau Tailscale. Server menolak alamat di luar jaringan lokal/Tailscale, " +
                        "dan setiap perangkat wajib pairing dengan PIN.",
                    fontSize = 12.5.sp, color = Color(0xFF5A2A05), modifier = Modifier.padding(12.dp)
                )
            }

            Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { showGuide = !showGuide }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Panduan Tailscale (akses dari jauh)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(if (showGuide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    if (showGuide) Text(
                        TAILSCALE_GUIDE, fontSize = 13.sp, lineHeight = 20.sp,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editPrivatePin) {
        var p1 by remember { mutableStateOf("") }
        var p2 by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editPrivatePin = false },
            title = { Text("PIN chat privat (perangkat lain)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(p1, { p1 = it.filter(Char::isDigit).take(8) }, label = { Text("PIN 4–8 angka") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    OutlinedTextField(p2, { p2 = it.filter(Char::isDigit).take(8) }, label = { Text("Ulangi PIN") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    Text("Berbeda dari PIN pairing. Dipakai setiap membuka chat privat dari iPhone.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(enabled = p1.length >= 4 && p1 == p2, onClick = { web.access.setPrivatePin(p1); editPrivatePin = false }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { editPrivatePin = false }) { Text("Batal") } }
        )
    }
}

@Composable
private fun AddressCard(a: ServerAddress, port: Int) {
    val url = "http://${a.host}:$port"
    val qr = remember(url) { qrBitmap(url, 480) }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(a.label, fontWeight = FontWeight.SemiBold)
                Text(url, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (a.isTailscale) "Bisa dari mana saja selama iPhone & HP ini sama-sama tersambung Tailscale."
                    else "iPhone harus di jaringan yang sama.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (qr != null) {
                Spacer(Modifier.width(8.dp))
                Image(
                    qr.asImageBitmap(), "QR $url",
                    Modifier.size(110.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(4.dp)
                )
            }
        }
    }
}

private fun qrBitmap(text: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

private val TAILSCALE_GUIDE = """
1. Buat akun Tailscale (gratis untuk pemakaian pribadi), misalnya login dengan Google.
2. Pasang app Tailscale di HP Android ini dan di iPhone, lalu login dengan akun yang SAMA.
3. Nyalakan Tailscale di kedua perangkat (di iPhone akan diminta izin VPN).
4. Di layar ini, nyalakan server. Alamat berlabel "Tailscale" (100.x.x.x) akan muncul.
5. Di iPhone, buka alamat Tailscale itu di Safari (scan QR atau ketik), masukkan PIN pairing.
6. Agar seperti app: di Safari ketuk Bagikan › Tambahkan ke Layar Utama.

Catatan:
• HP Android harus menyala dan online (sebaiknya dicas di rumah).
• Android hanya bisa satu VPN aktif; matikan VPN lain di HP ini.
• Di admin Tailscale, opsi MagicDNS membuat alamat bisa memakai nama HP, bukan angka.
• Jangan aktifkan fitur Funnel; Obrolin cukup diakses secara privat.
""".trimIndent()
