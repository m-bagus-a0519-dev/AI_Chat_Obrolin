package com.obrolin.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obrolin.AppContainer
import com.obrolin.data.db.UsageRow
import com.obrolin.domain.Cost
import com.obrolin.ui.MainActivity
import com.obrolin.ui.theme.Warn
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------- Pemakaian ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageScreen(container: AppContainer, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    var period by remember { mutableIntStateOf(2) }
    var tab by remember { mutableIntStateOf(0) }
    val since = remember(period) { periodStart(period) }
    val byModel by remember(since) { container.chats.usageByModel(since) }.collectAsState(initial = emptyList())
    val byConv by remember(since) { container.chats.usageByConversation(since) }.collectAsState(initial = emptyList())
    val settings by container.settings.state.collectAsState()
    val providers by container.providers.all.collectAsState(initial = emptyList())
    val names = providers.associate { it.id to it.name }

    val totalCost = byModel.mapNotNull { it.cost }.sum()
    val totalIn = byModel.sumOf { it.input }
    val totalOut = byModel.sumOf { it.output }
    val totalReq = byModel.sumOf { it.requests }

    BackScaffold("Pemakaian", onBack) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                val labels = listOf("Hari ini", "7 hari", "Bulan ini", "Semua")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    labels.forEachIndexed { i, l ->
                        SegmentedButton(selected = period == i, onClick = { period = i },
                            shape = SegmentedButtonDefaults.itemShape(i, labels.size)) { Text(l, fontSize = 12.sp) }
                    }
                }
            }
            item {
                CardBox {
                    Text("Perkiraan biaya", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("≈${Cost.format(totalCost)}", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("$totalReq request · ${Cost.formatTokens(totalIn)} masuk · ${Cost.formatTokens(totalOut)} keluar",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (period == 2 && settings.monthlyLimit > 0) {
                        Spacer(Modifier.height(10.dp))
                        val ratio = (totalCost.toFloat() / settings.monthlyLimit).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (ratio > 0.8f) Warn else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                        Text("${(ratio * 100).toInt()}% dari batas ${Cost.format(settings.monthlyLimit)}", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Per model") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Per percakapan") })
                }
            }
            val rows = if (tab == 0) byModel else byConv
            val max = rows.maxOfOrNull { it.cost ?: 0L }?.coerceAtLeast(1L) ?: 1L
            if (rows.isEmpty()) item {
                Text("Belum ada pemakaian di periode ini.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(rows, key = { (if (tab == 0) "m_" + (it.label ?: "") + "_" else "c_") + it.key }) { r ->
                UsageRowItem(
                    r = r,
                    title = if (tab == 0) r.key else (r.label ?: "Percakapan"),
                    subtitle = if (tab == 0) names[r.label] ?: r.label else null,
                    share = (r.cost ?: 0L).toFloat() / max,
                    mono = tab == 0,
                    onClick = if (tab == 1 && r.label != "Chat privat") ({ onOpenChat(r.key) }) else null
                )
            }
            item {
                Text("Semua angka adalah perkiraan dari token yang dilaporkan penyedia. Tanda ~ berarti sebagian token diestimasi di HP. Angka resmi ada di Console penyedia.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun UsageRowItem(r: UsageRow, title: String, subtitle: String?, share: Float, mono: Boolean, onClick: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontFamily = if (mono) FontFamily.Monospace else null, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text((if (r.estimated > 0) "~" else "≈") + Cost.format(r.cost), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        LinearProgressIndicator(progress = { share.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        Text("${r.requests} request · ${Cost.formatTokens(r.input)} masuk · ${Cost.formatTokens(r.output)} keluar" +
            if (r.estimated > 0) " · ${r.estimated} estimasi" else "",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun periodStart(p: Int): Long {
    val c = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    return when (p) {
        0 -> c.timeInMillis
        1 -> c.timeInMillis - 6 * 86_400_000L
        2 -> c.apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        else -> 0L
    }
}

// ---------------- Tersimpan ----------------

@Composable
fun SavedScreen(container: AppContainer, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val items by remember { container.chats.observeBookmarked() }.collectAsState(initial = emptyList())
    val convs by remember { container.chats.observeNormal("") }.collectAsState(initial = emptyList())
    val titles = convs.associate { it.id to it.title }
    val fmt = remember { SimpleDateFormat("d MMM", Locale("id", "ID")) }

    BackScaffold("Tersimpan", onBack) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Text("${items.size} jawaban tersimpan", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (items.isEmpty()) item {
                Text("Tekan ikon bintang di bawah jawaban untuk menyimpannya di sini.", Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(items, key = { it.id }) { m ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().clickable { onOpenChat(m.conversationId) }
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Star, null, Modifier.size(15.dp), tint = Warn)
                            Spacer(Modifier.width(6.dp))
                            Text(titles[m.conversationId] ?: "Percakapan", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmt.format(Date(m.createdAt)), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(m.content, maxLines = 4, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 20.sp)
                        Text(m.modelId ?: "", fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ---------------- Chat privat ----------------

@Composable
fun PrivateScreen(
    container: AppContainer,
    activity: MainActivity,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onNewPrivate: () -> Unit
) {
    var unlocked by remember { mutableStateOf(container.vault.isOpen) }
    var note by remember { mutableStateOf<String?>(null) }

    BackScaffold("Chat privat", onBack, actions = {
        if (unlocked) TextButton(onClick = { container.vault.close(); unlocked = false }) { Text("Kunci") }
    }) { pad ->
        if (!unlocked) {
            Column(
                Modifier.padding(pad).fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(16.dp))
                Text("Chat privat terkunci", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Tidak tampil di riwayat dan isinya dienkripsi di HP. Setelah dibuka, chat bisa langsung dilanjutkan.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                note?.let { Spacer(Modifier.height(8.dp)); Text(it, color = Warn, fontSize = 13.sp, textAlign = TextAlign.Center) }
                Spacer(Modifier.height(20.dp))
                Button(onClick = {
                    activity.authenticate(
                        "Buka Chat privat",
                        onOk = { container.vault.open(); unlocked = true },
                        onNoLock = {
                            container.vault.open(); unlocked = true
                            note = "Perangkat belum memakai kunci layar, jadi Chat privat tidak dilindungi sidik jari/PIN."
                        },
                        onFail = { note = it }
                    )
                }) { Text("Buka dengan sidik jari / PIN") }
            }
        } else {
            val list by remember { container.chats.observePrivate() }.collectAsState(initial = emptyList())
            LazyColumn(
                Modifier.padding(pad).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    note?.let { Text(it, color = Warn, fontSize = 12.5.sp, modifier = Modifier.padding(bottom = 8.dp)) }
                    OutlinedButton(onClick = onNewPrivate, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("Chat privat baru")
                    }
                }
                if (list.isEmpty()) item {
                    Text("Belum ada chat privat. Kamu juga bisa memindahkan chat biasa lewat tekan lama di riwayat.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpenChat(c.id) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.5.sp)
                    }
                }
                item {
                    Text("Privat melindungi isi chat di HP ini. Pesan tetap dikirim ke penyedia untuk diproses.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}
