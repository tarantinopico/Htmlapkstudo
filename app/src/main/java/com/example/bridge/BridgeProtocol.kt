package com.example.bridge

import android.net.Uri
import com.example.model.BridgeModule
import com.example.model.OrientationMode
import com.example.model.SystemBarConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class BridgeErrorCode(val wire: String) {
    NOT_READY("NOT_READY"),
    NOT_SUPPORTED("NOT_SUPPORTED"),
    MODULE_DISABLED("MODULE_DISABLED"),
    PERMISSION_DENIED("PERMISSION_DENIED"),
    ACCESS_DENIED("ACCESS_DENIED"),
    INVALID_ARGUMENT("INVALID_ARGUMENT"),
    NOT_FOUND("NOT_FOUND"),
    ALREADY_EXISTS("ALREADY_EXISTS"),
    NOT_DIRECTORY("NOT_DIRECTORY"),
    IS_DIRECTORY("IS_DIRECTORY"),
    TOO_LARGE("TOO_LARGE"),
    NO_SPACE("NO_SPACE"),
    CANCELLED("CANCELLED"),
    TIMEOUT("TIMEOUT"),
    NETWORK_ERROR("NETWORK_ERROR"),
    TLS_ERROR("TLS_ERROR"),
    IO_ERROR("IO_ERROR"),
    PARTIAL_FAILURE("PARTIAL_FAILURE"),
    BUSY("BUSY"),
    INTERNAL_ERROR("INTERNAL_ERROR")
}

class BridgeException(
    val code: BridgeErrorCode,
    override val message: String,
    val details: Any? = null
) : Exception(message)

object BridgeLimits {
    const val MAX_BINARY_BYTES = 1 * 1024 * 1024 // 1 MiB
    const val MAX_TEXT_BYTES = 1 * 1024 * 1024 // 1 MiB
    const val MAX_HTTP_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MiB
    const val MAX_ZIP_ENTRIES = 10_000
    const val MAX_ZIP_EXPANDED_BYTES = 512L * 1024L * 1024L // 512 MiB
    const val MAX_RPC_MESSAGE_CHARS = 2 * 1024 * 1024
    const val MAX_PREF_KEY_LEN = 128
    const val MAX_PREF_VALUE_BYTES = 64 * 1024
    const val MAX_PREF_TOTAL_BYTES = 2 * 1024 * 1024
}

data class BridgePolicy(
    val mode: String, // "runtime" or "preview"
    val appLabel: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val bridgeEnabled: Boolean,
    val enabledModules: Set<BridgeModule>,
    val allFilesAccess: Boolean,
    val safEnabled: Boolean,
    val internetEnabled: Boolean,
    val allowedHttpsHosts: List<String>,
    val allowCleartextHttp: Boolean,
    val allowLanAccess: Boolean,
    val sandboxAppDataDir: File,
    val preferencesFile: File,
    val forbiddenRoots: List<File>
)

data class InsetsSnapshot(
    val top: Int,
    val right: Int,
    val bottom: Int,
    val left: Int,
    val imeBottom: Int,
    val edgeToEdge: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("top", top)
        put("right", right)
        put("bottom", bottom)
        put("left", left)
        put("imeBottom", imeBottom)
        put("edgeToEdge", edgeToEdge)
    }
}

interface BridgeHostCallbacks {
    suspend fun launchFilePicker(mimeTypes: List<String>, multiple: Boolean, persist: Boolean): List<Uri>
    suspend fun launchDirectoryPicker(persist: Boolean): Uri?
    suspend fun requestAllFilesPermission(): Boolean
    fun openAppSettings(): Boolean
    fun openExternalFile(uri: Uri, mimeType: String?): Boolean
    fun shareFiles(uris: List<Uri>): Boolean
    fun shareText(text: String, title: String?): Boolean
    suspend fun showAlert(title: String?, message: String, button: String): Boolean
    suspend fun showConfirm(title: String?, message: String, positive: String, negative: String): Boolean
    suspend fun showPrompt(title: String?, message: String, defaultValue: String, positive: String, negative: String): String?
    suspend fun confirmDelete(targetName: String, recursive: Boolean): Boolean
    suspend fun confirmOverwrite(targetName: String): Boolean
    suspend fun confirmUpload(host: String, fileName: String, sizeBytes: Long): Boolean
    fun updateStatusBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?)
    fun updateNavigationBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?)
    fun setFullscreen(enabled: Boolean)
    fun setEdgeToEdge(enabled: Boolean)
    fun getInsets(): InsetsSnapshot
    fun setOrientation(mode: OrientationMode)
    fun setBrightness(value: Float?)
    fun keepAwake(enabled: Boolean)
    fun setBackHandlerEnabled(enabled: Boolean)
    fun performDefaultBack()
    fun exitApp()
    fun registerContentMedia(token: String, ref: String, mimeType: String, sizeBytes: Long?)
    fun revokeContentMedia(token: String): Boolean
}

object JsonCodec {
    fun toJsonValue(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is JSONObject, is JSONArray, is Boolean, is Number, is String -> value
        is Map<*, *> -> JSONObject().apply {
            for ((k, v) in value) {
                if (k != null) put(k.toString(), toJsonValue(v))
            }
        }
        is Iterable<*> -> JSONArray().apply {
            for (item in value) put(toJsonValue(item))
        }
        else -> value.toString()
    }
}
