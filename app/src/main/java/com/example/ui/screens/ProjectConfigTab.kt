package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.BridgeModule
import com.example.model.ConfigValidator
import com.example.model.IconPreset
import com.example.model.OrientationMode
import com.example.model.PackageNameValidator
import com.example.model.ProjectBuildConfig
import com.example.model.ProjectSourceMode
import com.example.model.SigningKeyRecord
import com.example.model.StudioProject
import com.example.ui.components.ProjectIconPreview
import com.example.ui.theme.JetBrainsMonoFamily

private val ICON_ACCENTS = listOf(
    "#0F766E",
    "#2563EB",
    "#4F46E5",
    "#7C3AED",
    "#B45309",
    "#DC2626",
    "#059669",
    "#334155"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectConfigTab(
    project: StudioProject,
    signingKeys: List<SigningKeyRecord>,
    onUpdateConfig: ((ProjectBuildConfig) -> ProjectBuildConfig) -> Unit,
    onPickCustomIcon: (Uri) -> Unit,
    onGoToBuild: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cfg = project.config
    val validationErrors = remember(cfg) { ConfigValidator.validate(cfg) }
    val computedPermissions = remember(cfg) { ConfigValidator.computeRequiredPermissions(cfg) }
    var hostsDraft by remember(project.id, cfg.allowedHttpsHosts) {
        mutableStateOf(cfg.allowedHttpsHosts.joinToString(", "))
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onPickCustomIcon(uri)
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
                if (validationErrors.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Upravte konfiguraci před sestavením:", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            validationErrors.forEach { err ->
                                Text("• $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }

                // 1. Identity & Package
                ConfigSectionCard(title = "Identita a verze APK") {
                    OutlinedTextField(
                        value = cfg.appLabel,
                        onValueChange = { v -> onUpdateConfig { it.copy(appLabel = v.take(30)) } },
                        label = { Text("Název aplikace na ploše (max 30 znaků)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("config_app_label_input")
                    )
                    OutlinedTextField(
                        value = cfg.packageName,
                        onValueChange = { v -> onUpdateConfig { it.copy(packageName = v.trim()) } },
                        label = { Text("Package name (applicationId)") },
                        singleLine = true,
                        trailingIcon = {
                            OutlinedButton(
                                onClick = {
                                    val generated = PackageNameValidator.sanitizeSlug(cfg.appLabel) + ".${project.id.take(4)}"
                                    onUpdateConfig { it.copy(packageName = generated) }
                                },
                                modifier = Modifier.padding(end = 6.dp)
                            ) {
                                Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Vygenerovat", modifier = Modifier.size(16.dp))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("config_package_name_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = cfg.versionCode.toString(),
                            onValueChange = { raw ->
                                raw.toIntOrNull()?.let { vc -> onUpdateConfig { it.copy(versionCode = vc.coerceAtLeast(1)) } }
                            },
                            label = { Text("versionCode") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { onUpdateConfig { it.copy(versionCode = it.versionCode + 1) } },
                            modifier = Modifier.align(Alignment.CenterVertically)
                        ) { Text("+1") }
                        OutlinedTextField(
                            value = cfg.versionName,
                            onValueChange = { v -> onUpdateConfig { it.copy(versionName = v.trim()) } },
                            label = { Text("versionName") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 2. Source mode
                ConfigSectionCard(title = "Režim zdroje") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = cfg.sourceMode == ProjectSourceMode.LOCAL_HTML,
                            onClick = { onUpdateConfig { it.copy(sourceMode = ProjectSourceMode.LOCAL_HTML) } },
                            label = { Text("Lokální HTML projekt") }
                        )
                        FilterChip(
                            selected = cfg.sourceMode == ProjectSourceMode.REMOTE_URL,
                            onClick = {
                                onUpdateConfig {
                                    it.copy(
                                        sourceMode = ProjectSourceMode.REMOTE_URL,
                                        bridgeEnabled = false,
                                        enabledModules = emptySet(),
                                        internetEnabled = true
                                    )
                                }
                            },
                            label = { Text("Vzdálená URL (bez Bridge)") }
                        )
                    }
                    if (cfg.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                        OutlinedTextField(
                            value = cfg.entrypoint,
                            onValueChange = { v -> onUpdateConfig { it.copy(entrypoint = v.trim()) } },
                            label = { Text("Vstupní HTML soubor (entrypoint)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = cfg.remoteUrl,
                            onValueChange = { v -> onUpdateConfig { it.copy(remoteUrl = v.trim()) } },
                            label = { Text("URL vzdáleného webu (https://…)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 3. Adaptive Icon Studio
                ConfigSectionCard(title = "Adaptivní a legacy ikona") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ProjectIconPreview(
                            preset = cfg.iconPreset,
                            accentHex = cfg.iconAccentHex,
                            customBase64Png = cfg.customIconBase64Png,
                            size = 64.dp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Vzhled ikony v launcheru Androidu", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(
                                onClick = {
                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                modifier = Modifier.testTag("config_pick_custom_icon_button")
                            ) {
                                Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Vybrat vlastní PNG (Photo Picker)")
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = cfg.iconPreset == preset,
                                onClick = { onUpdateConfig { it.copy(iconPreset = preset) } },
                                label = { Text(preset.labelCs) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ICON_ACCENTS.forEach { hex ->
                            val c = Color(android.graphics.Color.parseColor(hex))
                            val sel = cfg.iconAccentHex.equals(hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(
                                        width = if (sel) 3.dp else 1.dp,
                                        color = if (sel) MaterialTheme.colorScheme.onSurface else Color.White.copy(alpha = 0.4f),
                                        shape = CircleShape
                                    )
                                    .clickable { onUpdateConfig { it.copy(iconAccentHex = hex) } }
                            )
                        }
                    }
                }

                // 4. Bridge SDK 1.0 & Storage
                if (cfg.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                    ConfigSectionCard(title = "AndroidBridge SDK 1.0 a oprávnění") {
                        SwitchRow(
                            title = "Povolit AndroidBridge SDK 1.0",
                            subtitle = "Injektuje window.AndroidBridge pouze do lokálních stránek",
                            checked = cfg.bridgeEnabled,
                            onCheckedChange = { b -> onUpdateConfig { it.copy(bridgeEnabled = b) } },
                            testTag = "config_bridge_switch"
                        )
                        if (cfg.bridgeEnabled) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    onUpdateConfig {
                                        it.copy(enabledModules = setOf(BridgeModule.FILES, BridgeModule.PERMISSIONS, BridgeModule.EVENTS))
                                    }
                                }) { Text("Preset: Správce souborů") }
                                OutlinedButton(onClick = {
                                    onUpdateConfig { it.copy(enabledModules = BridgeModule.entries.toSet()) }
                                }) { Text("Zapnout vše") }
                                OutlinedButton(onClick = {
                                    onUpdateConfig { it.copy(enabledModules = emptySet(), allFilesAccess = false) }
                                }) { Text("Vypnout vše") }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                BridgeModule.entries.forEach { mod ->
                                    val enabled = mod in cfg.enabledModules
                                    FilterChip(
                                        selected = enabled,
                                        onClick = {
                                            onUpdateConfig { cur ->
                                                val next = cur.enabledModules.toMutableSet()
                                                if (enabled) next.remove(mod) else next.add(mod)
                                                cur.copy(
                                                    enabledModules = next,
                                                    allFilesAccess = if (BridgeModule.FILES !in next) false else cur.allFilesAccess
                                                )
                                            }
                                        },
                                        label = { Text(mod.id, fontFamily = JetBrainsMonoFamily) }
                                    )
                                }
                            }
                            if (BridgeModule.FILES in cfg.enabledModules) {
                                SwitchRow(
                                    title = "All files access (MANAGE_EXTERNAL_STORAGE)",
                                    subtitle = "Pro plnohodnotného správce souborů mimo SAF složky",
                                    checked = cfg.allFilesAccess,
                                    onCheckedChange = { b -> onUpdateConfig { it.copy(allFilesAccess = b) } }
                                )
                                SwitchRow(
                                    title = "Storage Access Framework (SAF)",
                                    subtitle = "Výběr složek na SD kartě / USB přes systémový picker",
                                    checked = cfg.safEnabled,
                                    onCheckedChange = { b -> onUpdateConfig { it.copy(safEnabled = b) } }
                                )
                            }
                        }
                    }
                }

                // 5. Window, System Bars & WebView
                ConfigSectionCard(title = "Okno, systémové lišty a WebView") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrientationMode.entries.forEach { mode ->
                            FilterChip(
                                selected = cfg.orientation == mode,
                                onClick = { onUpdateConfig { it.copy(orientation = mode) } },
                                label = { Text(mode.labelCs) }
                            )
                        }
                    }
                    SwitchRow(
                        title = "Edge-to-Edge režim",
                        subtitle = "Výchozí je standardní status bar + navigace s insets",
                        checked = cfg.edgeToEdge,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(edgeToEdge = b) } }
                    )
                    SwitchRow(
                        title = "Celoobrazovkový režim (Fullscreen)",
                        subtitle = "Skryje systémové lišty při spuštění",
                        checked = cfg.fullscreen,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(fullscreen = b) } }
                    )
                    SwitchRow(
                        title = "Tmavé ikony stavové lišty",
                        subtitle = "Vhodné pro světlé pozadí aplikace",
                        checked = cfg.statusBar.darkIcons,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(statusBar = it.statusBar.copy(darkIcons = b)) } }
                    )
                    SwitchRow(
                        title = "Nechat displej zapnutý (Keep screen on)",
                        subtitle = null,
                        checked = cfg.keepScreenOn,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(keepScreenOn = b) } }
                    )
                    SwitchRow(
                        title = "JavaScript & DOM Storage / IndexedDB",
                        subtitle = "Umožňuje lokální ukládání stavu webové aplikace",
                        checked = cfg.jsEnabled && cfg.domStorageEnabled,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(jsEnabled = b, domStorageEnabled = b) } }
                    )
                }

                // 6. Network Security
                ConfigSectionCard(title = "Síť a HTTP Bridge") {
                    SwitchRow(
                        title = "Povolit připojení k internetu (INTERNET)",
                        subtitle = "Nativní HTTP modul i vzdálené zdroje",
                        checked = cfg.internetEnabled,
                        onCheckedChange = { b -> onUpdateConfig { it.copy(internetEnabled = b) } }
                    )
                    if (cfg.internetEnabled) {
                        OutlinedTextField(
                            value = hostsDraft,
                            onValueChange = { txt ->
                                hostsDraft = txt
                                val list = txt.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                onUpdateConfig { it.copy(allowedHttpsHosts = list) }
                            },
                            label = { Text("Povolené HTTPS hosty (čárkou oddělené, např. api.github.com)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        SwitchRow(
                            title = "Opt-in: Povolit nešifrované HTTP",
                            subtitle = "Výchozí politika povoluje pouze HTTPS",
                            checked = cfg.allowCleartextHttp,
                            onCheckedChange = { b -> onUpdateConfig { it.copy(allowCleartextHttp = b) } }
                        )
                        SwitchRow(
                            title = "Opt-in: Přístup k lokální síti (LAN / SSRF výjimka)",
                            subtitle = "Výchozí politika blokuje 127.0.0.1 a privátní rozsahy",
                            checked = cfg.allowLanAccess,
                            onCheckedChange = { b -> onUpdateConfig { it.copy(allowLanAccess = b) } }
                        )
                    }
                }

                // 7. Signing Key & Permission Audit
                ConfigSectionCard(title = "Podpisový klíč a výsledná oprávnění") {
                    if (signingKeys.isEmpty()) {
                        Text("Při sestavení se automaticky vytvoří dedikovaný PKCS12 klíč v trezoru.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            signingKeys.forEach { k ->
                                FilterChip(
                                    selected = cfg.signingKeyId == k.id,
                                    onClick = { onUpdateConfig { it.copy(signingKeyId = k.id) } },
                                    label = { Text("${k.displayName} (${k.sha256Fingerprint.take(8)}…)") }
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Náhled oprávnění v AndroidManifest.xml:", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = if (computedPermissions.isEmpty()) "Žádná zvláštní oprávnění (100% izolovaný offline běh)"
                        else computedPermissions.joinToString("\n") { "• $it" },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = onGoToBuild,
                        enabled = validationErrors.isEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("config_go_to_build_button")
                    ) {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Přejít k sestavení APK")
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}
