package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.data.SdkDocsCatalog
import com.example.model.BRIDGE_CONTRACT_VERSION
import com.example.ui.theme.JetBrainsMonoFamily
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SdkScreen(
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedModule by remember { mutableStateOf("vše") }
    var showRawSpec by remember { mutableStateOf(false) }

    val modulesList = remember {
        listOf("vše") + SdkDocsCatalog.allMethods.map { it.module }.distinct()
    }
    val filteredDocs = remember(searchQuery, selectedModule) {
        val q = searchQuery.trim().lowercase()
        SdkDocsCatalog.allMethods.filter { doc ->
            (selectedModule == "vše" || doc.module == selectedModule) &&
                (q.isEmpty() ||
                    doc.signature.lowercase().contains(q) ||
                    doc.descriptionCs.lowercase().contains(q) ||
                    doc.module.lowercase().contains(q))
        }
    }

    val liveCapsJson = remember {
        val webViewPkg = runCatching { WebViewCompat.getCurrentWebViewPackage(context)?.packageName }.getOrNull() ?: "neznámý"
        val webViewVer = runCatching { WebViewCompat.getCurrentWebViewPackage(context)?.versionName }.getOrNull() ?: "neznámá"
        val hasVib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator?.hasVibrator() == true
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.hasVibrator() == true
        }
        JSONObject().apply {
            put("bridgeContractVersion", BRIDGE_CONTRACT_VERSION)
            put("androidSdkInt", Build.VERSION.SDK_INT)
            put("webMessageListenerSupported", WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            put("webViewPackage", webViewPkg)
            put("webViewVersion", webViewVer)
            put("hasVibrator", hasVib)
            put("allFilesGrantedToStudio", Environment.isExternalStorageManager())
        }.toString(2)
    }

    val exportBridgeJsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/javascript")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.assets.open("bridge/android-bridge.js").use { it.readBytes() }
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                onMessage("android-bridge.js exportován.")
            }.onFailure { onMessage("Export selhal: ${it.message}") }
        }
    }

    val exportDtsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.assets.open("bridge/android-bridge.d.ts").use { it.readBytes() }
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                onMessage("android-bridge.d.ts exportován.")
            }.onFailure { onMessage("Export selhal: ${it.message}") }
        }
    }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val md = SdkDocsCatalog.exportActualMarkdownSummary(liveCapsJson)
                context.contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray(Charsets.UTF_8)) }
                onMessage("Markdown přehled SDK exportován.")
            }.onFailure { onMessage("Export selhal: ${it.message}") }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Diagnostika zařízení a Bridge SDK $BRIDGE_CONTRACT_VERSION", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = liveCapsJson,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { exportBridgeJsLauncher.launch("android-bridge.js") }) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("android-bridge.js")
                            }
                            OutlinedButton(onClick = { exportDtsLauncher.launch("android-bridge.d.ts") }) {
                                Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("android-bridge.d.ts")
                            }
                            OutlinedButton(onClick = { exportMarkdownLauncher.launch("ANDROID_BRIDGE_SDK_SUMMARY.md") }) {
                                Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export MD")
                            }
                            Button(onClick = { showRawSpec = true }, modifier = Modifier.testTag("sdk_raw_contract_button")) {
                                Text("Normativní smlouva")
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    label = { Text("Hledat metodu nebo modul SDK") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("sdk_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    modulesList.forEach { mod ->
                        FilterChip(
                            selected = selectedModule == mod,
                            onClick = { selectedModule = mod },
                            label = { Text(mod) }
                        )
                    }
                }
            }
        }

        items(filteredDocs) { doc ->
            Card(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = doc.signature,
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("AndroidBridge snippet", doc.exampleJs))
                            onMessage("Ukázka zkopírována do schránky.")
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Kopírovat ukázku", modifier = Modifier.size(18.dp))
                        }
                    }
                    Text(
                        text = "${doc.module} → ${doc.returnType}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(doc.descriptionCs, style = MaterialTheme.typography.bodySmall)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = doc.exampleJs,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            modifier = Modifier.fillMaxWidth().padding(8.dp)
                        )
                    }
                }
            }
        }
    }

    if (showRawSpec) {
        val rawText = remember {
            runCatching {
                context.assets.open("studio_docs/03_ANDROID_BRIDGE_SDK.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrElse { "Normativní specifikace nebyla nalezena." }
        }
        AlertDialog(
            onDismissRequest = { showRawSpec = false },
            title = { Text("03_ANDROID_BRIDGE_SDK.md") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = rawText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showRawSpec = false }) { Text("Zavřít") }
            }
        )
    }
}
