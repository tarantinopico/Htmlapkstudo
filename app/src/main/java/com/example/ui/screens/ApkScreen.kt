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
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.builder.ApkSigningManager
import com.example.builder.BuildStage
import com.example.builder.TemplatePreflight
import com.example.model.BuildArtifactRecord
import com.example.model.BuildStatus
import com.example.model.ConfigValidator
import com.example.model.SigningKeyRecord
import com.example.model.StudioProject
import com.example.ui.BuildUiState
import com.example.ui.components.ApkActionHelper
import com.example.ui.components.ProjectIconPreview
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusVerifiedGreen
import com.example.ui.theme.StatusWarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApkScreen(
    project: StudioProject?,
    preflight: TemplatePreflight.PreflightResult?,
    buildState: BuildUiState,
    artifacts: List<BuildArtifactRecord>,
    signingKeys: List<SigningKeyRecord>,
    onStartBuild: (allowSignerConflictOverride: Boolean) -> Unit,
    onCancelBuild: () -> Unit,
    onExportArtifactSaf: (BuildArtifactRecord, Uri) -> Unit,
    onDeleteArtifact: (String) -> Unit,
    onGenerateKey: (String, String, ApkSigningManager.KeyAlgorithm) -> Unit,
    onExportKeyBackup: (String, String, Uri) -> Unit,
    onImportKeyBackup: (Uri, String, String?) -> Unit,
    onDeleteKey: (String) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingSafArtifact by remember { mutableStateOf<BuildArtifactRecord?>(null) }
    var deleteArtifactTarget by remember { mutableStateOf<BuildArtifactRecord?>(null) }
    var showSignerConflictDialog by remember { mutableStateOf(false) }

    val safExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val art = pendingSafArtifact
        pendingSafArtifact = null
        if (uri != null && art != null) onExportArtifactSaf(art, uri)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Target project build trigger card
                Card {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (project == null) {
                            Text("Vyberte projekt ke sestavení.", style = MaterialTheme.typography.titleMedium)
                        } else {
                            val cfgErrors = remember(project) { ConfigValidator.validate(project.config) }
                            val conflict = buildState.conflictAssessment
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ProjectIconPreview(
                                    preset = project.config.iconPreset,
                                    accentHex = project.config.iconAccentHex,
                                    customBase64Png = project.config.customIconBase64Png,
                                    size = 48.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(project.config.appLabel, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${project.config.packageName} · v${project.config.versionName} (${project.config.versionCode})",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (cfgErrors.isNotEmpty()) {
                                cfgErrors.forEach { err ->
                                    Text("• $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            if (conflict != null && conflict.hasConflict) {
                                conflict.warnings.forEach { w ->
                                    Text("⚠ $w", style = MaterialTheme.typography.bodySmall, color = StatusWarningAmber)
                                }
                            }

                            if (buildState.isBuilding) {
                                val prog = buildState.progress
                                LinearProgressIndicator(
                                    progress = { prog?.fraction ?: 0.05f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = prog?.detail ?: "Sestavuji APK…",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(onClick = onCancelBuild, modifier = Modifier.testTag("apk_cancel_build_button")) {
                                        Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Zrušit")
                                    }
                                }
                            } else {
                                Button(
                                    onClick = {
                                        if (conflict?.blockingReason != null) {
                                            showSignerConflictDialog = true
                                        } else {
                                            onStartBuild(false)
                                        }
                                    },
                                    enabled = preflight?.isReady == true && cfgErrors.isEmpty(),
                                    modifier = Modifier.fillMaxWidth().testTag("apk_build_button")
                                ) {
                                    Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Sestavit a podepsat APK offline")
                                }
                            }
                        }
                    }
                }

                // Latest build diagnostics or Verified result card
                val latest = buildState.latestArtifact
                val progress = buildState.progress
                if (progress?.stage == BuildStage.FAILED) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Sestavení selhalo", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(progress.errorMessage ?: "Neznámá chyba", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
                if (latest != null && latest.status == BuildStatus.VERIFIED) {
                    VerifiedApkCard(
                        artifact = latest,
                        isPrimaryResult = true,
                        onInstall = { latest.apkPath?.let { ApkActionHelper.installApk(context, it, onMessage) } },
                        onShare = { latest.apkPath?.let { ApkActionHelper.shareApk(context, it, latest.appLabel, onMessage) } },
                        onExportSaf = {
                            pendingSafArtifact = latest
                            safExportLauncher.launch("${latest.packageName}-v${latest.versionCode}.apk")
                        },
                        onDelete = { deleteArtifactTarget = latest }
                    )
                }

                KeyVaultCard(
                    keys = signingKeys,
                    onGenerateKey = onGenerateKey,
                    onExportBackup = onExportKeyBackup,
                    onImportBackup = onImportKeyBackup,
                    onDeleteKey = onDeleteKey
                )

                Text("Historie buildů (${artifacts.size})", style = MaterialTheme.typography.titleMedium)
            }
        }

        items(artifacts, key = { it.id }) { art ->
            Column(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
                VerifiedApkCard(
                    artifact = art,
                    isPrimaryResult = false,
                    onInstall = { art.apkPath?.let { ApkActionHelper.installApk(context, it, onMessage) } },
                    onShare = { art.apkPath?.let { ApkActionHelper.shareApk(context, it, art.appLabel, onMessage) } },
                    onExportSaf = {
                        pendingSafArtifact = art
                        safExportLauncher.launch("${art.packageName}-v${art.versionCode}.apk")
                    },
                    onDelete = { deleteArtifactTarget = art }
                )
            }
        }
    }

    if (showSignerConflictDialog) {
        AlertDialog(
            onDismissRequest = { showSignerConflictDialog = false },
            title = { Text("Odlišný podpisový klíč") },
            text = {
                Text(buildState.conflictAssessment?.blockingReason ?: "Balíček byl dříve podepsán jiným klíčem. Android vyžaduje odinstalaci předchozí verze před instalací nové.")
            },
            confirmButton = {
                Button(onClick = {
                    showSignerConflictDialog = false
                    onStartBuild(true)
                }) { Text("Přesto sestavit") }
            },
            dismissButton = {
                TextButton(onClick = { showSignerConflictDialog = false }) { Text("Zrušit") }
            }
        )
    }

    deleteArtifactTarget?.let { art ->
        AlertDialog(
            onDismissRequest = { deleteArtifactTarget = null },
            title = { Text("Smazat sestavené APK?") },
            text = { Text("Odstranit '${art.appLabel}' (${art.packageName} v${art.versionCode}) z historie a úložiště?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteArtifact(art.id)
                        deleteArtifactTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Smazat") }
            },
            dismissButton = {
                TextButton(onClick = { deleteArtifactTarget = null }) { Text("Zrušit") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VerifiedApkCard(
    artifact: BuildArtifactRecord,
    isPrimaryResult: Boolean,
    onInstall: () -> Unit,
    onShare: () -> Unit,
    onExportSaf: () -> Unit,
    onDelete: () -> Unit
) {
    val ok = artifact.status == BuildStatus.VERIFIED
    var showDiag by remember { mutableStateOf(false) }

    Card(
        colors = if (isPrimaryResult && ok) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
        } else CardDefaults.cardColors()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (ok) StatusVerifiedGreen else StatusErrorRed
                    )
                    Column {
                        Text(artifact.appLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${artifact.packageName} · v${artifact.versionName} (${artifact.versionCode})",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = if (ok) "OVĚŘENO" else artifact.status.name,
                    containerColor = (if (ok) StatusVerifiedGreen else StatusErrorRed).copy(alpha = 0.16f),
                    contentColor = if (ok) StatusVerifiedGreen else StatusErrorRed
                )
            }

            if (ok) {
                Text(
                    "Velikost: ${ApkActionHelper.formatBytes(artifact.apkSizeBytes)} · ${ApkActionHelper.formatDate(artifact.createdAtEpochMs)}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "APK SHA-256: ${artifact.apkSha256.take(24)}…\nPodpis SHA-256: ${artifact.signerSha256.take(24)}…",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Oprávnění: " + if (artifact.permissions.isEmpty()) "žádná" else artifact.permissions.joinToString { it.substringAfterLast('.') },
                    style = MaterialTheme.typography.bodySmall
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onInstall, modifier = Modifier.testTag("apk_install_${artifact.id}")) {
                        Icon(Icons.Rounded.InstallMobile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Instalovat")
                    }
                    OutlinedButton(onClick = onShare, modifier = Modifier.testTag("apk_share_${artifact.id}")) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sdílet")
                    }
                    OutlinedButton(onClick = onExportSaf, modifier = Modifier.testTag("apk_export_${artifact.id}")) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export SAF")
                    }
                    OutlinedButton(onClick = { showDiag = !showDiag }) {
                        Text(if (showDiag) "Skrýt log" else "Diagnostika")
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Smazat", modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                Text(artifact.diagnostics, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (showDiag && artifact.diagnostics.isNotBlank()) {
                Text(
                    text = artifact.diagnostics,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
