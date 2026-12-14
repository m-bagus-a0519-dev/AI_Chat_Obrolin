package com.obrolin.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obrolin.AppContainer
import com.obrolin.data.db.FolderEntity
import com.obrolin.data.db.TagEntity
import kotlinx.coroutines.launch

/** Pilih folder untuk satu percakapan (atau tanpa folder), bisa sekalian membuat folder baru. */
@Composable
fun FolderPickerDialog(
    container: AppContainer,
    current: String?,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit
) {
    val folders by remember { container.chats.observeFolders() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pindahkan ke folder") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                PickRow("Tanpa folder", current == null) { onPick(null) }
                folders.forEach { f -> PickRow(f.name, current == f.id) { onPick(f.id) } }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("Folder baru") }, modifier = Modifier.weight(1f))
                    TextButton(enabled = newName.isNotBlank(), onClick = {
                        scope.launch { val f = container.chats.createFolder(newName); onPick(f.id) }
                    }) { Text("Buat") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } }
    )
}

@Composable
private fun PickRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}

/** Atur tag satu percakapan (boleh lebih dari satu), bisa membuat tag baru. */
@Composable
fun TagPickerDialog(
    container: AppContainer,
    convId: String,
    onDismiss: () -> Unit
) {
    val tags by remember { container.chats.observeTags() }.collectAsState(initial = emptyList())
    val current by remember(convId) { container.chats.observeTagsFor(convId) }.collectAsState(initial = null)
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    val sel = selected ?: current?.map { it.id }?.toSet() ?: emptySet()
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Atur tag") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (tags.isEmpty()) Text("Belum ada tag. Buat di bawah.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                tags.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = if (t.id in sel) sel - t.id else sel + t.id },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = t.id in sel, onCheckedChange = { selected = if (it) sel + t.id else sel - t.id })
                        Text("#${t.name}")
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("Tag baru") }, modifier = Modifier.weight(1f))
                    TextButton(enabled = newName.isNotBlank(), onClick = {
                        scope.launch {
                            val t = container.chats.createTag(newName)
                            selected = sel + t.id
                            newName = ""
                        }
                    }) { Text("Buat") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { container.chats.setTags(convId, sel) }
                onDismiss()
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

/** Kelola (ganti nama / hapus) folder dan tag. */
@Composable
fun ManageFoldersTagsDialog(container: AppContainer, onDismiss: () -> Unit) {
    val folders by remember { container.chats.observeFolders() }.collectAsState(initial = emptyList())
    val tags by remember { container.chats.observeTags() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var renameFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var renameTag by remember { mutableStateOf<TagEntity?>(null) }
    var newFolder by remember { mutableStateOf("") }
    var newTag by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Folder & tag") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Folder", fontWeight = FontWeight.SemiBold)
                folders.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(f.name, Modifier.weight(1f))
                        IconButton(onClick = { renameFolder = f }) { Icon(Icons.Outlined.Edit, "Ganti nama") }
                        IconButton(onClick = { scope.launch { container.chats.deleteFolder(f.id) } }) { Icon(Icons.Outlined.Delete, "Hapus folder") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newFolder, { newFolder = it }, singleLine = true, label = { Text("Folder baru") }, modifier = Modifier.weight(1f))
                    TextButton(enabled = newFolder.isNotBlank(), onClick = { scope.launch { container.chats.createFolder(newFolder); newFolder = "" } }) { Text("Buat") }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Tag", fontWeight = FontWeight.SemiBold)
                tags.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("#${t.name}", Modifier.weight(1f))
                        IconButton(onClick = { renameTag = t }) { Icon(Icons.Outlined.Edit, "Ganti nama") }
                        IconButton(onClick = { scope.launch { container.chats.deleteTag(t.id) } }) { Icon(Icons.Outlined.Delete, "Hapus tag") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newTag, { newTag = it }, singleLine = true, label = { Text("Tag baru") }, modifier = Modifier.weight(1f))
                    TextButton(enabled = newTag.isNotBlank(), onClick = { scope.launch { container.chats.createTag(newTag); newTag = "" } }) { Text("Buat") }
                }
                Text("Menghapus folder tidak menghapus chat di dalamnya.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai") } }
    )

    renameFolder?.let { f ->
        TextDialog("Ganti nama folder", f.name, onDismiss = { renameFolder = null }) { v ->
            scope.launch { container.chats.renameFolder(f, v) }; renameFolder = null
        }
    }
    renameTag?.let { t ->
        TextDialog("Ganti nama tag", t.name, onDismiss = { renameTag = null }) { v ->
            scope.launch { container.chats.renameTag(t, v) }; renameTag = null
        }
    }
}
