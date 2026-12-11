package com.example.builder

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import com.example.model.BRIDGE_CONTRACT_VERSION
import com.example.model.STUDIO_APPLICATION_ID
import java.io.File
import java.util.zip.ZipFile

/**
 * Verifies the APK template source before offline APK building.
 * Prefers a complete standalone APK from applicationInfo.sourceDir, strictly detects
 * split APK installations (App Bundle), and allows importing/verifying a standalone
 * universal APK from the same Studio build.
 */
object TemplatePreflight {

    data class PreflightResult(
        val isReady: Boolean,
        val isSplitInstall: Boolean,
        val templateFile: File?,
        val templateSourceLabel: String,
        val templateVersionCode: Int?,
        val templateVersionName: String?,
        val bridgeVersion: String,
        val entryCount: Int,
        val templateSizeBytes: Long,
        val issues: List<String>
    )

    private fun importedTemplateFile(context: Context): File {
        val dir = File(context.noBackupFilesDir, "template_cache").apply { mkdirs() }
        return File(dir, "universal_template.apk")
    }

    fun inspectActiveTemplate(context: Context): PreflightResult {
        val appInfo = context.applicationInfo
        val isSplit = !appInfo.splitNames.isNullOrEmpty() || !appInfo.splitSourceDirs.isNullOrEmpty()

        val imported = importedTemplateFile(context)
        if (imported.exists()) {
            val importedRes = validateTemplateApk(context, imported, "Importovaná univerzální šablona", isSplit)
            if (importedRes.isReady) {
                return importedRes
            }
        }

        if (isSplit) {
            return PreflightResult(
                isReady = false,
                isSplitInstall = true,
                templateFile = null,
                templateSourceLabel = "Split instalace (App Bundle)",
                templateVersionCode = null,
                templateVersionName = null,
                bridgeVersion = BRIDGE_CONTRACT_VERSION,
                entryCount = 0,
                templateSizeBytes = 0L,
                issues = listOf(
                    "Studio bylo nainstalováno jako split APK (${appInfo.splitNames?.joinToString() ?: "split"}). " +
                        "Základní split neobsahuje kompletní zdroje/ABI pro samostatné offline APK. " +
                        "Naimportujte ověřenou univerzální (standalone) APK šablonu ze stejného buildu."
                )
            )
        }

        val sourceApk = File(appInfo.sourceDir)
        return validateTemplateApk(context, sourceApk, "Vestavěná samostatná šablona (sourceDir)", false)
    }

    fun importUniversalTemplate(context: Context, uri: Uri): PreflightResult {
        val target = importedTemplateFile(context)
        val tmp = File(target.parentFile, "universal_template.tmp")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().buffered().use { out ->
                    input.copyTo(out, 64 * 1024)
                }
            } ?: error("Nelze otevřít vybraný APK soubor.")

            val check = validateTemplateApk(context, tmp, "Importovaná univerzální šablona", isSplitInstall = false)
            if (!check.isReady) {
                tmp.delete()
                return check
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return validateTemplateApk(context, target, "Importovaná univerzální šablona", isSplitInstall = false)
        } catch (t: Throwable) {
            tmp.delete()
            return PreflightResult(
                isReady = false,
                isSplitInstall = false,
                templateFile = null,
                templateSourceLabel = "Import selhal",
                templateVersionCode = null,
                templateVersionName = null,
                bridgeVersion = BRIDGE_CONTRACT_VERSION,
                entryCount = 0,
                templateSizeBytes = 0L,
                issues = listOf(t.message ?: "Neplatná APK šablona.")
            )
        }
    }

    fun clearImportedTemplate(context: Context) {
        importedTemplateFile(context).delete()
    }

    fun validateTemplateApk(
        context: Context,
        apkFile: File,
        sourceLabel: String,
        isSplitInstall: Boolean
    ): PreflightResult {
        val issues = mutableListOf<String>()
        if (!apkFile.exists() || !apkFile.canRead()) {
            issues.add("Šablona APK není čitelná: ${apkFile.absolutePath}")
            return PreflightResult(
                isReady = false,
                isSplitInstall = isSplitInstall,
                templateFile = null,
                templateSourceLabel = sourceLabel,
                templateVersionCode = null,
                templateVersionName = null,
                bridgeVersion = BRIDGE_CONTRACT_VERSION,
                entryCount = 0,
                templateSizeBytes = 0L,
                issues = issues
            )
        }

        var entryCount = 0
        var versionCode: Int? = null
        var versionName: String? = null

        try {
            ZipFile(apkFile).use { zf ->
                val entries = zf.entries().toList()
                entryCount = entries.size
                val names = entries.map { it.name }.toHashSet()

                if ("AndroidManifest.xml" !in names) issues.add("Chybí AndroidManifest.xml.")
                if ("resources.arsc" !in names) issues.add("Chybí resources.arsc.")
                if (names.none { it.startsWith("classes") && it.endsWith(".dex") }) {
                    issues.add("Chybí DEX bajtkód (classes.dex).")
                }
                if ("assets/bridge/android-bridge.js" !in names) {
                    issues.add("Chybí assets/bridge/android-bridge.js.")
                }
                if ("assets/runtime_config.json" in names) {
                    issues.add("Vybrané APK je již vyexportovaný Runtime, nikoli čistá Studio šablona.")
                }
                if (names.none { it.endsWith("/ic_launcher.png") }) {
                    issues.add("Chybí legacy PNG ikony (ic_launcher.png).")
                }

                val manifestEntry = zf.getEntry("AndroidManifest.xml")
                if (manifestEntry != null) {
                    val manifestBytes = zf.getInputStream(manifestEntry).use { it.readBytes() }
                    val parsed = AxmlEditor.inspect(manifestBytes)
                    versionCode = parsed.versionCode
                    versionName = parsed.versionName
                    if (parsed.packageName != STUDIO_APPLICATION_ID) {
                        issues.add("Šablona má nekompatibilní packageName '${parsed.packageName}' (očekáváno '$STUDIO_APPLICATION_ID').")
                    }
                    if (parsed.componentClasses.none { it == "com.example.MainActivity" || it == ".MainActivity" }) {
                        issues.add("V manifestu šablony chybí MainActivity.")
                    }
                    if (parsed.authorities.none { it.endsWith(".fileprovider") }) {
                        issues.add("V manifestu šablony chybí FileProvider.")
                    }
                }
            }

            // Also verify signature of imported template if it's external
            if (sourceLabel.startsWith("Importovaná")) {
                val verify = ApkSigningManager.verifyApk(apkFile, minSdkVersion = 30)
                if (!verify.verified) {
                    issues.add("Importovaná šablona nemá platný APK podpis (${verify.errors.joinToString()}).")
                }
            }

            // Check PackageManager archive parse on real device
            val pkgInfo = runCatching {
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_ACTIVITIES)
            }.getOrNull()
            if (pkgInfo != null && pkgInfo.packageName != STUDIO_APPLICATION_ID) {
                issues.add("PackageManager hlásí neshodu balíčku: ${pkgInfo.packageName}")
            }
        } catch (t: Throwable) {
            issues.add("Chyba při čtení šablony: ${t.message}")
        }

        return PreflightResult(
            isReady = issues.isEmpty(),
            isSplitInstall = isSplitInstall,
            templateFile = if (issues.isEmpty()) apkFile else null,
            templateSourceLabel = sourceLabel,
            templateVersionCode = versionCode,
            templateVersionName = versionName,
            bridgeVersion = BRIDGE_CONTRACT_VERSION,
            entryCount = entryCount,
            templateSizeBytes = apkFile.length(),
            issues = issues
        )
    }
}
