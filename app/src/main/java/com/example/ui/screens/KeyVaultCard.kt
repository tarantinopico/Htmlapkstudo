package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.builder.ApkSigningManager
import com.example.model.SigningKeyRecord
import com.example.ui.components.ApkActionHelper
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyVaultCard(
    keys: List<SigningKeyRecord>,
    onGenerateKey: (displayName: String, commonName: String, algo: ApkSigningManager.KeyAlgorithm) -> Unit,
    onExportBackup: (keyId: String, password: String, outUri: Uri) -> Unit,
    onImportBackup: (uri: Uri, password: String, displayName: String?) -> Unit,
    onDeleteKey: (keyId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showGenDialog by remember { mutableStateOf(false) }
    var exportKeyTarget by remember { mutableStateOf<SigningKeyRecord?>(null) }
    var exportPassword by remember { mutableStateOf("") }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var deleteTarget by remember { mutableStateOf<SigningKeyRecord?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val k = exportKeyTarget
        val pw = exportPassword
        exportKeyTarget = null
        exportPassword = ""
        if (uri != null && k != null && pw.length >= 6) {
            onExportBackup(k.id, pw, uri)
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingImportUri = uri
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Trezor podpisových klíčů (${keys.size})", style = MaterialTheme.typography.titleMedium)
                }
            }
            Text(
                "Privátní klíče jsou šifrovány v interním trezoru (AndroidKeyStore AES-GCM) a nikdy se nekopírují do výsledného APK.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showGenDialog = true },
                    modifier = Modifier.testTag("vault_generate_key_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nový klíč")
                }
                OutlinedButton(
                    onClick = { importPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.testTag("vault_import_key_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import .studiokey / .p12")
                }
            }

            keys.forEachIndexed { idx, key ->
                if (idx > 0) HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(key.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${key.algorithm} · ${key.sha256Fingerprint.take(18)}…",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Platnost do ${ApkActionHelper.formatDate(key.expiresAtEpochMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row {
                        IconButton(onClick = { exportKeyTarget = key }) {
                            Icon(Icons.Rounded.Backup, contentDescription = "Zálohovat klíč")
                        }
                        IconButton(onClick = { deleteTarget = key }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Smazat klíč", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (showGenDialog) {
        var displayName by remember { mutableStateOf("Release klíč") }
        var cn by remember { mutableStateOf("HTML APK Studio") }
        var algo by remember { mutableStateOf(ApkSigningManager.KeyAlgorithm.RSA_2048) }
        AlertDialog(
            onDismissRequest = { showGenDialog = false },
            title = { Text("Vygenerovat podpisový klíč") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Název klíče v trezoru") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = cn,
                        onValueChange = { cn = it },
                        label = { Text("Vlastník certifikátu (CN)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = algo == ApkSigningManager.KeyAlgorithm.RSA_2048,
                            onClick = { algo = ApkSigningManager.KeyAlgorithm.RSA_2048 },
                            label = { Text("RSA 2048") }
                        )
                        FilterChip(
                            selected = algo == ApkSigningManager.KeyAlgorithm.ECDSA_P256,
                            onClick = { algo = ApkSigningManager.KeyAlgorithm.ECDSA_P256 },
                            label = { Text("ECDSA P-256") }
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onGenerateKey(displayName, cn, algo)
                    showGenDialog = false
                }) { Text("Vygenerovat") }
            },
            dismissButton = {
                TextButton(onClick = { showGenDialog = false }) { Text("Zrušit") }
            }
        )
    }

    exportKeyTarget?.let { target ->
        var pw by remember(target) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { exportKeyTarget = null },
            title = { Text("Šifrovaná záloha klíče") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zadejte heslo (min. 6 znaků) pro zašifrování exportovaného souboru '${target.displayName}'.")
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it },
                        label = { Text("Heslo zálohy") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pw.length >= 6,
                    onClick = {
                        exportPassword = pw
                        exportBackupLauncher.launch("${target.alias}.studiokey")
                    }
                ) { Text("Uložit zálohu") }
            },
            dismissButton = {
                TextButton(onClick = { exportKeyTarget = null }) { Text("Zrušit") }
            }
        )
    }

    pendingImportUri?.let { uri ->
        var pw by remember(uri) { mutableStateOf("") }
        var name by remember(uri) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("Importovat klíč (.studiokey / .p12)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Volitelný název klíče") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it },
                        label = { Text("Heslo zálohy / PKCS12") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onImportBackup(uri, pw, name.ifBlank { null })
                    pendingImportUri = null
                }) { Text("Importovat") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("Zrušit") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Smazat podpisový klíč?") },
            text = {
                Text("Varování: Bez tohoto klíče (${target.sha256Fingerprint.take(12)}…) již nebude možné podepsat aktualizace existujících aplikací.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteKey(target.id)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Smazat klíč") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Zrušit") }
            }
        )
    }
}
