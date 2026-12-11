package com.example.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bridge.BridgePolicy
import com.example.builder.ApkBuilderEngine
import com.example.builder.ApkSigningManager
import com.example.builder.BuildProgress
import com.example.builder.BuildStage
import com.example.builder.KeyVaultManager
import com.example.builder.TemplatePreflight
import com.example.builder.UpdateConflictAssessment
import com.example.data.StudioRepository
import com.example.model.BridgeModule
import com.example.model.BuildArtifactRecord
import com.example.model.ProjectBuildConfig
import com.example.model.ProjectSourceMode
import com.example.model.SigningKeyRecord
import com.example.model.StudioProject
import com.example.model.StudioSettings
import com.example.runtime.ConsoleLogEntry
import com.example.runtime.RuntimeWebHostConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ProjectFileItem(
    val relativePath: String,
    val sizeBytes: Long,
    val isText: Boolean
)

data class EditorUiState(
    val projectId: String? = null,
    val files: List<ProjectFileItem> = emptyList(),
    val activeFilePath: String? = null,
    val textContent: String = "",
    val isBinaryFile: Boolean = false,
    val isDirty: Boolean = false,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
    val lastSavedAtEpochMs: Long? = null
)

data class BuildUiState(
    val isBuilding: Boolean = false,
    val progress: BuildProgress? = null,
    val latestArtifact: BuildArtifactRecord? = null,
    val conflictAssessment: UpdateConflictAssessment? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    val keyVault = KeyVaultManager(appContext)
    val repository = StudioRepository(appContext, keyVault)
    private val builderEngine = ApkBuilderEngine(appContext, keyVault)

    val settings: StateFlow<StudioSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioSettings())

    private val _projects = MutableStateFlow<List<StudioProject>>(emptyList())
    val projects: StateFlow<List<StudioProject>> = _projects.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _signingKeys = MutableStateFlow<List<SigningKeyRecord>>(emptyList())
    val signingKeys: StateFlow<List<SigningKeyRecord>> = _signingKeys.asStateFlow()

    private val _artifacts = MutableStateFlow<List<BuildArtifactRecord>>(emptyList())
    val artifacts: StateFlow<List<BuildArtifactRecord>> = _artifacts.asStateFlow()

    private val _preflight = MutableStateFlow<TemplatePreflight.PreflightResult?>(null)
    val preflight: StateFlow<TemplatePreflight.PreflightResult?> = _preflight.asStateFlow()

    private val _editorState = MutableStateFlow(EditorUiState())
    val editorState: StateFlow<EditorUiState> = _editorState.asStateFlow()

    private val _buildState = MutableStateFlow(BuildUiState())
    val buildState: StateFlow<BuildUiState> = _buildState.asStateFlow()

    private val _previewConsoleLogs = MutableStateFlow<List<ConsoleLogEntry>>(emptyList())
    val previewConsoleLogs: StateFlow<List<ConsoleLogEntry>> = _previewConsoleLogs.asStateFlow()

    private val _previewModulesOverride = MutableStateFlow<Boolean?>(null)
    val previewModulesOverride: StateFlow<Boolean?> = _previewModulesOverride.asStateFlow()

    private val _previewReloadTrigger = MutableStateFlow(0)
    val previewReloadTrigger: StateFlow<Int> = _previewReloadTrigger.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var autosaveJob: Job? = null
    private var buildJob: Job? = null
    private var buildCancelFlag = AtomicBoolean(false)

    init {
        viewModelScope.launch {
            val seeded = repository.ensureSamplesSeeded()
            _projects.value = seeded
            _signingKeys.value = keyVault.listKeys()
            _artifacts.value = repository.loadArtifacts()
            refreshPreflight()
            if (_selectedProjectId.value == null && seeded.isNotEmpty()) {
                val defaultProj = seeded.firstOrNull { it.id == "sample_file_manager" } ?: seeded.first()
                selectProject(defaultProj.id)
            }
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun showMessage(msg: String) {
        _statusBanner.value = msg
    }

    fun updateSettings(newSettings: StudioSettings) {
        viewModelScope.launch {
            repository.updateSettings(newSettings)
        }
    }

    fun refreshPreflight() {
        viewModelScope.launch(Dispatchers.IO) {
            _preflight.value = TemplatePreflight.inspectActiveTemplate(appContext)
        }
    }

    fun importUniversalTemplate(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = TemplatePreflight.importUniversalTemplate(appContext, uri)
            _preflight.value = res
            if (res.isReady) {
                showMessage("Univerzální APK šablona ověřena a uložena (${res.entryCount} položek).")
            } else {
                showMessage("Import šablony selhal: ${res.issues.firstOrNull() ?: "Neplatné APK"}")
            }
        }
    }

    fun clearImportedTemplate() {
        viewModelScope.launch(Dispatchers.IO) {
            TemplatePreflight.clearImportedTemplate(appContext)
            _preflight.value = TemplatePreflight.inspectActiveTemplate(appContext)
            showMessage("Importovaná šablona odstraněna.")
        }
    }

    fun selectedProject(): StudioProject? = _projects.value.firstOrNull { it.id == _selectedProjectId.value }

    fun selectProject(projectId: String) {
        flushPendingAutosave()
        _selectedProjectId.value = projectId
        _previewConsoleLogs.value = emptyList()
        _previewModulesOverride.value = null
        refreshProjectFiles(projectId, openDefaultEntry = true)
        assessConflict(projectId)
    }

    fun createEmptyProject(name: String, onCreated: (StudioProject) -> Unit = {}) {
        viewModelScope.launch {
            val p = repository.createEmptyProject(name)
            reloadProjectsAndKeys(p.id)
            showMessage("Vytvořen projekt '${p.name}'.")
            onCreated(p)
        }
    }

    fun createUrlProject(name: String, url: String, onCreated: (StudioProject) -> Unit = {}) {
        viewModelScope.launch {
            val p = repository.createUrlProject(name, url)
            reloadProjectsAndKeys(p.id)
            showMessage("Vytvořen vzdálený web projekt (bez Bridge).")
            onCreated(p)
        }
    }

    fun createFromClipboard(name: String, html: String, onCreated: (StudioProject) -> Unit = {}) {
        viewModelScope.launch {
            val p = repository.createFromHtmlString(name, html)
            reloadProjectsAndKeys(p.id)
            showMessage("Projekt vytvořen z kódu ze schránky.")
            onCreated(p)
        }
    }

    fun importHtmlUri(uri: Uri, name: String, onCreated: (StudioProject) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.importHtmlUri(uri, name) }
                .onSuccess { p ->
                    reloadProjectsAndKeys(p.id)
                    showMessage("HTML soubor naimportován do projektu '${p.name}'.")
                    onCreated(p)
                }
                .onFailure { showMessage("Chyba importu HTML: ${it.message}") }
        }
    }

    fun importZipUri(uri: Uri, name: String, onCreated: (StudioProject) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.importZipUri(uri, name) }
                .onSuccess { p ->
                    reloadProjectsAndKeys(p.id)
                    showMessage("ZIP archiv rozbalen do projektu '${p.name}'.")
                    onCreated(p)
                }
                .onFailure { showMessage("Chyba importu ZIP: ${it.message}") }
        }
    }

    fun duplicateProject(source: StudioProject) {
        viewModelScope.launch {
            val dup = repository.duplicateProject(source)
            reloadProjectsAndKeys(dup.id)
            showMessage("Projekt duplikován s novým ID i podpisovým klíčem.")
        }
    }

    fun renameProject(projectId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val target = _projects.value.firstOrNull { it.id == projectId } ?: return@launch
            val updated = target.copy(name = clean, updatedAtEpochMs = System.currentTimeMillis())
            repository.saveProject(updated)
            _projects.value = repository.loadProjects()
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteProject(projectId)
            val remaining = repository.loadProjects()
            _projects.value = remaining
            if (_selectedProjectId.value == projectId) {
                val next = remaining.firstOrNull()?.id
                _selectedProjectId.value = next
                if (next != null) refreshProjectFiles(next, openDefaultEntry = true)
                else _editorState.value = EditorUiState()
            }
            showMessage("Projekt odstraněn.")
        }
    }

    fun exportProjectZip(project: StudioProject, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                    repository.exportProjectZip(project, out)
                } ?: error("Nelze zapsat do zvoleného umístění.")
            }.onSuccess {
                showMessage("Projekt '${project.name}' exportován jako ZIP.")
            }.onFailure {
                showMessage("Export ZIP selhal: ${it.message}")
            }
        }
    }

    fun updateProjectConfig(projectId: String, updater: (ProjectBuildConfig) -> ProjectBuildConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = _projects.value.firstOrNull { it.id == projectId } ?: return@launch
            val updated = target.copy(
                updatedAtEpochMs = System.currentTimeMillis(),
                config = updater(target.config)
            )
            repository.saveProject(updated)
            _projects.value = repository.loadProjects()
            assessConflict(projectId)
        }
    }

    fun updateCustomIconPng(projectId: String, imageUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                    ?: error("Nelze načíst vybraný obrázek.")
                if (bytes.size > 4 * 1024 * 1024) error("Obrázek ikony nesmí přesáhnout 4 MiB.")
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }.onSuccess { b64 ->
                updateProjectConfig(projectId) {
                    it.copy(
                        iconPreset = com.example.model.IconPreset.CUSTOM_PNG,
                        customIconBase64Png = b64
                    )
                }
                showMessage("Vlastní obrázek ikony nastaven.")
            }.onFailure {
                showMessage("Chyba načtení ikony: ${it.message}")
            }
        }
    }

    private suspend fun reloadProjectsAndKeys(selectId: String?) {
        withContext(Dispatchers.IO) {
            _projects.value = repository.loadProjects()
            _signingKeys.value = keyVault.listKeys()
        }
        if (selectId != null) {
            selectProject(selectId)
        }
    }

    // ---- Editor & Project Files ----

    fun refreshProjectFiles(projectId: String, openDefaultEntry: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val wwwDir = repository.projectWwwDir(projectId).apply { mkdirs() }
            val canonicalRoot = wwwDir.canonicalFile
            val list = canonicalRoot.walkTopDown()
                .filter { it.isFile }
                .map { file ->
                    val rel = file.relativeTo(canonicalRoot).path.replace('\\', '/')
                    ProjectFileItem(
                        relativePath = rel,
                        sizeBytes = file.length(),
                        isText = isTextExtension(file.name)
                    )
                }
                .sortedBy { it.relativePath }
                .toList()

            val currentOpen = _editorState.value.activeFilePath
            val targetFile = when {
                !openDefaultEntry && currentOpen != null && list.any { it.relativePath == currentOpen } -> currentOpen
                else -> {
                    val entry = _projects.value.firstOrNull { it.id == projectId }?.config?.entrypoint
                    list.firstOrNull { it.relativePath == entry }?.relativePath
                        ?: list.firstOrNull { it.isText }?.relativePath
                        ?: list.firstOrNull()?.relativePath
                }
            }

            if (targetFile != null) {
                loadEditorFileInternal(projectId, targetFile, list)
            } else {
                _editorState.value = EditorUiState(projectId = projectId, files = list)
            }
        }
    }

    fun openEditorFile(projectId: String, relPath: String) {
        flushPendingAutosave()
        viewModelScope.launch(Dispatchers.IO) {
            loadEditorFileInternal(projectId, relPath, _editorState.value.files)
        }
    }

    private fun loadEditorFileInternal(projectId: String, relPath: String, fileList: List<ProjectFileItem>) {
        val www = repository.projectWwwDir(projectId).canonicalFile
        val target = File(www, relPath).canonicalFile
        if (!target.toPath().startsWith(www.toPath()) || !target.isFile) return
        val isText = isTextExtension(target.name)
        val content = if (isText && target.length() <= 1_500_000) {
            runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
        } else ""
        _editorState.value = EditorUiState(
            projectId = projectId,
            files = fileList,
            activeFilePath = relPath,
            textContent = content,
            isBinaryFile = !isText,
            isDirty = false,
            undoStack = emptyList(),
            redoStack = emptyList(),
            lastSavedAtEpochMs = target.lastModified()
        )
    }

    fun updateEditorContent(newText: String) {
        val cur = _editorState.value
        if (cur.textContent == newText || cur.activeFilePath == null || cur.isBinaryFile) return
        val nextUndo = (cur.undoStack + cur.textContent).takeLast(50)
        _editorState.value = cur.copy(
            textContent = newText,
            isDirty = true,
            undoStack = nextUndo,
            redoStack = emptyList()
        )
        scheduleAutosave()
    }

    fun undoEditor() {
        val cur = _editorState.value
        if (cur.undoStack.isEmpty()) return
        val prev = cur.undoStack.last()
        _editorState.value = cur.copy(
            textContent = prev,
            isDirty = true,
            undoStack = cur.undoStack.dropLast(1),
            redoStack = (cur.redoStack + cur.textContent).takeLast(50)
        )
        scheduleAutosave()
    }

    fun redoEditor() {
        val cur = _editorState.value
        if (cur.redoStack.isEmpty()) return
        val next = cur.redoStack.last()
        _editorState.value = cur.copy(
            textContent = next,
            isDirty = true,
            undoStack = (cur.undoStack + cur.textContent).takeLast(50),
            redoStack = cur.redoStack.dropLast(1)
        )
        scheduleAutosave()
    }

    fun replaceInEditor(find: String, replacement: String, replaceAll: Boolean) {
        if (find.isEmpty()) return
        val curText = _editorState.value.textContent
        val updated = if (replaceAll) curText.replace(find, replacement)
        else curText.replaceFirst(find, replacement)
        if (updated != curText) {
            updateEditorContent(updated)
        } else {
            showMessage("Text '$find' nebyl v souboru nalezen.")
        }
    }

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(900)
            saveEditorNowInternal()
        }
    }

    fun saveEditorNow() {
        autosaveJob?.cancel()
        viewModelScope.launch {
            saveEditorNowInternal()
        }
    }

    private fun flushPendingAutosave() {
        autosaveJob?.cancel()
        val snap = _editorState.value
        if (snap.isDirty) {
            writeEditorSnapshotSync(snap)
        }
    }

    private suspend fun saveEditorNowInternal() = withContext(Dispatchers.IO) {
        val snap = _editorState.value
        if (!snap.isDirty) return@withContext
        writeEditorSnapshotSync(snap)
    }

    private fun writeEditorSnapshotSync(snap: EditorUiState) {
        val projectId = snap.projectId ?: return
        val relPath = snap.activeFilePath ?: return
        if (snap.isBinaryFile) return
        val www = repository.projectWwwDir(projectId).canonicalFile
        val target = File(www, relPath).canonicalFile
        if (!target.toPath().startsWith(www.toPath())) return
        target.parentFile?.mkdirs()
        target.writeText(snap.textContent, Charsets.UTF_8)
        _projects.value.firstOrNull { it.id == projectId }?.let { proj ->
            repository.saveProject(proj.copy(updatedAtEpochMs = System.currentTimeMillis()))
            _projects.value = repository.loadProjects()
        }
        val now = System.currentTimeMillis()
        _editorState.update {
            if (it.projectId == projectId && it.activeFilePath == relPath && it.textContent == snap.textContent) {
                it.copy(isDirty = false, lastSavedAtEpochMs = now)
            } else it
        }
    }

    fun createProjectFile(projectId: String, relativePath: String) {
        val clean = relativePath.trim().trimStart('/').replace('\\', '/')
        if (clean.isBlank() || clean.contains("..") || clean == "android-bridge.js") {
            showMessage("Neplatný název souboru.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val www = repository.projectWwwDir(projectId).canonicalFile
            val target = File(www, clean).canonicalFile
            if (!target.toPath().startsWith(www.toPath())) {
                showMessage("Cesta nesmí opustit projekt.")
                return@launch
            }
            if (target.exists()) {
                showMessage("Soubor '$clean' již existuje.")
                return@launch
            }
            target.parentFile?.mkdirs()
            val initial = when (target.extension.lowercase()) {
                "html", "htm" -> "<!doctype html>\n<html lang=\"cs\">\n<head><meta charset=\"utf-8\"><title>$clean</title></head>\n<body>\n</body>\n</html>\n"
                "css" -> "/* Styly */\n"
                "js", "mjs" -> "// Skript\n"
                "json" -> "{\n}\n"
                else -> ""
            }
            target.writeText(initial, Charsets.UTF_8)
            refreshProjectFiles(projectId)
            loadEditorFileInternal(projectId, clean, _editorState.value.files)
        }
    }

    fun renameProjectFile(projectId: String, oldRel: String, newRel: String) {
        val clean = newRel.trim().trimStart('/').replace('\\', '/')
        if (clean.isBlank() || clean.contains("..") || clean == "android-bridge.js") {
            showMessage("Neplatný cílový název.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val www = repository.projectWwwDir(projectId).canonicalFile
            val src = File(www, oldRel).canonicalFile
            val dst = File(www, clean).canonicalFile
            if (!src.toPath().startsWith(www.toPath()) || !dst.toPath().startsWith(www.toPath())) return@launch
            if (!src.exists() || dst.exists()) {
                showMessage("Nelze přejmenovat (cíl již existuje nebo zdroj chybí).")
                return@launch
            }
            dst.parentFile?.mkdirs()
            if (src.renameTo(dst)) {
                if (_editorState.value.activeFilePath == oldRel) {
                    _editorState.update { it.copy(activeFilePath = clean) }
                }
                refreshProjectFiles(projectId)
            }
        }
    }

    fun deleteProjectFile(projectId: String, relPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val www = repository.projectWwwDir(projectId).canonicalFile
            val target = File(www, relPath).canonicalFile
            if (target.toPath().startsWith(www.toPath()) && target.exists()) {
                target.delete()
                refreshProjectFiles(projectId, openDefaultEntry = _editorState.value.activeFilePath == relPath)
                showMessage("Soubor '$relPath' smazán.")
            }
        }
    }

    fun importAssetFileIntoProject(projectId: String, uri: Uri, targetRelPath: String) {
        val clean = targetRelPath.trim().trimStart('/').replace('\\', '/')
        if (clean.isBlank() || clean.contains("..") || clean == "android-bridge.js") {
            showMessage("Neplatná cílová cesta.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val www = repository.projectWwwDir(projectId).canonicalFile
                val dst = File(www, clean).canonicalFile
                if (!dst.toPath().startsWith(www.toPath())) error("Cesta mimo projekt.")
                dst.parentFile?.mkdirs()
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    dst.outputStream().buffered().use { out -> input.copyTo(out, 32 * 1024) }
                } ?: error("Nelze přečíst vybraný soubor.")
            }.onSuccess {
                refreshProjectFiles(projectId)
                showMessage("Asset '$clean' přidán do projektu.")
            }.onFailure {
                showMessage("Import assetu selhal: ${it.message}")
            }
        }
    }

    // ---- Signing Key Vault ----

    fun generateKey(displayName: String, commonName: String, algo: ApkSigningManager.KeyAlgorithm) {
        viewModelScope.launch(Dispatchers.IO) {
            val key = keyVault.generateProjectKey(
                displayName = displayName.ifBlank { "Podpisový klíč" },
                commonName = commonName.ifBlank { "HTML APK Studio" },
                algorithm = algo
            )
            _signingKeys.value = keyVault.listKeys()
            selectedProject()?.let { proj ->
                updateProjectConfig(proj.id) { it.copy(signingKeyId = key.id) }
            }
            showMessage("Vygenerován klíč '${key.displayName}' (${key.algorithm}).")
        }
    }

    fun deleteKey(keyId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (keyVault.deleteKey(keyId)) {
                _signingKeys.value = keyVault.listKeys()
                showMessage("Klíč odstraněn z trezoru.")
            }
        }
    }

    fun exportKeyBackup(keyId: String, password: String, outUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val chars = password.toCharArray()
                val bytes = try {
                    keyVault.exportEncryptedBackup(keyId, chars)
                } finally {
                    chars.fill('\u0000')
                }
                appContext.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
                    ?: error("Nelze zapsat zálohu klíče.")
            }.onSuccess {
                showMessage("Zašifrovaná záloha klíče (.studiokey) uložena.")
            }.onFailure {
                showMessage("Export klíče selhal: ${it.message}")
            }
        }
    }

    fun importKeyBackup(uri: Uri, password: String, displayName: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val raw = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Nelze načíst soubor zálohy.")
                val chars = password.toCharArray()
                try {
                    keyVault.importEncryptedBackupOrPkcs12(raw, chars, displayName)
                } finally {
                    chars.fill('\u0000')
                }
            }.onSuccess { rec ->
                _signingKeys.value = keyVault.listKeys()
                selectedProject()?.let { p ->
                    updateProjectConfig(p.id) { it.copy(signingKeyId = rec.id) }
                }
                showMessage("Klíč '${rec.displayName}' úspěšně naimportován.")
            }.onFailure {
                showMessage("Import klíče selhal (zkontrolujte heslo/formát): ${it.message}")
            }
        }
    }

    // ---- APK Build & Artifacts ----

    fun assessConflict(projectId: String? = _selectedProjectId.value) {
        val proj = _projects.value.firstOrNull { it.id == projectId } ?: return
        val keySha = proj.config.signingKeyId?.let { id -> _signingKeys.value.firstOrNull { it.id == id }?.sha256Fingerprint }
        val assessment = builderEngine.assessUpdateConflict(proj, _artifacts.value, keySha)
        _buildState.update { it.copy(conflictAssessment = assessment) }
    }

    fun startBuild(allowSignerConflictOverride: Boolean = false) {
        val proj = selectedProject() ?: return
        if (_buildState.value.isBuilding) return
        flushPendingAutosave()

        buildCancelFlag = AtomicBoolean(false)
        buildJob = viewModelScope.launch {
            _buildState.update { it.copy(isBuilding = true, progress = null, latestArtifact = null) }
            val wwwDir = repository.projectWwwDir(proj.id)
            builderEngine.buildApk(
                project = proj,
                projectWwwDir = wwwDir,
                existingArtifacts = _artifacts.value,
                allowSignerConflictOverride = allowSignerConflictOverride,
                cancelFlag = buildCancelFlag
            ).collect { prog ->
                _buildState.update {
                    it.copy(
                        isBuilding = prog.stage !in setOf(BuildStage.COMPLETED, BuildStage.FAILED, BuildStage.CANCELLED),
                        progress = prog,
                        latestArtifact = prog.artifact ?: it.latestArtifact
                    )
                }
                if (prog.artifact != null && prog.stage in setOf(BuildStage.COMPLETED, BuildStage.FAILED)) {
                    withContext(Dispatchers.IO) {
                        repository.addArtifact(prog.artifact)
                        _artifacts.value = repository.loadArtifacts()
                        _signingKeys.value = keyVault.listKeys()
                        _projects.value = repository.loadProjects()
                    }
                    assessConflict(proj.id)
                }
            }
        }
    }

    fun cancelBuild() {
        buildCancelFlag.set(true)
    }

    fun deleteArtifact(buildId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteArtifact(buildId)
            _artifacts.value = repository.loadArtifacts()
            if (_buildState.value.latestArtifact?.id == buildId) {
                _buildState.update { it.copy(latestArtifact = null) }
            }
            showMessage("Sestavené APK odstraněno.")
        }
    }

    fun exportApkToSaf(artifact: BuildArtifactRecord, destUri: Uri) {
        val path = artifact.apkPath ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val src = File(path)
                if (!src.exists()) error("Soubor APK již neexistuje.")
                appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                    src.inputStream().buffered().use { it.copyTo(out, 64 * 1024) }
                } ?: error("Nelze otevřít cílový SAF proud.")
            }.onSuccess {
                showMessage("APK uloženo přes SAF.")
            }.onFailure {
                showMessage("Export APK selhal: ${it.message}")
            }
        }
    }

    // ---- Preview Sandbox ----

    fun buildPreviewHostConfig(project: StudioProject): RuntimeWebHostConfig {
        val cfg = project.config
        val allowDeclared = _previewModulesOverride.value ?: settings.value.previewAllowDeclaredModules
        val effectiveModules: Set<BridgeModule> = when {
            cfg.sourceMode == ProjectSourceMode.REMOTE_URL -> emptySet()
            !cfg.bridgeEnabled -> emptySet()
            allowDeclared -> cfg.enabledModules
            else -> emptySet() // Safe sandbox default: no privileged modules until opted in
        }
        val sandboxDir = File(appContext.filesDir, "preview_sandbox/${project.id}").apply { mkdirs() }
        val prefsFile = File(sandboxDir, "preview_prefs.json")
        val forbidden = listOf(
            File(appContext.noBackupFilesDir, "keystore_vault"),
            File(appContext.noBackupFilesDir, "template_cache"),
            File(appContext.filesDir, "studio_store"),
            File(appContext.filesDir, "built_apks"),
            File(appContext.filesDir, "projects")
        )
        return RuntimeWebHostConfig(
            policy = BridgePolicy(
                mode = "preview",
                appLabel = cfg.appLabel,
                packageName = cfg.packageName,
                versionName = cfg.versionName,
                versionCode = cfg.versionCode,
                bridgeEnabled = cfg.bridgeEnabled && cfg.sourceMode == ProjectSourceMode.LOCAL_HTML,
                enabledModules = effectiveModules,
                allFilesAccess = cfg.allFilesAccess && allowDeclared,
                safEnabled = cfg.safEnabled && allowDeclared,
                internetEnabled = cfg.internetEnabled || cfg.sourceMode == ProjectSourceMode.REMOTE_URL,
                allowedHttpsHosts = cfg.allowedHttpsHosts,
                allowCleartextHttp = cfg.allowCleartextHttp,
                allowLanAccess = cfg.allowLanAccess,
                sandboxAppDataDir = sandboxDir,
                preferencesFile = prefsFile,
                forbiddenRoots = forbidden
            ),
            sourceMode = cfg.sourceMode,
            entrypoint = cfg.entrypoint,
            remoteUrl = cfg.remoteUrl,
            jsEnabled = cfg.jsEnabled,
            domStorageEnabled = cfg.domStorageEnabled,
            cookiesEnabled = cfg.cookiesEnabled,
            zoomEnabled = cfg.zoomEnabled,
            initialEdgeToEdge = cfg.edgeToEdge,
            initialFullscreen = cfg.fullscreen,
            initialStatusBar = cfg.statusBar,
            initialNavigationBar = cfg.navigationBar,
            initialOrientation = cfg.orientation,
            initialKeepScreenOn = cfg.keepScreenOn,
            localAssetsSubdir = null,
            localDirectoryRoot = repository.projectWwwDir(project.id)
        )
    }

    fun appendConsoleLog(entry: ConsoleLogEntry) {
        _previewConsoleLogs.update { (it + entry).takeLast(120) }
    }

    fun clearConsoleLogs() {
        _previewConsoleLogs.value = emptyList()
    }

    fun triggerPreviewReload() {
        flushPendingAutosave()
        _previewReloadTrigger.update { it + 1 }
    }

    fun setPreviewModulesOverride(allow: Boolean?) {
        _previewModulesOverride.value = allow
        triggerPreviewReload()
    }

    private fun isTextExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf(
            "html", "htm", "css", "js", "mjs", "ts", "json", "svg",
            "txt", "md", "xml", "csv", "yaml", "yml"
        ) || !name.contains('.')
    }
}
