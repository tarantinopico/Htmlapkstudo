package com.example.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.builder.TemplatePreflight
import com.example.model.StudioSettings
import com.example.model.ThemePreference
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: StudioSettings,
    preflight: TemplatePreflight.PreflightResult?,
    onUpdateSettings: (StudioSettings) -> Unit,
    onImportTemplate: (Uri) -> Unit,
    onClearImportedTemplate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val templatePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportTemplate(uri)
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
                Card {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Vzhled aplikace", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemePreference.entries.forEach { pref ->
                                FilterChip(
                                    selected = settings.themePreference == pref,
                                    onClick = { onUpdateSettings(settings.copy(themePreference = pref)) },
                                    label = { Text(pref.labelCs) },
                                    modifier = Modifier.testTag("settings_theme_${pref.wire}")
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Material You dynamické barvy", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Přebírá barvy tapety systému (Android 12+)"
                                    else "Dostupné od Androidu 12 (nyní aktivní výchozí paleta)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.dynamicColors,
                                onCheckedChange = { onUpdateSettings(settings.copy(dynamicColors = it)) },
                                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            )
                        }
                    }
                }

                Card {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Editor a Náhled", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Velikost písma editoru: ${settings.editorFontSizeSp} sp", style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = settings.editorFontSizeSp.toFloat(),
                            onValueChange = { onUpdateSettings(settings.copy(editorFontSizeSp = it.roundToInt().coerceIn(11, 24))) },
                            valueRange = 11f..24f,
                            steps = 12
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Povolit deklarované moduly v Náhledu", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Pokud je vypnuto, běží náhled projektu ve striktním sandboxu bez citlivých Bridge modulů.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.previewAllowDeclaredModules,
                                onCheckedChange = { onUpdateSettings(settings.copy(previewAllowDeclaredModules = it)) }
                            )
                        }
                    }
                }

                Card {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Offline Runtime šablona", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = preflight?.templateSourceLabel ?: "Načítám stav šablony…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                templatePicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                            }) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Importovat univerzální APK")
                            }
                            OutlinedButton(onClick = onClearImportedTemplate) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Výchozí")
                            }
                        }
                    }
                }

                Card {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Bezpečnost a izolace", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "• Výsledná APK neobsahují podpisové klíče Studia, zdrojové projekty ani oprávnění REQUEST_INSTALL_PACKAGES.\n" +
                                "• Bridge v náhledu i výsledném APK běží výhradně nad lokálním původem přes WebMessageListener.\n" +
                                "• Vzdálený URL režim má AndroidBridge trvale vypnutý.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
