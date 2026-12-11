package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.builder.TemplatePreflight
import com.example.model.ProjectSourceMode
import com.example.model.StudioProject
import com.example.ui.components.ApkActionHelper
import com.example.ui.components.CreateProjectDialog
import com.example.ui.components.ProjectIconPreview
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusVerifiedGreen
import com.example.ui.theme.StatusWarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    preflight: TemplatePreflight.PreflightResult?,
    projects: List<StudioProject>,
    onImportUniversalTemplate: (Uri) -> Unit,
    onCreateEmpty: (String) -> Unit,
    onCreateUrl: (String, String) -> Unit,
    onCreateClipboard: (String, String) -> Unit,
    onImportHtml: (Uri, String) -> Unit,
    onImportZip: (Uri, String) -> Unit,
    onOpenProject: (StudioProject) -> Unit,
    onNavigateAllProjects: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showNewEmpty by remember { mutableStateOf(false) }
    var showNewUrl by remember { mutableStateOf(false) }
    var showNewClipboard by remember { mutableStateOf(false) }
    var clipboardPrefill by remember { mutableStateOf("") }

    val htmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportHtml(uri, "Import HTML")
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri, "Import ZIP")
    }
    val templatePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportUniversalTemplate(uri)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Offline APK Builder readiness card
                TemplateStatusCard(
                    preflight = preflight,
                    onImportTemplateClick = {
                        templatePicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    }
                )

                // Quick creation actions
                Text(
                    "Rychlé vytvoření projektu",
                    style = MaterialTheme.typography.titleMedium
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showNewEmpty = true },
                        modifier = Modifier.testTag("home_new_empty_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Nový projekt")
                    }
                    FilledTonalButton(
                        onClick = { htmlPicker.launch(arrayOf("text/html", "text/plain", "*/*")) },
                        modifier = Modifier.testTag("home_import_html_button")
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import HTML")
                    }
                    FilledTonalButton(
                        onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                        modifier = Modifier.testTag("home_import_zip_button")
                    ) {
                        Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import ZIP")
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboardPrefill = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                            showNewClipboard = true
                        },
                        modifier = Modifier.testTag("home_paste_clipboard_button")
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ze schránky")
                    }
                    OutlinedButton(
                        onClick = { showNewUrl = true },
                        modifier = Modifier.testTag("home_new_url_button")
                    ) {
                        Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("URL obal")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Projekty a ukázky", style = MaterialTheme.typography.titleMedium)
                    TextButtonOrLink(label = "Všechny (${projects.size})", onClick = onNavigateAllProjects)
                }
            }
        }

        items(projects.take(6), key = { it.id }) { proj ->
            HomeProjectCard(
                project = proj,
                onClick = { onOpenProject(proj) },
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)
            )
        }
    }

    if (showNewEmpty) {
        CreateProjectDialog(
            title = "Nový HTML projekt",
            initialName = "Moje Aplikace",
            onDismiss = { showNewEmpty = false },
            onConfirm = { name, _ ->
                showNewEmpty = false
                onCreateEmpty(name)
            }
        )
    }

    if (showNewUrl) {
        CreateProjectDialog(
            title = "Vzdálený web (URL obal bez Bridge)",
            initialName = "Web Aplikace",
            showUrlField = true,
            onDismiss = { showNewUrl = false },
            onConfirm = { name, url ->
                showNewUrl = false
                onCreateUrl(name, url)
            }
        )
    }

    if (showNewClipboard) {
        CreateProjectDialog(
            title = "Vložit HTML kód ze schránky",
            initialName = "HTML ze schránky",
            showHtmlField = true,
            onDismiss = { showNewClipboard = false },
            onConfirm = { name, html ->
                showNewClipboard = false
                val effective = html.ifBlank { clipboardPrefill }
                onCreateClipboard(name, effective.ifBlank { "<!doctype html><html><body><h1>Prázdný dokument</h1></body></html>" })
            }
        )
    }
}

@Composable
private fun TemplateStatusCard(
    preflight: TemplatePreflight.PreflightResult?,
    onImportTemplateClick: () -> Unit
) {
    val ready = preflight?.isReady == true
    val isSplit = preflight?.isSplitInstall == true
    val accent = when {
        ready -> StatusVerifiedGreen
        isSplit -> StatusWarningAmber
        else -> StatusErrorRed
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = accent
                    )
                    Text("Offline APK Builder", style = MaterialTheme.typography.titleMedium)
                }
                StatusPill(
                    text = if (ready) "PŘIPRAVENO" else if (isSplit) "SPLIT APK" else "NUTNÁ AKCE",
                    containerColor = accent.copy(alpha = 0.16f),
                    contentColor = accent
                )
            }
            if (preflight != null) {
                Text(
                    text = "${preflight.templateSourceLabel} · ${ApkActionHelper.formatBytes(preflight.templateSizeBytes)} · Bridge ${preflight.bridgeVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (preflight.issues.isNotEmpty()) {
                    preflight.issues.forEach { issue ->
                        Text(
                            text = "• $issue",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (!ready || isSplit) {
                OutlinedButton(
                    onClick = onImportTemplateClick,
                    modifier = Modifier.testTag("home_import_universal_template_button")
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Importovat univerzální šablonu (.apk)")
                }
            }
        }
    }
}

@Composable
private fun HomeProjectCard(
    project: StudioProject,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag("project_card_${project.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProjectIconPreview(
                preset = project.config.iconPreset,
                accentHex = project.config.iconAccentHex,
                customBase64Png = project.config.customIconBase64Png,
                size = 50.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        project.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (project.isSample) {
                        StatusPill(
                            text = "UKÁZKA",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Text(
                    project.config.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val modeLabel = if (project.config.sourceMode == ProjectSourceMode.REMOTE_URL) {
                    "URL režim · bez Bridge"
                } else if (project.config.bridgeEnabled) {
                    "Lokální HTML · ${project.config.enabledModules.size} Bridge modulů"
                } else {
                    "Lokální HTML · bez Bridge"
                }
                Text(
                    modeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                imageVector = Icons.Rounded.Code,
                contentDescription = "Otevřít projekt",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TextButtonOrLink(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.testTag("home_all_projects_button")
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}
