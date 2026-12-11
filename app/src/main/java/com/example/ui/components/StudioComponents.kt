package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.model.IconPreset
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectIconPreview(
    preset: IconPreset,
    accentHex: String,
    customBase64Png: String?,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val accent = remember(accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(accentHex.trim())) }
            .getOrElse { Color(0xFF0F766E) }
    }
    val darker = remember(accent) {
        Color(
            red = (accent.red * 0.68f).coerceIn(0f, 1f),
            green = (accent.green * 0.68f).coerceIn(0f, 1f),
            blue = (accent.blue * 0.68f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }
    val customBitmap = remember(preset, customBase64Png) {
        if (preset == IconPreset.CUSTOM_PNG && !customBase64Png.isNullOrBlank()) {
            runCatching {
                val bytes = Base64.decode(customBase64Png, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        } else null
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f))
            .background(Brush.linearGradient(listOf(accent, darker), Offset.Zero, Offset(120f, 120f))),
        contentAlignment = Alignment.Center
    ) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = "Ikona projektu",
                modifier = Modifier.fillMaxSize().padding(size * 0.12f),
                contentScale = ContentScale.Fit
            )
        } else {
            val iconVec = when (preset) {
                IconPreset.STUDIO_CODE, IconPreset.CUSTOM_PNG -> Icons.Rounded.Code
                IconPreset.FILE_MANAGER -> Icons.Rounded.Folder
                IconPreset.TERMINAL -> Icons.Rounded.Terminal
                IconPreset.GLOBE -> Icons.Rounded.Public
                IconPreset.BOLT -> Icons.Rounded.Bolt
            }
            Icon(
                imageVector = iconVec,
                contentDescription = preset.labelCs,
                tint = Color.White,
                modifier = Modifier.size(size * 0.54f)
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun CreateProjectDialog(
    title: String,
    initialName: String = "",
    showUrlField: Boolean = false,
    showHtmlField: Boolean = false,
    confirmLabel: String = "Vytvořit",
    onDismiss: () -> Unit,
    onConfirm: (name: String, extraText: String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var extra by remember { mutableStateOf(if (showUrlField) "https://" else "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Název projektu") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_project_name_input")
                )
                if (showUrlField) {
                    OutlinedTextField(
                        value = extra,
                        onValueChange = { extra = it },
                        label = { Text("HTTPS URL adresa webu") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("dialog_project_url_input")
                    )
                    Text(
                        "Poznámka: Vzdálený web běží bez přístupu k AndroidBridge SDK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showHtmlField) {
                    OutlinedTextField(
                        value = extra,
                        onValueChange = { extra = it },
                        label = { Text("HTML kód (vložte ze schránky)") },
                        minLines = 5,
                        maxLines = 9,
                        modifier = Modifier.fillMaxWidth().testTag("dialog_project_html_input")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim().ifBlank { "Nový projekt" }, extra) },
                modifier = Modifier.testTag("dialog_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Zrušit") }
        }
    )
}

object ApkActionHelper {

    fun installApk(context: Context, apkPath: String, onMessage: (String) -> Unit) {
        val file = File(apkPath)
        if (!file.exists()) {
            onMessage("Soubor APK nebyl nalezen.")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            onMessage("Povolte nejprve instalaci z neznámých zdrojů pro HTML APK Studio.")
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permIntent) }
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { onMessage("Nelze spustit instalátor: ${it.message}") }
    }

    fun shareApk(context: Context, apkPath: String, appLabel: String, onMessage: (String) -> Unit) {
        val file = File(apkPath)
        if (!file.exists()) {
            onMessage("Soubor APK nebyl nalezen.")
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$appLabel.apk")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Sdílet APK: $appLabel"))
        }.onFailure {
            onMessage("Sdílení selhalo: ${it.message}")
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kib = bytes / 1024.0
        if (kib < 1024) return String.format(Locale.US, "%.1f KiB", kib)
        val mib = kib / 1024.0
        return String.format(Locale.US, "%.2f MiB", mib)
    }

    fun formatDate(epochMs: Long): String {
        return SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(epochMs))
    }
}
