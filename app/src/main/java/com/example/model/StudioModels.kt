package com.example.model

import org.json.JSONArray
import org.json.JSONObject

const val STUDIO_APPLICATION_ID = "com.aistudio.htmlapkstudio.vkmqrx"
const val BRIDGE_CONTRACT_VERSION = "1.0.0"

enum class BridgeModule(val id: String, val displayNameCs: String) {
    FILES("files", "Soubory (files)"),
    PERMISSIONS("permissions", "Oprávnění (permissions)"),
    HAPTICS("haptics", "Vibrace (haptics)"),
    CLIPBOARD("clipboard", "Schránka (clipboard)"),
    HTTP("http", "Síť HTTP (http)"),
    DEVICE("device", "Zařízení (device)"),
    SYSTEM_UI("systemUI", "Systémové lišty (systemUI)"),
    APP("app", "Aplikace (app)"),
    SHARE("share", "Sdílení (share)"),
    PREFERENCES("preferences", "Nastavení (preferences)"),
    DIALOG("dialog", "Dialogy (dialog)"),
    SCREEN("screen", "Obrazovka (screen)"),
    EVENTS("events", "Události (events)");

    companion object {
        fun fromId(id: String): BridgeModule? = entries.firstOrNull { it.id == id }
    }
}

enum class ProjectSourceMode(val wire: String) {
    LOCAL_HTML("local"),
    REMOTE_URL("url");

    companion object {
        fun fromWire(wire: String): ProjectSourceMode =
            entries.firstOrNull { it.wire == wire } ?: LOCAL_HTML
    }
}

enum class OrientationMode(val wire: String, val labelCs: String) {
    AUTO("auto", "Automatická"),
    PORTRAIT("portrait", "Na výšku"),
    LANDSCAPE("landscape", "Na šířku");

    companion object {
        fun fromWire(wire: String): OrientationMode =
            entries.firstOrNull { it.wire == wire } ?: AUTO
    }
}

enum class IconPreset(val id: String, val labelCs: String) {
    STUDIO_CODE("studio_code", "Kód </>"),
    FILE_MANAGER("file_manager", "Správce složek"),
    TERMINAL("terminal", "Konzole >_"),
    GLOBE("globe", "Web & Síť"),
    BOLT("bolt", "Nástroj"),
    CUSTOM_PNG("custom_png", "Vlastní PNG");

    companion object {
        fun fromId(id: String): IconPreset = entries.firstOrNull { it.id == id } ?: STUDIO_CODE
    }
}

data class SystemBarConfig(
    val visible: Boolean = true,
    val color: String = "#00000000",
    val darkIcons: Boolean = false
)

data class ProjectBuildConfig(
    val appLabel: String,
    val packageName: String,
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val sourceMode: ProjectSourceMode = ProjectSourceMode.LOCAL_HTML,
    val entrypoint: String = "index.html",
    val remoteUrl: String = "",
    val bridgeEnabled: Boolean = true,
    val enabledModules: Set<BridgeModule> = setOf(
        BridgeModule.FILES,
        BridgeModule.PERMISSIONS,
        BridgeModule.EVENTS
    ),
    val allFilesAccess: Boolean = false,
    val safEnabled: Boolean = true,
    val internetEnabled: Boolean = false,
    val allowedHttpsHosts: List<String> = emptyList(),
    val allowCleartextHttp: Boolean = false,
    val allowLanAccess: Boolean = false,
    val jsEnabled: Boolean = true,
    val domStorageEnabled: Boolean = true,
    val cookiesEnabled: Boolean = false,
    val zoomEnabled: Boolean = false,
    val edgeToEdge: Boolean = false,
    val fullscreen: Boolean = false,
    val statusBar: SystemBarConfig = SystemBarConfig(visible = true, color = "#00000000", darkIcons = false),
    val navigationBar: SystemBarConfig = SystemBarConfig(visible = true, color = "#00000000", darkIcons = false),
    val orientation: OrientationMode = OrientationMode.AUTO,
    val keepScreenOn: Boolean = false,
    val iconPreset: IconPreset = IconPreset.FILE_MANAGER,
    val iconAccentHex: String = "#0F766E",
    val customIconBase64Png: String? = null,
    val signingKeyId: String? = null
)

data class StudioProject(
    val id: String,
    val name: String,
    val updatedAtEpochMs: Long,
    val isSample: Boolean = false,
    val config: ProjectBuildConfig
)

data class SigningKeyRecord(
    val id: String,
    val alias: String,
    val displayName: String,
    val subjectDn: String,
    val sha256Fingerprint: String,
    val algorithm: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val vaultFileName: String
)

enum class BuildStatus {
    VERIFIED,
    FAILED,
    CANCELLED
}

data class BuildArtifactRecord(
    val id: String,
    val projectId: String,
    val projectName: String,
    val appLabel: String,
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val apkSizeBytes: Long,
    val apkSha256: String,
    val signerSha256: String,
    val permissions: List<String>,
    val status: BuildStatus,
    val createdAtEpochMs: Long,
    val apkPath: String?,
    val diagnostics: String
)

enum class ThemePreference(val wire: String, val labelCs: String) {
    SYSTEM("system", "Dle systému"),
    LIGHT("light", "Světlý"),
    DARK("dark", "Tmavý");

    companion object {
        fun fromWire(wire: String): ThemePreference = entries.firstOrNull { it.wire == wire } ?: SYSTEM
    }
}

data class StudioSettings(
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val dynamicColors: Boolean = true,
    val editorFontSizeSp: Int = 14,
    val previewAllowDeclaredModules: Boolean = false
)

data class RuntimeConfig(
    val mode: String,
    val configVersion: Int,
    val bridgeContractVersion: String,
    val projectId: String,
    val appLabel: String,
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val sourceMode: ProjectSourceMode,
    val entrypoint: String,
    val remoteUrl: String,
    val bridgeEnabled: Boolean,
    val enabledModules: Set<BridgeModule>,
    val allFilesAccess: Boolean,
    val safEnabled: Boolean,
    val internetEnabled: Boolean,
    val allowedHttpsHosts: List<String>,
    val allowCleartextHttp: Boolean,
    val allowLanAccess: Boolean,
    val jsEnabled: Boolean,
    val domStorageEnabled: Boolean,
    val cookiesEnabled: Boolean,
    val zoomEnabled: Boolean,
    val edgeToEdge: Boolean,
    val fullscreen: Boolean,
    val statusBar: SystemBarConfig,
    val navigationBar: SystemBarConfig,
    val orientation: OrientationMode,
    val keepScreenOn: Boolean,
    val contentSha256: String
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("mode", mode)
        obj.put("configVersion", configVersion)
        obj.put("bridgeContractVersion", bridgeContractVersion)
        obj.put("projectId", projectId)
        obj.put("appLabel", appLabel)
        obj.put("packageName", packageName)
        obj.put("versionCode", versionCode)
        obj.put("versionName", versionName)
        obj.put("sourceMode", sourceMode.wire)
        obj.put("entrypoint", entrypoint)
        obj.put("remoteUrl", remoteUrl)
        obj.put("bridgeEnabled", bridgeEnabled)
        obj.put("enabledModules", JSONArray(enabledModules.map { it.id }.sorted()))
        obj.put("allFilesAccess", allFilesAccess)
        obj.put("safEnabled", safEnabled)
        obj.put("internetEnabled", internetEnabled)
        obj.put("allowedHttpsHosts", JSONArray(allowedHttpsHosts))
        obj.put("allowCleartextHttp", allowCleartextHttp)
        obj.put("allowLanAccess", allowLanAccess)
        obj.put("jsEnabled", jsEnabled)
        obj.put("domStorageEnabled", domStorageEnabled)
        obj.put("cookiesEnabled", cookiesEnabled)
        obj.put("zoomEnabled", zoomEnabled)
        obj.put("edgeToEdge", edgeToEdge)
        obj.put("fullscreen", fullscreen)
        obj.put("statusBar", barToJson(statusBar))
        obj.put("navigationBar", barToJson(navigationBar))
        obj.put("orientation", orientation.wire)
        obj.put("keepScreenOn", keepScreenOn)
        obj.put("contentSha256", contentSha256)
        return obj.toString(2)
    }

    private fun barToJson(bar: SystemBarConfig): JSONObject = JSONObject().apply {
        put("visible", bar.visible)
        put("color", bar.color)
        put("darkIcons", bar.darkIcons)
    }

    companion object {
        fun parseStrict(raw: String): Result<RuntimeConfig> = runCatching {
            val obj = JSONObject(raw)
            val mode = obj.getString("mode")
            require(mode == "runtime") { "Neplatný režim konfigurace: $mode" }
            val cfgVersion = obj.getInt("configVersion")
            require(cfgVersion == 1) { "Nepodporovaná verze runtime konfigurace: $cfgVersion" }
            val contract = obj.getString("bridgeContractVersion")
            require(contract == BRIDGE_CONTRACT_VERSION) { "Nekompatibilní verze Bridge kontraktu: $contract" }

            val sourceMode = ProjectSourceMode.fromWire(obj.getString("sourceMode"))
            val bridgeEnabled = obj.getBoolean("bridgeEnabled")
            if (sourceMode == ProjectSourceMode.REMOTE_URL && bridgeEnabled) {
                error("Bezpečnostní chyba: vzdálený URL režim nesmí aktivovat AndroidBridge.")
            }
            val jsEnabled = obj.getBoolean("jsEnabled")
            if (bridgeEnabled && !jsEnabled) {
                error("Neplatná konfigurace: AndroidBridge vyžaduje povolený JavaScript.")
            }

            val modsArray = obj.getJSONArray("enabledModules")
            val modules = mutableSetOf<BridgeModule>()
            for (i in 0 until modsArray.length()) {
                val id = modsArray.getString(i)
                BridgeModule.fromId(id)?.let { modules.add(it) }
            }

            val hostsArray = obj.getJSONArray("allowedHttpsHosts")
            val hosts = buildList {
                for (i in 0 until hostsArray.length()) add(hostsArray.getString(i))
            }

            val packageName = obj.getString("packageName")
            require(PackageNameValidator.validate(packageName).isValid) {
                "Neplatný identifikátor balíčku v runtime konfiguraci."
            }

            val entrypoint = obj.getString("entrypoint")
            if (sourceMode == ProjectSourceMode.LOCAL_HTML) {
                require(entrypoint.isNotBlank() && !entrypoint.contains("..") && !entrypoint.startsWith("/")) {
                    "Neplatný entrypoint: $entrypoint"
                }
            }

            RuntimeConfig(
                mode = mode,
                configVersion = cfgVersion,
                bridgeContractVersion = contract,
                projectId = obj.getString("projectId"),
                appLabel = obj.getString("appLabel"),
                packageName = packageName,
                versionCode = obj.getInt("versionCode"),
                versionName = obj.getString("versionName"),
                sourceMode = sourceMode,
                entrypoint = entrypoint,
                remoteUrl = obj.optString("remoteUrl", ""),
                bridgeEnabled = bridgeEnabled,
                enabledModules = modules,
                allFilesAccess = obj.getBoolean("allFilesAccess"),
                safEnabled = obj.getBoolean("safEnabled"),
                internetEnabled = obj.getBoolean("internetEnabled"),
                allowedHttpsHosts = hosts,
                allowCleartextHttp = obj.getBoolean("allowCleartextHttp"),
                allowLanAccess = obj.getBoolean("allowLanAccess"),
                jsEnabled = jsEnabled,
                domStorageEnabled = obj.getBoolean("domStorageEnabled"),
                cookiesEnabled = obj.getBoolean("cookiesEnabled"),
                zoomEnabled = obj.getBoolean("zoomEnabled"),
                edgeToEdge = obj.getBoolean("edgeToEdge"),
                fullscreen = obj.getBoolean("fullscreen"),
                statusBar = parseBar(obj.getJSONObject("statusBar")),
                navigationBar = parseBar(obj.getJSONObject("navigationBar")),
                orientation = OrientationMode.fromWire(obj.getString("orientation")),
                keepScreenOn = obj.getBoolean("keepScreenOn"),
                contentSha256 = obj.getString("contentSha256")
            )
        }

        private fun parseBar(obj: JSONObject): SystemBarConfig = SystemBarConfig(
            visible = obj.optBoolean("visible", true),
            color = obj.optString("color", "#00000000"),
            darkIcons = obj.optBoolean("darkIcons", false)
        )
    }
}

object PackageNameValidator {
    private val JAVA_KEYWORDS = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
        "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
        "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
        "interface", "long", "native", "new", "package", "private", "protected", "public",
        "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
        "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null"
    )

    private val SEGMENT_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*$")

    data class ValidationResult(val isValid: Boolean, val errorMessage: String? = null)

    fun validate(pkg: String): ValidationResult {
        if (pkg.isBlank()) return ValidationResult(false, "Identifikátor balíčku nesmí být prázdný.")
        if (pkg.length > 128) return ValidationResult(false, "Identifikátor balíčku je příliš dlouhý (max 128 znaků).")
        if (pkg == STUDIO_APPLICATION_ID) {
            return ValidationResult(false, "Balíček nesmí být shodný s balíčkem samotného Studia.")
        }
        val segments = pkg.split('.')
        if (segments.size < 2) {
            return ValidationResult(false, "Balíček musí obsahovat alespoň dvě části oddělené tečkou (např. cz.moje.app).")
        }
        for (seg in segments) {
            if (!SEGMENT_REGEX.matches(seg)) {
                return ValidationResult(false, "Neplatný segment '$seg'. Musí začínat písmenem a obsahovat jen a-z, 0-9 nebo _.")
            }
            if (seg in JAVA_KEYWORDS) {
                return ValidationResult(false, "Segment '$seg' je vyhrazené klíčové slovo.")
            }
        }
        return ValidationResult(true)
    }

    fun sanitizeSlug(name: String): String {
        val clean = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "")
            .take(18)
            .ifBlank { "webapp" }
        val prefixed = if (clean.first().isDigit()) "app$clean" else clean
        return "com.htmlstudio.$prefixed"
    }
}

object ConfigValidator {
    fun validate(config: ProjectBuildConfig): List<String> {
        val errors = mutableListOf<String>()
        if (config.appLabel.isBlank()) {
            errors.add("Název aplikace nesmí být prázdný.")
        } else if (config.appLabel.length > 30) {
            errors.add("Název aplikace by neměl přesáhnout 30 znaků.")
        }
        val pkgRes = PackageNameValidator.validate(config.packageName)
        if (!pkgRes.isValid) {
            errors.add(pkgRes.errorMessage ?: "Neplatný package name.")
        }
        if (config.versionCode < 1) {
            errors.add("versionCode musí být kladné celé číslo (>= 1).")
        }
        if (config.versionName.isBlank()) {
            errors.add("versionName nesmí být prázdné.")
        }
        if (config.sourceMode == ProjectSourceMode.LOCAL_HTML) {
            if (config.entrypoint.isBlank() || config.entrypoint.contains("..") || config.entrypoint.startsWith("/")) {
                errors.add("Neplatný HTML entrypoint '${config.entrypoint}'.")
            }
            if (config.bridgeEnabled && !config.jsEnabled) {
                errors.add("Android Bridge vyžaduje povolený JavaScript.")
            }
            if (config.allFilesAccess && BridgeModule.FILES !in config.enabledModules) {
                errors.add("All files access vyžaduje zapnutý modul Soubory (files).")
            }
            if (BridgeModule.HTTP in config.enabledModules && !config.internetEnabled) {
                errors.add("Modul HTTP vyžaduje zapnuté oprávnění INTERNET.")
            }
            if (config.allowCleartextHttp && !config.internetEnabled) {
                errors.add("Povolení nešifrovaného HTTP vyžaduje zapnutý INTERNET.")
            }
            if (config.allowLanAccess && !config.internetEnabled) {
                errors.add("Přístup k lokální síti (LAN) vyžaduje zapnutý INTERNET.")
            }
        } else {
            val url = config.remoteUrl.trim()
            if (!url.startsWith("https://", ignoreCase = true) &&
                !(config.allowCleartextHttp && url.startsWith("http://", ignoreCase = true))
            ) {
                errors.add("Vzdálený web vyžaduje platnou adresu https:// (nebo http:// při opt-in).")
            }
            if (config.bridgeEnabled) {
                errors.add("Vzdálený URL režim nesmí mít aktivovaný Android Bridge.")
            }
            if (!config.internetEnabled) {
                errors.add("Vzdálený URL režim vyžaduje oprávnění INTERNET.")
            }
        }
        return errors
    }

    fun computeRequiredPermissions(config: ProjectBuildConfig): Set<String> {
        val perms = linkedSetOf<String>()
        val needInternet = config.sourceMode == ProjectSourceMode.REMOTE_URL ||
            config.internetEnabled
        if (needInternet) {
            perms.add("android.permission.INTERNET")
        }
        if (needInternet ||
            (config.bridgeEnabled &&
                (BridgeModule.DEVICE in config.enabledModules || BridgeModule.EVENTS in config.enabledModules))
        ) {
            perms.add("android.permission.ACCESS_NETWORK_STATE")
        }
        if (config.bridgeEnabled && BridgeModule.HAPTICS in config.enabledModules) {
            perms.add("android.permission.VIBRATE")
        }
        if (config.bridgeEnabled &&
            BridgeModule.FILES in config.enabledModules &&
            config.allFilesAccess
        ) {
            perms.add("android.permission.MANAGE_EXTERNAL_STORAGE")
        }
        return perms
    }
}
