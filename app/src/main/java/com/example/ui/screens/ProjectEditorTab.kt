package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ProjectSourceMode
import com.example.model.StudioProject
import com.example.ui.EditorUiState
import com.example.ui.components.ApkActionHelper
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusVerifiedGreen
import com.example.ui.theme.StatusWarningAmber

@Composable
fun ProjectEditorTab(
    project: StudioProject,
    editorState: EditorUiState,
    editorFontSizeSp: Int,
    onSelectFile: (String) -> Unit,
    onChangeContent: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSaveNow: () -> Unit,
    onReplace: (find: String, replace: String, all: Boolean) -> Unit,
    onCreateFile: (String) -> Unit,
    onRenameFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onImportAsset: (Uri, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showSearch by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var renameFilePath by remember { mutableStateOf<String?>(null) }
    var deleteFilePath by remember { mutableStateOf<String?>(null) }
    var showImportAssetDialog by remember { mutableStateOf(false) }
    var pendingAssetName by remember { mutableStateOf("assets/obrazek.png") }

    val assetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onImportAsset(uri, pendingAssetName)
        }
    }

    if (project.config.sourceMode == ProjectSourceMode.REMOTE_URL) {
        Column(
            modifier = modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Režim vzdálené URL", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Tento projekt načítá vzdálenou adresu (${project.config.remoteUrl}) a nemá lokální HTML soubory ani přístup k AndroidBridge.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Horizontal file tabs + file management toolbar
        Surface(tonalElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    editorState.files.forEach { f ->
                        val active = f.relativePath == editorState.activeFilePath
                        FilterChip(
                            selected = active,
                            onClick = { onSelectFile(f.relativePath) },
                            label = {
                                Text(
                                    text = f.relativePath + if (active && editorState.isDirty) " *" else "",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp
                                )
                            },
                            modifier = Modifier.testTag("editor_file_chip_${f.relativePath}")
                        )
                    }
                    OutlinedButton(
                        onClick = { showNewFileDialog = true },
                        modifier = Modifier.testTag("editor_new_file_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Nový soubor", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Soubor")
                    }
                    OutlinedButton(onClick = { showImportAssetDialog = true }) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = "Přidat asset", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Asset")
                    }
                }

                // Action toolbar: Undo, Redo, Find/Replace, Paste, Rename, Delete, Save + Status
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = onUndo, enabled = editorState.undoStack.isNotEmpty(), modifier = Modifier.testTag("editor_undo_button")) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Zpět")
                    }
                    IconButton(onClick = onRedo, enabled = editorState.redoStack.isNotEmpty(), modifier = Modifier.testTag("editor_redo_button")) {
                        Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Znovu")
                    }
                    IconButton(onClick = { showSearch = !showSearch }, modifier = Modifier.testTag("editor_search_toggle")) {
                        Icon(Icons.Rounded.FindReplace, contentDescription = "Hledat a nahradit")
                    }
                    IconButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clip.isNullOrEmpty() && !editorState.isBinaryFile) {
                                onChangeContent(editorState.textContent + clip)
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Vložit ze schránky")
                    }
                    editorState.activeFilePath?.let { path ->
                        IconButton(onClick = { renameFilePath = path }) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Přejmenovat soubor")
                        }
                        IconButton(onClick = { deleteFilePath = path }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Smazat soubor")
                        }
                    }
                    IconButton(
                        onClick = onSaveNow,
                        enabled = editorState.isDirty,
                        modifier = Modifier.testTag("editor_save_button")
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = "Uložit")
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (editorState.isDirty) "Neuloženo…" else "Uloženo",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (editorState.isDirty) StatusWarningAmber else StatusVerifiedGreen,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (showSearch) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = findText,
                            onValueChange = { findText = it },
                            label = { Text("Hledat") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = replaceText,
                            onValueChange = { replaceText = it },
                            label = { Text("Nahradit") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { onReplace(findText, replaceText, true) }) {
                            Text("Vše")
                        }
                    }
                }
            }
        }

        // Editor body
        val activePath = editorState.activeFilePath
        if (activePath == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Vyberte nebo vytvořte soubor v projektu.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (editorState.isBinaryFile) {
            val fileMeta = editorState.files.firstOrNull { it.relativePath == activePath }
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(activePath, style = MaterialTheme.typography.titleMedium, fontFamily = JetBrainsMonoFamily)
                    Text(
                        "Binární asset (${ApkActionHelper.formatBytes(fileMeta?.sizeBytes ?: 0L)}) — přibalí se beze změny do assets/www/.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            val isDark = MaterialTheme.colorScheme.surface.red < 0.3f
            val codeVisual = remember(activePath, isDark) { CodeSyntaxVisualTransformation(isDark) }
            val lineCount = remember(editorState.textContent) {
                editorState.textContent.count { it == '\n' } + 1
            }
            val lineNumbers = remember(lineCount) {
                (1..lineCount).joinToString("\n")
            }
            val vScroll = rememberScrollState()
            val hScroll = rememberScrollState()
            val textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = editorFontSizeSp.sp,
                lineHeight = (editorFontSizeSp + 6).sp,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(vScroll)
                    .padding(10.dp)
            ) {
                Text(
                    text = lineNumbers,
                    style = textStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .border(0.5.dp, Color.Transparent, RoundedCornerShape(4.dp))
                )
                BasicTextField(
                    value = editorState.textContent,
                    onValueChange = onChangeContent,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = codeVisual,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll)
                        .testTag("code_editor_input")
                )
            }
        }
    }

    if (showNewFileDialog) {
        var newPath by remember { mutableStateOf("page.html") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Nový soubor v projektu") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Relativní cesta (např. css/theme.css)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onCreateFile(newPath)
                    showNewFileDialog = false
                }) { Text("Vytvořit") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Zrušit") }
            }
        )
    }

    renameFilePath?.let { oldPath ->
        var newPath by remember(oldPath) { mutableStateOf(oldPath) }
        AlertDialog(
            onDismissRequest = { renameFilePath = null },
            title = { Text("Přejmenovat soubor") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Nová relativní cesta") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameFile(oldPath, newPath)
                    renameFilePath = null
                }) { Text("Přejmenovat") }
            },
            dismissButton = {
                TextButton(onClick = { renameFilePath = null }) { Text("Zrušit") }
            }
        )
    }

    deleteFilePath?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteFilePath = null },
            title = { Text("Smazat soubor?") },
            text = { Text("Opravdu chcete odstranit '$target' z projektu?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteFile(target)
                        deleteFilePath = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Smazat") }
            },
            dismissButton = {
                TextButton(onClick = { deleteFilePath = null }) { Text("Zrušit") }
            }
        )
    }

    if (showImportAssetDialog) {
        AlertDialog(
            onDismissRequest = { showImportAssetDialog = false },
            title = { Text("Importovat binární asset") },
            text = {
                OutlinedTextField(
                    value = pendingAssetName,
                    onValueChange = { pendingAssetName = it },
                    label = { Text("Cílová cesta v assets/www/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    showImportAssetDialog = false
                    assetPicker.launch(arrayOf("*/*"))
                }) { Text("Vybrat soubor") }
            },
            dismissButton = {
                TextButton(onClick = { showImportAssetDialog = false }) { Text("Zrušit") }
            }
        )
    }
}

private class CodeSyntaxVisualTransformation(private val isDark: Boolean) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val src = text.text
        if (src.length > 60_000) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val tagColor = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1)
        val strColor = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D)
        val kwColor = if (isDark) Color(0xFFC4B5FD) else Color(0xFF6D28D9)
        val commentColor = if (isDark) Color(0xFF64748B) else Color(0xFF64748B)

        val styled = buildAnnotatedString {
            append(src)
            Regex("</?[a-zA-Z0-9-]+|/?\\s*>").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)
            }
            Regex("\"[^\"\\n]*\"|'[^'\\n]*'").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = strColor), m.range.first, m.range.last + 1)
            }
            Regex("\\b(const|let|var|async|await|function|return|if|else|try|catch|for|class|import|export)\\b").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = kwColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }
            Regex("//[^\\n]*|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}
