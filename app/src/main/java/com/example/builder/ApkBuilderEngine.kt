package com.example.builder

import android.content.Context
import android.content.pm.PackageManager
import android.os.StatFs
import com.example.model.BRIDGE_CONTRACT_VERSION
import com.example.model.BuildArtifactRecord
import com.example.model.BuildStatus
import com.example.model.ConfigValidator
import com.example.model.ProjectSourceMode
import com.example.model.RuntimeConfig
import com.example.model.STUDIO_APPLICATION_ID
import com.example.model.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

enum class BuildStage(val labelCs: String) {
    PREFLIGHT("Kontrola šablony a konfigurace"),
    PREPARE_WORKSPACE("Příprava projektových souborů a ikon"),
    PATCH_MANIFEST("Úprava binárního AndroidManifest.xml"),
    WRITE_ALIGNED_APK("Zápis a zarovnání APK archivu"),
    SIGN_AND_VERIFY("Podpis v2/v3 a bezpečnostní verifikace"),
    COMPLETED("Hotovo a ověřeno"),
    CANCELLED("Zrušeno uživatelem"),
    FAILED("Sestavení selhalo")
}

data class BuildProgress(
    val stage: BuildStage,
    val fraction: Float,
    val detail: String,
    val artifact: BuildArtifactRecord? = null,
    val errorMessage: String? = null
)

data class UpdateConflictAssessment(
    val hasConflict: Boolean,
    val warnings: List<String>,
    val blockingReason: String?
)

/**
 * Complete offline APK builder pipeline.
 * Runs exclusively on Dispatchers.IO, supports cancellation and cleanup,
 * verifies signature and manifest post-signing, and atomically publishes verified APKs.
 */
class ApkBuilderEngine(
    private val context: Context,
    private val keyVault: KeyVaultManager
) {

    private val builtApksDir = File(context.filesDir, "built_apks").apply { mkdirs() }

    fun assessUpdateConflict(
        project: StudioProject,
        existingArtifacts: List<BuildArtifactRecord>,
        selectedKeySha256: String?
    ): UpdateConflictAssessment {
        val prevSamePkg = existingArtifacts
            .filter { it.status == BuildStatus.VERIFIED && it.packageName == project.config.packageName }
            .maxByOrNull { it.createdAtEpochMs }
            ?: return UpdateConflictAssessment(false, emptyList(), null)

        val warnings = mutableListOf<String>()
        var blocking: String? = null

        if (selectedKeySha256 != null && prevSamePkg.signerSha256 != selectedKeySha256) {
            blocking = "Konflikt podpisového klíče! Balíček '${project.config.packageName}' byl dříve podepsán jiným certifikátem " +
                "(${prevSamePkg.signerSha256.take(12)}…). Android odmítne aktualizaci při odlišném podpisu."
            warnings.add(blocking)
        }
        if (project.config.versionCode <= prevSamePkg.versionCode) {
            warnings.add(
                "versionCode (${project.config.versionCode}) není vyšší než u předchozího buildu (${prevSamePkg.versionCode}). " +
                    "Pro aktualizaci aplikace na telefonu zvyšte versionCode."
            )
        }
        return UpdateConflictAssessment(
            hasConflict = blocking != null || warnings.isNotEmpty(),
            warnings = warnings,
            blockingReason = blocking
        )
    }

    fun buildApk(
        project: StudioProject,
        projectWwwDir: File,
        templateOverride: File? = null,
        existingArtifacts: List<BuildArtifactRecord> = emptyList(),
        allowSignerConflictOverride: Boolean = false,
        cancelFlag: AtomicBoolean = AtomicBoolean(false)
    ): Flow<BuildProgress> = flow {
        val buildId = UUID.randomUUID().toString()
        val workspaceDir = File(context.cacheDir, "apk_build_$buildId").apply { mkdirs() }
        val diagLog = StringBuilder()

        fun logLine(msg: String) {
            diagLog.appendLine(msg)
        }

        try {
            emit(BuildProgress(BuildStage.PREFLIGHT, 0.05f, "Kontroluji konfiguraci a šablonu…"))
            val validationErrors = ConfigValidator.validate(project.config)
            if (validationErrors.isNotEmpty()) {
                throw IllegalArgumentException(validationErrors.joinToString("\n"))
            }

            val templateFile = if (templateOverride != null) {
                val check = TemplatePreflight.validateTemplateApk(context, templateOverride, "Vybraná šablona", false)
                if (!check.isReady) throw IllegalStateException(check.issues.joinToString("\n"))
                check.templateFile!!
            } else {
                val preflight = TemplatePreflight.inspectActiveTemplate(context)
                if (!preflight.isReady || preflight.templateFile == null) {
                    throw IllegalStateException(preflight.issues.joinToString("\n"))
                }
                preflight.templateFile
            }
            logLine("Šablona: ${templateFile.name} (${templateFile.length()} B)")

            // Key check / auto-provision
            val keyRecord = project.config.signingKeyId?.let { keyVault.getKeyById(it) }
                ?: keyVault.generateProjectKey(
                    displayName = "Klíč pro ${project.config.appLabel}",
                    commonName = project.config.appLabel
                )
            logLine("Podpisový klíč: ${keyRecord.alias} (${keyRecord.sha256Fingerprint.take(16)}…)")

            if (!allowSignerConflictOverride) {
                val conflict = assessUpdateConflict(project, existingArtifacts, keyRecord.sha256Fingerprint)
                if (conflict.blockingReason != null) {
                    throw IllegalStateException(conflict.blockingReason)
                }
            }

            // Disk space check
            val requiredBytes = templateFile.length() * 2L + 16L * 1024L * 1024L
            val stat = StatFs(workspaceDir.absolutePath)
            if (stat.availableBytes < requiredBytes) {
                throw IllegalStateException("Nedostatek volného místa v interním úložišti.")
            }

            if (cancelFlag.get()) throw InterruptedException("Zrušeno uživatelem")

            // Stage 2: Prepare www/ files, content hash, runtime_config.json, and icons
            emit(BuildProgress(BuildStage.PREPARE_WORKSPACE, 0.22f, "Připravuji webové soubory a adaptivní ikony…"))
            val wwwAdditions = linkedMapOf<String, () -> InputStream>()
            val contentDigest = MessageDigest.getInstance("SHA-256")

            if (project.config.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                val canonicalRoot = projectWwwDir.canonicalFile
                if (!canonicalRoot.exists() || !canonicalRoot.isDirectory) {
                    throw IllegalStateException("Složka projektu neexistuje.")
                }
                val entryFile = File(canonicalRoot, project.config.entrypoint).canonicalFile
                if (!entryFile.exists() || !entryFile.path.startsWith(canonicalRoot.path + File.separator)) {
                    throw IllegalStateException("Vstupní soubor '${project.config.entrypoint}' nebyl nalezen.")
                }

                val collected = collectProjectFilesSafely(canonicalRoot)
                for ((relPath, file) in collected) {
                    if (cancelFlag.get()) throw InterruptedException("Zrušeno uživatelem")
                    if (relPath == "android-bridge.js" || relPath == "android-bridge.d.ts") continue
                    contentDigest.update(relPath.toByteArray(Charsets.UTF_8))
                    contentDigest.update(file.readBytes())
                    wwwAdditions["assets/www/$relPath"] = { FileInputStream(file) }
                }

                if (project.config.bridgeEnabled) {
                    val bridgeBytes = context.assets.open("bridge/android-bridge.js").use { it.readBytes() }
                    contentDigest.update(bridgeBytes)
                    wwwAdditions["assets/www/android-bridge.js"] = { ByteArrayInputStream(bridgeBytes) }
                }
                logLine("Zabaleno webových souborů: ${wwwAdditions.size}")
            } else {
                contentDigest.update(project.config.remoteUrl.toByteArray(Charsets.UTF_8))
                logLine("Režim vzdálené URL (bez Bridge): ${project.config.remoteUrl}")
            }

            val contentSha = contentDigest.digest().joinToString("") { "%02x".format(it) }
            val runtimeConfig = RuntimeConfig(
                mode = "runtime",
                configVersion = 1,
                bridgeContractVersion = BRIDGE_CONTRACT_VERSION,
                projectId = project.id,
                appLabel = project.config.appLabel,
                packageName = project.config.packageName,
                versionCode = project.config.versionCode,
                versionName = project.config.versionName,
                sourceMode = project.config.sourceMode,
                entrypoint = project.config.entrypoint,
                remoteUrl = project.config.remoteUrl,
                bridgeEnabled = project.config.bridgeEnabled && project.config.sourceMode == ProjectSourceMode.LOCAL_HTML,
                enabledModules = if (project.config.bridgeEnabled && project.config.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                    project.config.enabledModules
                } else {
                    emptySet()
                },
                allFilesAccess = project.config.allFilesAccess,
                safEnabled = project.config.safEnabled,
                internetEnabled = project.config.internetEnabled || project.config.sourceMode == ProjectSourceMode.REMOTE_URL,
                allowedHttpsHosts = project.config.allowedHttpsHosts,
                allowCleartextHttp = project.config.allowCleartextHttp,
                allowLanAccess = project.config.allowLanAccess,
                jsEnabled = project.config.jsEnabled,
                domStorageEnabled = project.config.domStorageEnabled,
                cookiesEnabled = project.config.cookiesEnabled,
                zoomEnabled = project.config.zoomEnabled,
                edgeToEdge = project.config.edgeToEdge,
                fullscreen = project.config.fullscreen,
                statusBar = project.config.statusBar,
                navigationBar = project.config.navigationBar,
                orientation = project.config.orientation,
                keepScreenOn = project.config.keepScreenOn,
                contentSha256 = contentSha
            )
            val runtimeJsonBytes = runtimeConfig.toJson().toByteArray(Charsets.UTF_8)
            wwwAdditions["assets/runtime_config.json"] = { ByteArrayInputStream(runtimeJsonBytes) }

            val iconSet = IconGenerator.generateIconSet(
                preset = project.config.iconPreset,
                accentHex = project.config.iconAccentHex,
                customPngBase64 = project.config.customIconBase64Png
            )

            if (cancelFlag.get()) throw InterruptedException("Zrušeno uživatelem")

            // Stage 3: Patch binary AndroidManifest.xml and icon PNG entries
            emit(BuildProgress(BuildStage.PATCH_MANIFEST, 0.38f, "Přepisuji binární AndroidManifest.xml a oprávnění…"))
            val replacements = linkedMapOf<String, ByteArray>()
            val requiredPermissions = ConfigValidator.computeRequiredPermissions(project.config)
            val stripPermissions = setOf(
                "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.VIBRATE"
            )

            ZipFile(templateFile).use { zf ->
                val manifestBytes = zf.getInputStream(zf.getEntry("AndroidManifest.xml")).use { it.readBytes() }
                val patchedManifest = AxmlEditor.patchManifest(
                    manifestBytes,
                    AxmlEditor.ManifestPatch(
                        targetPackage = project.config.packageName,
                        appLabel = project.config.appLabel,
                        versionCode = project.config.versionCode,
                        versionName = project.config.versionName,
                        screenOrientation = when (project.config.orientation) {
                            com.example.model.OrientationMode.PORTRAIT -> "portrait"
                            com.example.model.OrientationMode.LANDSCAPE -> "landscape"
                            com.example.model.OrientationMode.AUTO -> "unspecified"
                        },
                        usesCleartextTraffic = project.config.allowCleartextHttp,
                        requiredPermissions = requiredPermissions,
                        stripPermissions = stripPermissions
                    )
                )
                replacements["AndroidManifest.xml"] = patchedManifest

                // Replace adaptive & legacy icon PNG entries dynamically by suffix
                val entries = zf.entries().toList()
                for (entry in entries) {
                    val name = entry.name
                    when {
                        name.endsWith("/ic_launcher_bg_bitmap.png") -> replacements[name] = iconSet.adaptiveBgPng
                        name.endsWith("/ic_launcher_fg_bitmap.png") -> replacements[name] = iconSet.adaptiveFgPng
                        name.endsWith("/ic_launcher.png") -> {
                            iconSet.legacySquarePngs.entries.firstOrNull { (density, _) ->
                                name.contains("mipmap-$density")
                            }?.value?.let { replacements[name] = it }
                        }
                        name.endsWith("/ic_launcher_round.png") -> {
                            iconSet.legacyRoundPngs.entries.firstOrNull { (density, _) ->
                                name.contains("mipmap-$density")
                            }?.value?.let { replacements[name] = it }
                        }
                    }
                }
            }
            logLine("Deklarovaná oprávnění (${requiredPermissions.size}): ${requiredPermissions.joinToString().ifEmpty { "žádná" }}")

            if (cancelFlag.get()) throw InterruptedException("Zrušeno uživatelem")

            // Stage 4: Write aligned unsigned APK
            emit(BuildProgress(BuildStage.WRITE_ALIGNED_APK, 0.55f, "Sestavuji a zarovnávám APK archiv…"))
            val unsignedAlignedApk = File(workspaceDir, "unsigned-aligned.apk")
            ApkZipAligner.writeAlignedApk(
                templateApk = templateFile,
                outputUnsignedApk = unsignedAlignedApk,
                replacements = replacements,
                additions = wwwAdditions,
                skipPredicate = { name ->
                    (name.startsWith("META-INF/") && (
                        name.endsWith(".SF") || name.endsWith(".RSA") ||
                            name.endsWith(".DSA") || name.endsWith(".EC") ||
                            name == "META-INF/MANIFEST.MF"
                        )) ||
                        name.startsWith("assets/studio_docs/") ||
                        name.startsWith("assets/examples/") ||
                        name.startsWith("assets/www/") ||
                        name == "assets/runtime_config.json"
                },
                onEntryWritten = null,
                isCancelled = { cancelFlag.get() }
            )

            if (!ApkZipAligner.verifyAlignment(unsignedAlignedApk)) {
                throw IllegalStateException("Zarovnání APK selhalo.")
            }
            logLine("Zarovnané ne-podepsané APK: ${unsignedAlignedApk.length()} B")

            if (cancelFlag.get()) throw InterruptedException("Zrušeno uživatelem")

            // Stage 5: Sign v2/v3 and verify strictly
            emit(BuildProgress(BuildStage.SIGN_AND_VERIFY, 0.80f, "Podepisuji APK (v2/v3) a ověřuji integritu…"))
            val signedTempApk = File(workspaceDir, "signed.apk")
            val (p12Bytes, p12Pass) = keyVault.loadForSigning(keyRecord.id)
            try {
                ApkSigningManager.signApk(
                    alignedUnsignedApk = unsignedAlignedApk,
                    signedApk = signedTempApk,
                    pkcs12Bytes = p12Bytes,
                    alias = keyRecord.alias,
                    password = p12Pass,
                    minSdkVersion = 30
                )
            } finally {
                p12Pass.fill('\u0000')
                p12Bytes.fill(0)
            }

            val verify = ApkSigningManager.verifyApk(signedTempApk, minSdkVersion = 30)
            if (!verify.verified) {
                throw IllegalStateException("Ověření podpisu selhalo: ${verify.errors.joinToString()}")
            }
            if (verify.signerSha256 != keyRecord.sha256Fingerprint) {
                throw IllegalStateException("Fingerprint podpisu v APK neodpovídá zvolenému klíči.")
            }

            // Post-signing structural & security audit
            val verifiedPerms: List<String>
            ZipFile(signedTempApk).use { zf ->
                val manifestEntry = zf.getEntry("AndroidManifest.xml")
                    ?: throw IllegalStateException("Ve výsledném APK chybí AndroidManifest.xml.")
                val parsed = AxmlEditor.inspect(zf.getInputStream(manifestEntry).use { it.readBytes() })
                if (parsed.packageName != project.config.packageName) {
                    throw IllegalStateException("Package name v APK neodpovídá konfiguraci.")
                }
                if (parsed.permissions.contains("android.permission.REQUEST_INSTALL_PACKAGES")) {
                    throw IllegalStateException("Bezpečnostní chyba: Studio oprávnění REQUEST_INSTALL_PACKAGES zůstalo v manifestu.")
                }
                if (parsed.packageName == STUDIO_APPLICATION_ID) {
                    throw IllegalStateException("Výsledné APK nesmí sdílet package name Studia.")
                }
                if (parsed.authorities.size != parsed.authorities.distinct().size ||
                    parsed.authorities.any { it.startsWith("$STUDIO_APPLICATION_ID.") }
                ) {
                    throw IllegalStateException("Chyba manifestu: duplicitní nebo cizí provider authorities (${parsed.authorities}).")
                }
                if (parsed.definedPermissions.any { it.startsWith("$STUDIO_APPLICATION_ID.") }) {
                    throw IllegalStateException("Chyba manifestu: zůstalo oprávnění vázané na balíček Studia.")
                }
                verifiedPerms = parsed.permissions

                val rtEntry = zf.getEntry("assets/runtime_config.json")
                    ?: throw IllegalStateException("Ve výsledném APK chybí runtime_config.json.")
                val rtParsed = RuntimeConfig.parseStrict(zf.getInputStream(rtEntry).use { it.readBytes().decodeToString() })
                if (rtParsed.isFailure) {
                    throw IllegalStateException("Neplatný runtime_config.json v APK: ${rtParsed.exceptionOrNull()?.message}")
                }

                val entriesList = zf.entries().toList().map { it.name }
                if (entriesList.any { it.endsWith(".p12") || it.endsWith(".jks") || it.endsWith(".vault") }) {
                    throw IllegalStateException("Bezpečnostní chyba: v APK byl detekován soubor klíče!")
                }
            }

            // Optional PackageManager check (may return null in headless JVM, real check on Android)
            val pmInfo = runCatching {
                context.packageManager.getPackageArchiveInfo(
                    signedTempApk.absolutePath,
                    PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES
                )
            }.getOrNull()
            if (pmInfo != null && pmInfo.packageName != project.config.packageName) {
                throw IllegalStateException("PackageManager odmítl výsledné APK (${pmInfo.packageName}).")
            }

            val apkSha256 = sha256File(signedTempApk)
            val finalName = "${project.config.packageName}_v${project.config.versionCode}_${buildId.take(6)}.apk"
            val finalFile = File(builtApksDir, finalName)
            val publishTmp = File(builtApksDir, "$finalName.tmp")
            signedTempApk.copyTo(publishTmp, overwrite = true)
            if (!publishTmp.renameTo(finalFile)) {
                publishTmp.copyTo(finalFile, overwrite = true)
                publishTmp.delete()
            }

            logLine("Verifikace podpisu: PASS (v1=${verify.v1Verified}, v2=${verify.v2Verified}, v3=${verify.v3Verified})")
            logLine("APK SHA-256: $apkSha256")
            logLine("Velikost APK: ${finalFile.length()} B")

            val artifact = BuildArtifactRecord(
                id = buildId,
                projectId = project.id,
                projectName = project.name,
                appLabel = project.config.appLabel,
                packageName = project.config.packageName,
                versionCode = project.config.versionCode,
                versionName = project.config.versionName,
                apkSizeBytes = finalFile.length(),
                apkSha256 = apkSha256,
                signerSha256 = verify.signerSha256,
                permissions = verifiedPerms,
                status = BuildStatus.VERIFIED,
                createdAtEpochMs = System.currentTimeMillis(),
                apkPath = finalFile.absolutePath,
                diagnostics = diagLog.toString().trim()
            )
            emit(BuildProgress(BuildStage.COMPLETED, 1f, "APK sestaveno, podepsáno a ověřeno.", artifact = artifact))
        } catch (ce: InterruptedException) {
            logLine("Sestavení zrušeno uživatelem.")
            emit(
                BuildProgress(
                    stage = BuildStage.CANCELLED,
                    fraction = 0f,
                    detail = "Sestavení bylo zrušeno a dočasné soubory uklizeny.",
                    errorMessage = ce.message
                )
            )
        } catch (t: Throwable) {
            logLine("Chyba: ${t.message}")
            val failedArtifact = BuildArtifactRecord(
                id = buildId,
                projectId = project.id,
                projectName = project.name,
                appLabel = project.config.appLabel,
                packageName = project.config.packageName,
                versionCode = project.config.versionCode,
                versionName = project.config.versionName,
                apkSizeBytes = 0L,
                apkSha256 = "",
                signerSha256 = "",
                permissions = emptyList(),
                status = BuildStatus.FAILED,
                createdAtEpochMs = System.currentTimeMillis(),
                apkPath = null,
                diagnostics = diagLog.toString().trim()
            )
            emit(
                BuildProgress(
                    stage = BuildStage.FAILED,
                    fraction = 0f,
                    detail = t.message ?: "Neznámá chyba sestavení.",
                    artifact = failedArtifact,
                    errorMessage = t.message ?: "Neznámá chyba"
                )
            )
        } finally {
            workspaceDir.deleteRecursively()
        }
    }.flowOn(Dispatchers.IO)

    private fun collectProjectFilesSafely(rootCanonical: File): List<Pair<String, File>> {
        val out = mutableListOf<Pair<String, File>>()
        val rootPath = rootCanonical.toPath()

        fun walk(dir: File) {
            val children = dir.listFiles()?.sortedBy { it.name } ?: return
            for (child in children) {
                val childPath = child.toPath()
                if (Files.isSymbolicLink(childPath)) {
                    throw SecurityException("Projekt obsahuje nepovolený symlink: ${child.name}")
                }
                val canonical = child.canonicalFile
                if (!canonical.toPath().startsWith(rootPath)) {
                    throw SecurityException("Detekován pokus o únik mimo kořen projektu: ${child.name}")
                }
                if (canonical.isDirectory) {
                    walk(canonical)
                } else if (canonical.isFile) {
                    val rel = rootPath.relativize(canonical.toPath()).toString().replace('\\', '/')
                    out.add(rel to canonical)
                }
            }
        }
        walk(rootCanonical)
        return out
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
