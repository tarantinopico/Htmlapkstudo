package com.example.bridge

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.LocaleList
import android.os.StatFs
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewFeature
import com.example.model.BRIDGE_CONTRACT_VERSION
import com.example.model.BridgeModule
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.TimeZone

class PermissionsBridgeModule(
    private val context: Context,
    private val policy: BridgePolicy,
    private val host: BridgeHostCallbacks
) {
    private val supportedNames = setOf("MANAGE_EXTERNAL_STORAGE", "INTERNET", "VIBRATE")

    private fun declaredPermissions(): Set<String> {
        val info = runCatching {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }.getOrNull() ?: return emptySet()
        return info.requestedPermissions?.toSet() ?: emptySet()
    }

    fun check(name: String): JSONObject {
        if (name !in supportedNames) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámé oprávnění: $name")
        }
        val declared = declaredPermissions()
        return when (name) {
            "MANAGE_EXTERNAL_STORAGE" -> {
                val isDeclared = Manifest.permission.MANAGE_EXTERNAL_STORAGE in declared && policy.allFilesAccess
                val state = when {
                    !isDeclared -> "notDeclared"
                    Environment.isExternalStorageManager() -> "granted"
                    else -> "denied"
                }
                JSONObject().apply {
                    put("name", name)
                    put("state", state)
                    put("canRequest", isDeclared && state == "denied")
                }
            }
            "INTERNET" -> {
                val isDeclared = Manifest.permission.INTERNET in declared && policy.internetEnabled
                val granted = isDeclared &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
                JSONObject().apply {
                    put("name", name)
                    put("state", when {
                        !isDeclared -> "notDeclared"
                        granted -> "granted"
                        else -> "denied"
                    })
                    put("canRequest", false)
                }
            }
            "VIBRATE" -> {
                val isDeclared = Manifest.permission.VIBRATE in declared && BridgeModule.HAPTICS in policy.enabledModules
                val granted = isDeclared &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED
                JSONObject().apply {
                    put("name", name)
                    put("state", when {
                        !isDeclared -> "notDeclared"
                        granted -> "granted"
                        else -> "denied"
                    })
                    put("canRequest", false)
                }
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámé oprávnění: $name")
        }
    }

    suspend fun request(name: String): JSONObject {
        val current = check(name)
        if (name == "MANAGE_EXTERNAL_STORAGE" && current.getString("state") == "denied" && current.getBoolean("canRequest")) {
            host.requestAllFilesPermission()
            return check(name)
        }
        return current
    }

    fun getAll(): JSONArray = JSONArray().apply {
        supportedNames.sorted().forEach { put(check(it)) }
    }
}

class HapticsBridgeModule(private val context: Context) {

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun ensureVibratePermAndHardware(): Vibrator {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.VIBRATE) != PackageManager.PERMISSION_GRANTED) {
            throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "Chybí manifest oprávnění VIBRATE.")
        }
        val vib = getVibrator()
        if (vib == null || !vib.hasVibrator()) {
            throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "Zařízení nemá podporovaný vibrátor.")
        }
        return vib
    }

    fun isSupported(): Boolean {
        val vib = getVibrator() ?: return false
        return vib.hasVibrator()
    }

    fun vibrate(ms: Int): Boolean {
        if (ms !in 1..5000) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Doba vibrace musí být 1..5000 ms.")
        val vib = ensureVibratePermAndHardware()
        vib.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        return true
    }

    fun pattern(timingsArr: JSONArray): Boolean {
        if (timingsArr.length() == 0 || timingsArr.length() > 32) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Pattern musí mít 1 až 32 prvků.")
        }
        val timings = LongArray(timingsArr.length())
        var sum = 0L
        for (i in 0 until timingsArr.length()) {
            val v = timingsArr.optLong(i, -1L)
            if (v < 0L) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Intervaly nesmí být záporné.")
            sum += v
            timings[i] = v
        }
        if (sum > 10_000L || sum <= 0L) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Celková délka vzoru musí být 1..10000 ms.")
        }
        val vib = ensureVibratePermAndHardware()
        vib.vibrate(VibrationEffect.createWaveform(timings, -1))
        return true
    }

    fun click(): Boolean {
        val vib = ensureVibratePermAndHardware()
        vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        return true
    }

    fun success(): Boolean {
        val vib = ensureVibratePermAndHardware()
        vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 28, 55, 42), -1))
        return true
    }

    fun error(): Boolean {
        val vib = ensureVibratePermAndHardware()
        vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 45, 60, 45, 90), -1))
        return true
    }

    fun cancel(): Boolean {
        val vib = ensureVibratePermAndHardware()
        vib.cancel()
        return true
    }
}

class ClipboardBridgeModule(
    private val context: Context,
    private val isForegroundFocused: () -> Boolean
) {
    private val manager: ClipboardManager
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    fun readText(): Any {
        if (!isForegroundFocused()) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Čtení schránky je povoleno pouze při zaměřeném okně v popředí.")
        }
        val clip = manager.primaryClip ?: return JSONObject.NULL
        if (clip.itemCount == 0) return JSONObject.NULL
        val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return JSONObject.NULL
        if (text.toByteArray(Charsets.UTF_8).size > BridgeLimits.MAX_TEXT_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Obsah schránky přesahuje limit 1 MiB.")
        }
        return text
    }

    fun writeText(text: String): Boolean {
        if (text.toByteArray(Charsets.UTF_8).size > BridgeLimits.MAX_TEXT_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Text přesahuje limit 1 MiB.")
        }
        manager.setPrimaryClip(ClipData.newPlainText("text", text))
        return true
    }

    fun hasText(): Boolean {
        return manager.hasPrimaryClip()
    }

    fun clear(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.clearPrimaryClip()
        } else {
            manager.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        return true
    }
}

class DeviceBridgeModule(
    private val context: Context,
    private val policy: BridgePolicy,
    private val permissionsModule: PermissionsBridgeModule,
    private val hapticsModule: HapticsBridgeModule
) {
    fun getInfo(): JSONObject = JSONObject().apply {
        put("manufacturer", Build.MANUFACTURER ?: "unknown")
        put("model", Build.MODEL ?: "unknown")
        put("brand", Build.BRAND ?: "unknown")
        put("androidVersion", Build.VERSION.RELEASE ?: "unknown")
        put("sdkInt", Build.VERSION.SDK_INT)
        put("abis", JSONArray(Build.SUPPORTED_ABIS?.toList() ?: emptyList<String>()))
    }

    fun getBattery(): JSONObject {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val statusCode = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val charging = when (statusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }
        val statusStr = when (statusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not_charging"
            BatteryManager.BATTERY_STATUS_UNKNOWN -> "unknown"
            else -> null
        }
        return JSONObject().apply {
            put("levelPercent", pct ?: JSONObject.NULL)
            put("charging", charging ?: JSONObject.NULL)
            put("status", statusStr ?: JSONObject.NULL)
        }
    }

    fun getMemory(): JSONObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        return if (am != null) {
            am.getMemoryInfo(mi)
            JSONObject().apply {
                put("totalBytes", mi.totalMem)
                put("availableBytes", mi.availMem)
                put("lowMemory", mi.lowMemory)
            }
        } else {
            JSONObject().apply {
                put("totalBytes", JSONObject.NULL)
                put("availableBytes", JSONObject.NULL)
                put("lowMemory", false)
            }
        }
    }

    fun getStorage(): JSONObject {
        policy.sandboxAppDataDir.mkdirs()
        val stat = StatFs(policy.sandboxAppDataDir.path)
        return JSONObject().apply {
            put("totalBytes", stat.totalBytes)
            put("freeBytes", stat.freeBytes)
            put("availableBytes", stat.availableBytes)
        }
    }

    fun getScreen(): JSONObject {
        val dm = context.resources.displayMetrics
        val rotationDeg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val disp = (context as? Activity)?.display
                ?: (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.let {
                    @Suppress("DEPRECATION")
                    it.defaultDisplay
                }
            when (disp?.rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        } else {
            0
        }
        return JSONObject().apply {
            put("widthPx", dm.widthPixels)
            put("heightPx", dm.heightPixels)
            put("density", dm.density.toDouble())
            put("fontScale", context.resources.configuration.fontScale.toDouble())
            put("rotation", rotationDeg)
        }
    }

    fun getNetwork(): JSONObject {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_NETWORK_STATE) != PackageManager.PERMISSION_GRANTED) {
            throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "Chybí oprávnění ACCESS_NETWORK_STATE.")
        }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        if (caps == null) {
            return JSONObject().apply {
                put("connected", false)
                put("validated", false)
                put("transport", "none")
                put("metered", JSONObject.NULL)
            }
        }
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        return JSONObject().apply {
            put("connected", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            put("transport", transport)
            put("metered", !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }
    }

    fun getLocale(): JSONObject {
        val locales: LocaleList = context.resources.configuration.locales
        val list = buildList {
            for (i in 0 until locales.size()) add(locales.get(i).toLanguageTag())
        }
        return JSONObject().apply {
            put("languageTag", list.firstOrNull() ?: "cs-CZ")
            put("locales", JSONArray(list))
        }
    }

    fun getTimeZone(): JSONObject {
        val tz = TimeZone.getDefault()
        val offsetMin = tz.getOffset(System.currentTimeMillis()) / 60_000
        return JSONObject().apply {
            put("id", tz.id)
            put("offsetMinutes", offsetMin)
        }
    }

    fun getAppInfo(): JSONObject = JSONObject().apply {
        put("name", policy.appLabel)
        put("packageName", policy.packageName)
        put("versionName", policy.versionName)
        put("versionCode", policy.versionCode)
        put("apiVersion", BRIDGE_CONTRACT_VERSION)
        put("mode", policy.mode)
    }

    fun getCapabilities(): JSONObject {
        val mods = JSONObject()
        for (m in BridgeModule.entries) {
            mods.put(m.id, m in policy.enabledModules)
        }
        val limits = JSONObject().apply {
            put("maxBinaryBytes", BridgeLimits.MAX_BINARY_BYTES)
            put("maxTextBytes", BridgeLimits.MAX_TEXT_BYTES)
            put("maxHttpResponseBytes", BridgeLimits.MAX_HTTP_RESPONSE_BYTES)
            put("maxZipEntries", BridgeLimits.MAX_ZIP_ENTRIES)
            put("maxZipExpandedBytes", BridgeLimits.MAX_ZIP_EXPANDED_BYTES)
        }
        val features = JSONObject().apply {
            put("allFiles", policy.allFilesAccess && Environment.isExternalStorageManager())
            put("saf", policy.safEnabled)
            put("vibration", hapticsModule.isSupported())
            put("webMessageListener", WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            put("mediaRange", true)
        }
        return JSONObject().apply {
            put("apiVersion", BRIDGE_CONTRACT_VERSION)
            put("mode", policy.mode)
            put("modules", mods)
            put("permissions", permissionsModule.getAll())
            put("limits", limits)
            put("features", features)
        }
    }
}

class PreferencesBridgeModule(private val file: File) {

    @Synchronized
    private fun loadMap(): JSONObject {
        if (!file.exists()) return JSONObject()
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() }
    }

    @Synchronized
    private fun saveMap(obj: JSONObject) {
        val serialized = obj.toString().toByteArray(Charsets.UTF_8)
        if (serialized.size > BridgeLimits.MAX_PREF_TOTAL_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Úložiště preferences překročilo limit 2 MiB.")
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(serialized)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun validateKey(key: String) {
        if (key.isEmpty() || key.length > BridgeLimits.MAX_PREF_KEY_LEN) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Klíč preferences musí mít 1..128 znaků.")
        }
    }

    @Synchronized
    fun get(key: String): Any {
        validateKey(key)
        val obj = loadMap()
        return if (!obj.has(key)) JSONObject.NULL else obj.get(key)
    }

    @Synchronized
    fun set(key: String, value: Any?): Boolean {
        validateKey(key)
        val jsonVal = value ?: JSONObject.NULL
        val valBytes = when (jsonVal) {
            is String -> JSONObject.quote(jsonVal)
            JSONObject.NULL -> "null"
            else -> jsonVal.toString()
        }.toByteArray(Charsets.UTF_8).size
        if (valBytes > BridgeLimits.MAX_PREF_VALUE_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Hodnota preferences překročila limit 64 KiB.")
        }
        val obj = loadMap()
        obj.put(key, jsonVal)
        saveMap(obj)
        return true
    }

    @Synchronized
    fun has(key: String): Boolean {
        validateKey(key)
        return loadMap().has(key)
    }

    @Synchronized
    fun remove(key: String): Boolean {
        validateKey(key)
        val obj = loadMap()
        val existed = obj.has(key)
        obj.remove(key)
        saveMap(obj)
        return existed
    }

    @Synchronized
    fun keys(): JSONArray {
        val obj = loadMap()
        return JSONArray().apply {
            val it = obj.keys()
            while (it.hasNext()) put(it.next())
        }
    }

    @Synchronized
    fun clear(): Boolean {
        saveMap(JSONObject())
        return true
    }
}
