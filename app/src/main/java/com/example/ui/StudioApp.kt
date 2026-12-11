package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.screens.ApkScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SdkScreen
import com.example.ui.screens.SettingsScreen

enum class StudioDestination(val label: String, val icon: ImageVector, val tag: String) {
    HOME("Domů", Icons.Rounded.Home, "nav_home"),
    PROJECTS("Projekty", Icons.Rounded.Folder, "nav_projects"),
    WORKSPACE("Projekt", Icons.Rounded.Code, "nav_workspace"),
    APK("APK", Icons.Rounded.Build, "nav_apk"),
    SDK("SDK", Icons.AutoMirrored.Rounded.MenuBook, "nav_sdk")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioApp(viewModel: StudioViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val selectedProjectId by viewModel.selectedProjectId.collectAsStateWithLifecycle()
    val signingKeys by viewModel.signingKeys.collectAsStateWithLifecycle()
    val artifacts by viewModel.artifacts.collectAsStateWithLifecycle()
    val preflight by viewModel.preflight.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val buildState by viewModel.buildState.collectAsStateWithLifecycle()
    val previewConsoleLogs by viewModel.previewConsoleLogs.collectAsStateWithLifecycle()
    val previewModulesOverride by viewModel.previewModulesOverride.collectAsStateWithLifecycle()
    val previewReloadTrigger by viewModel.previewReloadTrigger.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    var currentDest by rememberSaveable { mutableStateOf(StudioDestination.HOME) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    if (showSettings) {
        BackHandler { showSettings = false }
    } else if (currentDest != StudioDestination.HOME) {
        BackHandler { currentDest = StudioDestination.HOME }
    }

    val activeProject = remember(projects, selectedProjectId) {
        projects.firstOrNull { it.id == selectedProjectId }
    }
    val previewAllowDeclared = previewModulesOverride ?: settings.previewAllowDeclaredModules
    val previewHostConfig = remember(activeProject, previewAllowDeclared) {
        activeProject?.let { viewModel.buildPreviewHostConfig(it) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (showSettings) "Nastavení Studia" else "HTML APK Studio")
                    },
                    navigationIcon = {
                        if (showSettings) {
                            IconButton(
                                onClick = { showSettings = false },
                                modifier = Modifier.testTag("settings_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zpět")
                            }
                        }
                    },
                    actions = {
                        if (!showSettings) {
                            IconButton(
                                onClick = { showSettings = true },
                                modifier = Modifier.testTag("topbar_settings_button")
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = "Nastavení")
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail && !showSettings) {
                    NavigationBar {
                        StudioDestination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = currentDest == dest,
                                onClick = { currentDest = dest },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useRail && !showSettings) {
                    NavigationRail {
                        StudioDestination.entries.forEach { dest ->
                            NavigationRailItem(
                                selected = currentDest == dest,
                                onClick = { currentDest = dest },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }

                if (showSettings) {
                    SettingsScreen(
                        settings = settings,
                        preflight = preflight,
                        onUpdateSettings = viewModel::updateSettings,
                        onImportTemplate = viewModel::importUniversalTemplate,
                        onClearImportedTemplate = viewModel::clearImportedTemplate,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    when (currentDest) {
                        StudioDestination.HOME -> HomeScreen(
                            preflight = preflight,
                            projects = projects,
                            onImportUniversalTemplate = viewModel::importUniversalTemplate,
                            onCreateEmpty = { name ->
                                viewModel.createEmptyProject(name) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onCreateUrl = { name, url ->
                                viewModel.createUrlProject(name, url) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onCreateClipboard = { name, html ->
                                viewModel.createFromClipboard(name, html) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onImportHtml = { uri, name ->
                                viewModel.importHtmlUri(uri, name) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onImportZip = { uri, name ->
                                viewModel.importZipUri(uri, name) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onOpenProject = { proj ->
                                viewModel.selectProject(proj.id)
                                currentDest = StudioDestination.WORKSPACE
                            },
                            onNavigateAllProjects = { currentDest = StudioDestination.PROJECTS },
                            modifier = Modifier.weight(1f)
                        )

                        StudioDestination.PROJECTS -> ProjectsScreen(
                            projects = projects,
                            activeProjectId = selectedProjectId,
                            onOpenProject = { proj ->
                                viewModel.selectProject(proj.id)
                                currentDest = StudioDestination.WORKSPACE
                            },
                            onCreateEmpty = { name ->
                                viewModel.createEmptyProject(name) { currentDest = StudioDestination.WORKSPACE }
                            },
                            onRenameProject = { proj, newName -> viewModel.renameProject(proj.id, newName) },
                            onDuplicateProject = viewModel::duplicateProject,
                            onDeleteProject = { proj -> viewModel.deleteProject(proj.id) },
                            onExportZip = viewModel::exportProjectZip,
                            modifier = Modifier.weight(1f)
                        )

                        StudioDestination.WORKSPACE -> ProjectWorkspaceScreen(
                            project = activeProject,
                            editorState = editorState,
                            editorFontSizeSp = settings.editorFontSizeSp,
                            signingKeys = signingKeys,
                            previewHostConfig = previewHostConfig,
                            previewAllowDeclaredModules = previewAllowDeclared,
                            previewConsoleLogs = previewConsoleLogs,
                            previewReloadTrigger = previewReloadTrigger,
                            onSelectFile = { rel ->
                                activeProject?.let { viewModel.openEditorFile(it.id, rel) }
                            },
                            onChangeContent = viewModel::updateEditorContent,
                            onUndo = viewModel::undoEditor,
                            onRedo = viewModel::redoEditor,
                            onSaveNow = viewModel::saveEditorNow,
                            onReplace = viewModel::replaceInEditor,
                            onCreateFile = { rel ->
                                activeProject?.let { viewModel.createProjectFile(it.id, rel) }
                            },
                            onRenameFile = { oldRel, newRel ->
                                activeProject?.let { viewModel.renameProjectFile(it.id, oldRel, newRel) }
                            },
                            onDeleteFile = { rel ->
                                activeProject?.let { viewModel.deleteProjectFile(it.id, rel) }
                            },
                            onImportAsset = { uri, rel ->
                                activeProject?.let { viewModel.importAssetFileIntoProject(it.id, uri, rel) }
                            },
                            onUpdateConfig = { updater ->
                                activeProject?.let { viewModel.updateProjectConfig(it.id, updater) }
                            },
                            onPickCustomIcon = { uri ->
                                activeProject?.let { viewModel.updateCustomIconPng(it.id, uri) }
                            },
                            onTogglePreviewModules = { allow -> viewModel.setPreviewModulesOverride(allow) },
                            onReloadPreview = viewModel::triggerPreviewReload,
                            onConsoleLog = viewModel::appendConsoleLog,
                            onClearConsoleLogs = viewModel::clearConsoleLogs,
                            onGoToBuild = { currentDest = StudioDestination.APK },
                            modifier = Modifier.weight(1f)
                        )

                        StudioDestination.APK -> ApkScreen(
                            project = activeProject,
                            preflight = preflight,
                            buildState = buildState,
                            artifacts = artifacts,
                            signingKeys = signingKeys,
                            onStartBuild = viewModel::startBuild,
                            onCancelBuild = viewModel::cancelBuild,
                            onExportArtifactSaf = viewModel::exportApkToSaf,
                            onDeleteArtifact = viewModel::deleteArtifact,
                            onGenerateKey = viewModel::generateKey,
                            onExportKeyBackup = viewModel::exportKeyBackup,
                            onImportKeyBackup = viewModel::importKeyBackup,
                            onDeleteKey = viewModel::deleteKey,
                            onMessage = viewModel::showMessage,
                            modifier = Modifier.weight(1f)
                        )

                        StudioDestination.SDK -> SdkScreen(
                            onMessage = viewModel::showMessage,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
