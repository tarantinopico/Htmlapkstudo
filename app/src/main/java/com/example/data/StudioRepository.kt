package com.example.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.builder.KeyVaultManager
import com.example.model.BridgeModule
import com.example.model.BuildArtifactRecord
import com.example.model.BuildStatus
import com.example.model.IconPreset
import com.example.model.OrientationMode
import com.example.model.PackageNameValidator
import com.example.model.ProjectBuildConfig
import com.example.model.ProjectSourceMode
import com.example.model.StudioProject
import com.example.model.StudioSettings
import com.example.model.SystemBarConfig
import com.example.model.ThemePreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "studio_settings")

class StudioRepository(
    private val context: Context,
    private val keyVault: KeyVaultManager
) {
    private val storeDir = File(context.filesDir, "studio_store").apply { mkdirs() }
    private val projectsRootDir = File(context.filesDir, "projects").apply { mkdirs() }
    private val projectsFile = File(storeDir, "projects.json")
    private val artifactsFile = File(storeDir, "artifacts.json")

    private object PrefKeys {
        val THEME = stringPreferencesKey("theme_pref")
        val DYNAMIC = booleanPreferencesKey("dynamic_colors")
        val EDITOR_FONT = intPreferencesKey("editor_font_sp")
        val PREVIEW_MODS = booleanPreferencesKey("preview_allow_mods")
        val SAMPLES_SEEDED = booleanPreferencesKey("samples_seeded_v1")
    }

    val settingsFlow: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        StudioSettings(
            themePreference = ThemePreference.fromWire(prefs[PrefKeys.THEME] ?: "system"),
            dynamicColors = prefs[PrefKeys.DYNAMIC] ?: true,
            editorFontSizeSp = prefs[PrefKeys.EDITOR_FONT] ?: 14,
            previewAllowDeclaredModules = prefs[PrefKeys.PREVIEW_MODS] ?: false
        )
    }

    suspend fun updateSettings(settings: StudioSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[PrefKeys.THEME] = settings.themePreference.wire
            prefs[PrefKeys.DYNAMIC] = settings.dynamicColors
            prefs[PrefKeys.EDITOR_FONT] = settings.editorFontSizeSp.coerceIn(11, 24)
            prefs[PrefKeys.PREVIEW_MODS] = settings.previewAllowDeclaredModules
        }
    }

    suspend fun ensureSamplesSeeded(): List<StudioProject> = withContext(Dispatchers.IO) {
        val current = loadProjects()
        if (current.isNotEmpty()) return@withContext current
        val created = mutableListOf<StudioProject>()
        for (sample in SampleProjects.allSamples()) {
            val key = keyVault.generateProjectKey(sample.name, sample.config.appLabel)
            val cfg = sample.config.copy(signingKeyId = key.id)
            val proj = StudioProject(
                id = sample.id,
                name = sample.name,
                updatedAtEpochMs = System.currentTimeMillis(),
                isSample = true,
                config = cfg
            )
            val www = projectWwwDir(proj.id).apply { mkdirs() }
            sample.files.forEach { (rel, content) ->
                val target = File(www, rel)
                target.parentFile?.mkdirs()
                target.writeText(content, Charsets.UTF_8)
            }
            created.add(proj)
        }
        saveProjects(created)
        context.studioDataStore.edit { it[PrefKeys.SAMPLES_SEEDED] = true }
        created
    }

    fun projectWwwDir(projectId: String): File = File(projectsRootDir, "$projectId/www")

    @Synchronized
    fun loadProjects(): List<StudioProject> {
        if (!projectsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(projectsFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) add(projectFromJson(arr.getJSONObject(i)))
            }.sortedByDescending { it.updatedAtEpochMs }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveProject(project: StudioProject) {
        val existing = loadProjects().filterNot { it.id == project.id }
        saveProjects(listOf(project) + existing)
    }

    @Synchronized
    fun deleteProject(projectId: String) {
        saveProjects(loadProjects().filterNot { it.id == projectId })
        File(projectsRootDir, projectId).deleteRecursively()
    }

    suspend fun createEmptyProject(name: String): StudioProject = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val pkg = PackageNameValidator.sanitizeSlug(name) + ".${id.take(4)}"
        val key = keyVault.generateProjectKey(name, name)
        val project = StudioProject(
            id = id,
            name = name.ifBlank { "Nový projekt" },
            updatedAtEpochMs = System.currentTimeMillis(),
            config = ProjectBuildConfig(
                appLabel = name.take(30).ifBlank { "Moje HTML App" },
                packageName = pkg,
                signingKeyId = key.id
            )
        )
        val www = projectWwwDir(id).apply { mkdirs() }
        File(www, "index.html").writeText(defaultStarterHtml(project.config.appLabel), Charsets.UTF_8)
        saveProject(project)
        project
    }

    suspend fun createUrlProject(name: String, url: String): StudioProject = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val pkg = PackageNameValidator.sanitizeSlug(name) + ".${id.take(4)}"
        val key = keyVault.generateProjectKey(name, name)
        val project = StudioProject(
            id = id,
            name = name.ifBlank { "Web odkaz" },
            updatedAtEpochMs = System.currentTimeMillis(),
            config = ProjectBuildConfig(
                appLabel = name.take(30).ifBlank { "Web Obal" },
                packageName = pkg,
                sourceMode = ProjectSourceMode.REMOTE_URL,
                remoteUrl = url.trim(),
                bridgeEnabled = false,
                enabledModules = emptySet(),
                internetEnabled = true,
                signingKeyId = key.id
            )
        )
        projectWwwDir(id).mkdirs()
        saveProject(project)
        project
    }

    suspend fun createFromHtmlString(name: String, html: String): StudioProject = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val pkg = PackageNameValidator.sanitizeSlug(name) + ".${id.take(4)}"
        val key = keyVault.generateProjectKey(name, name)
        val project = StudioProject(
            id = id,
            name = name.ifBlank { "Importovaný HTML" },
            updatedAtEpochMs = System.currentTimeMillis(),
            config = ProjectBuildConfig(
                appLabel = name.take(30).ifBlank { "HTML Aplikace" },
                packageName = pkg,
                signingKeyId = key.id
            )
        )
        val www = projectWwwDir(id).apply { mkdirs() }
        File(www, "index.html").writeText(html, Charsets.UTF_8)
        saveProject(project)
        project
    }

    suspend fun importHtmlUri(uri: Uri, name: String): StudioProject = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: error("Nelze přečíst vybraný HTML soubor.")
        createFromHtmlString(name, raw)
    }

    suspend fun importZipUri(uri: Uri, name: String): StudioProject = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val www = projectWwwDir(id).apply { mkdirs() }
        val canonicalWww = www.canonicalFile
        var entryCount = 0
        var totalBytes = 0L
        val maxBytes = 64L * 1024L * 1024L

        try {
            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                ZipInputStream(rawIn.buffered()).use { zis ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        entryCount++
                        if (entryCount > 4000) error("ZIP obsahuje příliš mnoho souborů (> 4000).")
                        val cleanName = entry.name.trimStart('/')
                        if (cleanName.isBlank()) continue
                        val out = File(canonicalWww, cleanName).canonicalFile
                        if (!out.toPath().startsWith(canonicalWww.toPath())) {
                            throw SecurityException("Zablokován Zip Slip v importovaném ZIPu: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos ->
                                while (true) {
                                    val r = zis.read(buf)
                                    if (r <= 0) break
                                    totalBytes += r
                                    if (totalBytes > maxBytes) error("ZIP přesahuje limit 64 MiB.")
                                    fos.write(buf, 0, r)
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            } ?: error("Nelze otevřít ZIP soubor.")

            // Strip single common wrapper folder if index.html sits one level deep
            val rootFiles = canonicalWww.listFiles()?.toList().orEmpty()
            if (!File(canonicalWww, "index.html").exists() && rootFiles.size == 1 && rootFiles[0].isDirectory) {
                val sub = rootFiles[0]
                if (File(sub, "index.html").exists()) {
                    sub.listFiles()?.forEach { child ->
                        child.renameTo(File(canonicalWww, child.name))
                    }
                    sub.deleteRecursively()
                }
            }

            val detectedEntry = when {
                File(canonicalWww, "index.html").exists() -> "index.html"
                else -> canonicalWww.walkTopDown().firstOrNull { it.isFile && it.extension.lowercase() in setOf("html", "htm") }
                    ?.relativeTo(canonicalWww)?.path?.replace('\\', '/') ?: "index.html"
            }

            val key = keyVault.generateProjectKey(name, name)
            val pkg = PackageNameValidator.sanitizeSlug(name) + ".${id.take(4)}"
            val proj = StudioProject(
                id = id,
                name = name.ifBlank { "Importovaný ZIP" },
                updatedAtEpochMs = System.currentTimeMillis(),
                config = ProjectBuildConfig(
                    appLabel = name.take(30).ifBlank { "HTML Projekt" },
                    packageName = pkg,
                    entrypoint = detectedEntry,
                    signingKeyId = key.id
                )
            )
            saveProject(proj)
            proj
        } catch (t: Throwable) {
            File(projectsRootDir, id).deleteRecursively()
            throw t
        }
    }

    suspend fun duplicateProject(source: StudioProject): StudioProject = withContext(Dispatchers.IO) {
        val newId = UUID.randomUUID().toString()
        val newName = "${source.name} (kopie)"
        val newPkg = PackageNameValidator.sanitizeSlug(newName) + ".${newId.take(4)}"
        val newKey = keyVault.generateProjectKey(newName, newName)
        val srcWww = projectWwwDir(source.id)
        val dstWww = projectWwwDir(newId).apply { mkdirs() }
        if (srcWww.exists()) {
            srcWww.copyRecursively(dstWww, overwrite = true)
        }
        val dup = source.copy(
            id = newId,
            name = newName,
            updatedAtEpochMs = System.currentTimeMillis(),
            isSample = false,
            config = source.config.copy(
                appLabel = newName.take(30),
                packageName = newPkg,
                signingKeyId = newKey.id
            )
        )
        saveProject(dup)
        dup
    }

    suspend fun exportProjectZip(project: StudioProject, outStream: OutputStream) = withContext(Dispatchers.IO) {
        val www = projectWwwDir(project.id).canonicalFile
        ZipOutputStream(outStream.buffered()).use { zos ->
            if (www.exists()) {
                www.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = file.relativeTo(www).path.replace('\\', '/')
                    zos.putNextEntry(ZipEntry(rel))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
    }

    @Synchronized
    fun loadArtifacts(): List<BuildArtifactRecord> {
        if (!artifactsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(artifactsFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) add(artifactFromJson(arr.getJSONObject(i)))
            }.sortedByDescending { it.createdAtEpochMs }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun addArtifact(record: BuildArtifactRecord) {
        val updated = listOf(record) + loadArtifacts().filterNot { it.id == record.id }
        saveArtifacts(updated)
    }

    @Synchronized
    fun deleteArtifact(buildId: String) {
        val existing = loadArtifacts()
        val target = existing.firstOrNull { it.id == buildId }
        if (target?.apkPath != null) {
            File(target.apkPath).delete()
        }
        saveArtifacts(existing.filterNot { it.id == buildId })
    }

    private fun saveProjects(list: List<StudioProject>) {
        val arr = JSONArray()
        list.forEach { arr.put(projectToJson(it)) }
        atomicWriteText(projectsFile, arr.toString(2))
    }

    private fun saveArtifacts(list: List<BuildArtifactRecord>) {
        val arr = JSONArray()
        list.forEach { arr.put(artifactToJson(it)) }
        atomicWriteText(artifactsFile, arr.toString(2))
    }

    private fun atomicWriteText(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun projectToJson(p: StudioProject): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("updatedAtEpochMs", p.updatedAtEpochMs)
        put("isSample", p.isSample)
        val c = p.config
        put("config", JSONObject().apply {
            put("appLabel", c.appLabel)
            put("packageName", c.packageName)
            put("versionCode", c.versionCode)
            put("versionName", c.versionName)
            put("sourceMode", c.sourceMode.wire)
            put("entrypoint", c.entrypoint)
            put("remoteUrl", c.remoteUrl)
            put("bridgeEnabled", c.bridgeEnabled)
            put("enabledModules", JSONArray(c.enabledModules.map { it.id }))
            put("allFilesAccess", c.allFilesAccess)
            put("safEnabled", c.safEnabled)
            put("internetEnabled", c.internetEnabled)
            put("allowedHttpsHosts", JSONArray(c.allowedHttpsHosts))
            put("allowCleartextHttp", c.allowCleartextHttp)
            put("allowLanAccess", c.allowLanAccess)
            put("jsEnabled", c.jsEnabled)
            put("domStorageEnabled", c.domStorageEnabled)
            put("cookiesEnabled", c.cookiesEnabled)
            put("zoomEnabled", c.zoomEnabled)
            put("edgeToEdge", c.edgeToEdge)
            put("fullscreen", c.fullscreen)
            put("statusBar", JSONObject().apply {
                put("visible", c.statusBar.visible)
                put("color", c.statusBar.color)
                put("darkIcons", c.statusBar.darkIcons)
            })
            put("navigationBar", JSONObject().apply {
                put("visible", c.navigationBar.visible)
                put("color", c.navigationBar.color)
                put("darkIcons", c.navigationBar.darkIcons)
            })
            put("orientation", c.orientation.wire)
            put("keepScreenOn", c.keepScreenOn)
            put("iconPreset", c.iconPreset.id)
            put("iconAccentHex", c.iconAccentHex)
            put("customIconBase64Png", c.customIconBase64Png ?: JSONObject.NULL)
            put("signingKeyId", c.signingKeyId ?: JSONObject.NULL)
        })
    }

    private fun projectFromJson(o: JSONObject): StudioProject {
        val c = o.getJSONObject("config")
        val modsArr = c.optJSONArray("enabledModules") ?: JSONArray()
        val mods = buildSet {
            for (i in 0 until modsArr.length()) {
                BridgeModule.fromId(modsArr.getString(i))?.let { add(it) }
            }
        }
        val hostsArr = c.optJSONArray("allowedHttpsHosts") ?: JSONArray()
        val hosts = buildList {
            for (i in 0 until hostsArr.length()) add(hostsArr.getString(i))
        }
        val sb = c.optJSONObject("statusBar")
        val nb = c.optJSONObject("navigationBar")
        return StudioProject(
            id = o.getString("id"),
            name = o.getString("name"),
            updatedAtEpochMs = o.getLong("updatedAtEpochMs"),
            isSample = o.optBoolean("isSample", false),
            config = ProjectBuildConfig(
                appLabel = c.getString("appLabel"),
                packageName = c.getString("packageName"),
                versionCode = c.optInt("versionCode", 1),
                versionName = c.optString("versionName", "1.0.0"),
                sourceMode = ProjectSourceMode.fromWire(c.optString("sourceMode", "local")),
                entrypoint = c.optString("entrypoint", "index.html"),
                remoteUrl = c.optString("remoteUrl", ""),
                bridgeEnabled = c.optBoolean("bridgeEnabled", true),
                enabledModules = mods,
                allFilesAccess = c.optBoolean("allFilesAccess", false),
                safEnabled = c.optBoolean("safEnabled", true),
                internetEnabled = c.optBoolean("internetEnabled", false),
                allowedHttpsHosts = hosts,
                allowCleartextHttp = c.optBoolean("allowCleartextHttp", false),
                allowLanAccess = c.optBoolean("allowLanAccess", false),
                jsEnabled = c.optBoolean("jsEnabled", true),
                domStorageEnabled = c.optBoolean("domStorageEnabled", true),
                cookiesEnabled = c.optBoolean("cookiesEnabled", false),
                zoomEnabled = c.optBoolean("zoomEnabled", false),
                edgeToEdge = c.optBoolean("edgeToEdge", false),
                fullscreen = c.optBoolean("fullscreen", false),
                statusBar = SystemBarConfig(
                    visible = sb?.optBoolean("visible", true) ?: true,
                    color = sb?.optString("color", "#00000000") ?: "#00000000",
                    darkIcons = sb?.optBoolean("darkIcons", false) ?: false
                ),
                navigationBar = SystemBarConfig(
                    visible = nb?.optBoolean("visible", true) ?: true,
                    color = nb?.optString("color", "#00000000") ?: "#00000000",
                    darkIcons = nb?.optBoolean("darkIcons", false) ?: false
                ),
                orientation = OrientationMode.fromWire(c.optString("orientation", "auto")),
                keepScreenOn = c.optBoolean("keepScreenOn", false),
                iconPreset = IconPreset.fromId(c.optString("iconPreset", "file_manager")),
                iconAccentHex = c.optString("iconAccentHex", "#0F766E"),
                customIconBase64Png = if (c.isNull("customIconBase64Png")) null else c.optString("customIconBase64Png"),
                signingKeyId = if (c.isNull("signingKeyId")) null else c.optString("signingKeyId")
            )
        )
    }

    private fun artifactToJson(a: BuildArtifactRecord): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("projectId", a.projectId)
        put("projectName", a.projectName)
        put("appLabel", a.appLabel)
        put("packageName", a.packageName)
        put("versionCode", a.versionCode)
        put("versionName", a.versionName)
        put("apkSizeBytes", a.apkSizeBytes)
        put("apkSha256", a.apkSha256)
        put("signerSha256", a.signerSha256)
        put("permissions", JSONArray(a.permissions))
        put("status", a.status.name)
        put("createdAtEpochMs", a.createdAtEpochMs)
        put("apkPath", a.apkPath ?: JSONObject.NULL)
        put("diagnostics", a.diagnostics)
    }

    private fun artifactFromJson(o: JSONObject): BuildArtifactRecord {
        val pArr = o.optJSONArray("permissions") ?: JSONArray()
        val perms = buildList { for (i in 0 until pArr.length()) add(pArr.getString(i)) }
        return BuildArtifactRecord(
            id = o.getString("id"),
            projectId = o.getString("projectId"),
            projectName = o.getString("projectName"),
            appLabel = o.getString("appLabel"),
            packageName = o.getString("packageName"),
            versionCode = o.getInt("versionCode"),
            versionName = o.getString("versionName"),
            apkSizeBytes = o.getLong("apkSizeBytes"),
            apkSha256 = o.getString("apkSha256"),
            signerSha256 = o.getString("signerSha256"),
            permissions = perms,
            status = BuildStatus.valueOf(o.getString("status")),
            createdAtEpochMs = o.getLong("createdAtEpochMs"),
            apkPath = if (o.isNull("apkPath")) null else o.optString("apkPath"),
            diagnostics = o.optString("diagnostics", "")
        )
    }

    private fun defaultStarterHtml(title: String): String = """
        <!doctype html>
        <html lang="cs">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>$title</title>
          <style>
            :root { color-scheme: light dark; font-family: system-ui, sans-serif; }
            body { margin: 0; padding: 20px; display: grid; gap: 12px; }
            button { min-height: 48px; padding: 12px 16px; border-radius: 12px; border: 0; background: #0f766e; color: #fff; font: inherit; font-weight: 600; }
            pre { background: #64748b20; padding: 12px; border-radius: 10px; white-space: pre-wrap; overflow-wrap: anywhere; }
          </style>
        </head>
        <body>
          <h1>$title</h1>
          <p>Projekt připraven pro HTML APK Studio a AndroidBridge SDK 1.0.</p>
          <button id="btnCaps">Ověřit Bridge Capabilities</button>
          <pre id="out">Čekám na akci…</pre>
          <script>
            document.getElementById('btnCaps').onclick = async () => {
              const out = document.getElementById('out');
              try {
                await AndroidBridge.ready();
                out.textContent = JSON.stringify(await AndroidBridge.device.getCapabilities(), null, 2);
              } catch (e) {
                out.textContent = `${'$'}{e.code || 'ERROR'}: ${'$'}{e.message}`;
              }
            };
          </script>
        </body>
        </html>
    """.trimIndent()
}
