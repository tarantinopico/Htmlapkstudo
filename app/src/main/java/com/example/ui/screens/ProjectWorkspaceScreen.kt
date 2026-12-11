package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ProjectBuildConfig
import com.example.model.SigningKeyRecord
import com.example.model.StudioProject
import com.example.runtime.ConsoleLogEntry
import com.example.runtime.RuntimeWebHostConfig
import com.example.ui.EditorUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectWorkspaceScreen(
    project: StudioProject?,
    editorState: EditorUiState,
    editorFontSizeSp: Int,
    signingKeys: List<SigningKeyRecord>,
    previewHostConfig: RuntimeWebHostConfig?,
    previewAllowDeclaredModules: Boolean,
    previewConsoleLogs: List<ConsoleLogEntry>,
    previewReloadTrigger: Int,
    onSelectFile: (String) -> Unit,
    onChangeContent: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSaveNow: () -> Unit,
    onReplace: (String, String, Boolean) -> Unit,
    onCreateFile: (String) -> Unit,
    onRenameFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onImportAsset: (Uri, String) -> Unit,
    onUpdateConfig: ((ProjectBuildConfig) -> ProjectBuildConfig) -> Unit,
    onPickCustomIcon: (Uri) -> Unit,
    onTogglePreviewModules: (Boolean) -> Unit,
    onReloadPreview: () -> Unit,
    onConsoleLog: (ConsoleLogEntry) -> Unit,
    onClearConsoleLogs: () -> Unit,
    onGoToBuild: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (project == null) {
        Box(modifier = modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "Nejprve vyberte nebo vytvořte projekt na kartě Domů či Projekty.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var selectedTab by rememberSaveable(project.id) { mutableIntStateOf(0) }
    val tabTitles = listOf("Editor", "Konfigurátor", "Náhled")

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = project.config.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        PrimaryTabRow(selectedTabIndex = selectedTab) {
            tabTitles.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(title) },
                    modifier = Modifier.testTag("workspace_tab_$index")
                )
            }
        }

        when (selectedTab) {
            0 -> ProjectEditorTab(
                project = project,
                editorState = editorState,
                editorFontSizeSp = editorFontSizeSp,
                onSelectFile = onSelectFile,
                onChangeContent = onChangeContent,
                onUndo = onUndo,
                onRedo = onRedo,
                onSaveNow = onSaveNow,
                onReplace = onReplace,
                onCreateFile = onCreateFile,
                onRenameFile = onRenameFile,
                onDeleteFile = onDeleteFile,
                onImportAsset = onImportAsset,
                modifier = Modifier.weight(1f)
            )
            1 -> ProjectConfigTab(
                project = project,
                signingKeys = signingKeys,
                onUpdateConfig = onUpdateConfig,
                onPickCustomIcon = onPickCustomIcon,
                onGoToBuild = onGoToBuild,
                modifier = Modifier.weight(1f)
            )
            2 -> {
                if (previewHostConfig != null) {
                    ProjectPreviewTab(
                        hostConfig = previewHostConfig,
                        consoleLogs = previewConsoleLogs,
                        allowDeclaredModules = previewAllowDeclaredModules,
                        reloadTrigger = previewReloadTrigger,
                        onToggleDeclaredModules = onTogglePreviewModules,
                        onReload = onReloadPreview,
                        onConsoleLog = onConsoleLog,
                        onClearLogs = onClearConsoleLogs,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
