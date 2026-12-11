package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.StudioProject
import com.example.ui.components.ApkActionHelper
import com.example.ui.components.CreateProjectDialog
import com.example.ui.components.ProjectIconPreview
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    projects: List<StudioProject>,
    activeProjectId: String?,
    onOpenProject: (StudioProject) -> Unit,
    onCreateEmpty: (String) -> Unit,
    onRenameProject: (StudioProject, String) -> Unit,
    onDuplicateProject: (StudioProject) -> Unit,
    onDeleteProject: (StudioProject) -> Unit,
    onExportZip: (StudioProject, Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<StudioProject?>(null) }
    var deleteTarget by remember { mutableStateOf<StudioProject?>(null) }
    var pendingExportProject by remember { mutableStateOf<StudioProject?>(null) }

    val zipExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val p = pendingExportProject
        pendingExportProject = null
        if (uri != null && p != null) {
            onExportZip(p, uri)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Moje projekty (${projects.size})", style = MaterialTheme.typography.titleLarge)
                Button(
                    onClick = { showCreate = true },
                    modifier = Modifier.testTag("projects_create_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nový")
                }
            }
        }

        items(projects, key = { it.id }) { proj ->
            val isSelected = proj.id == activeProjectId
            Card(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ProjectIconPreview(
                            preset = proj.config.iconPreset,
                            accentHex = proj.config.iconAccentHex,
                            customBase64Png = proj.config.customIconBase64Png,
                            size = 48.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = proj.name + if (isSelected) " (aktivní)" else "",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = proj.config.packageName,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Upraveno: ${ApkActionHelper.formatDate(proj.updatedAtEpochMs)} · v${proj.config.versionName} (${proj.config.versionCode})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onOpenProject(proj) },
                            modifier = Modifier.testTag("open_project_${proj.id}")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Otevřít")
                        }
                        OutlinedButton(onClick = { onDuplicateProject(proj) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Duplikovat")
                        }
                        OutlinedButton(onClick = { renameTarget = proj }) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Přejmenovat")
                        }
                        OutlinedButton(onClick = {
                            pendingExportProject = proj
                            zipExportLauncher.launch("${proj.name.replace(' ', '_')}.zip")
                        }) {
                            Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export ZIP")
                        }
                        OutlinedButton(
                            onClick = { deleteTarget = proj },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Smazat")
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateProjectDialog(
            title = "Nový projekt",
            initialName = "HTML Aplikace",
            onDismiss = { showCreate = false },
            onConfirm = { name, _ ->
                showCreate = false
                onCreateEmpty(name)
            }
        )
    }

    renameTarget?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Přejmenovat projekt") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Název projektu") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameProject(target, newName)
                    renameTarget = null
                }) { Text("Uložit") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Zrušit") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Smazat projekt?") },
            text = { Text("Opravdu chcete nenávratně smazat projekt '${target.name}' včetně jeho webových souborů?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteProject(target)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Smazat") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Zrušit") }
            }
        )
    }
}
