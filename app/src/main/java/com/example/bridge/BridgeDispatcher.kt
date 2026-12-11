package com.example.bridge

import android.content.Context
import com.example.model.BRIDGE_CONTRACT_VERSION
import com.example.model.BridgeModule
import com.example.model.OrientationMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Explicit-whitelist JSON-RPC 1.0 dispatcher for AndroidBridge.
 * Enforces handshake, per-module authorization, argument validation, and structured errors.
 */
class BridgeDispatcher(
    context: Context,
    private val policy: BridgePolicy,
    private val host: BridgeHostCallbacks,
    isForegroundFocused: () -> Boolean,
    private val emitEvent: (String, JSONObject) -> Unit
) {
    val permissions = PermissionsBridgeModule(context, policy, host)
    val files = FilesBridgeModule(context, policy, host, emitEvent)
    val haptics = HapticsBridgeModule(context)
    val clipboard = ClipboardBridgeModule(context, isForegroundFocused)
    val http = HttpBridgeModule(policy, host, files, emitEvent)
    val device = DeviceBridgeModule(context, policy, permissions, haptics)
    val preferences = PreferencesBridgeModule(policy.preferencesFile)

    @Volatile
    private var handshakeCompleted = false

    suspend fun dispatchRaw(rawJson: String): JSONObject {
        if (rawJson.length > BridgeLimits.MAX_RPC_MESSAGE_CHARS) {
            return errorResponse("", BridgeErrorCode.TOO_LARGE, "RPC zpráva překročila povolený limit.")
        }
        val req = runCatching { JSONObject(rawJson) }.getOrElse {
            return errorResponse("", BridgeErrorCode.INVALID_ARGUMENT, "Neplatný JSON RPC požadavek.")
        }
        val id = req.optString("id", "")
        val method = req.optString("method", "")
        val args = req.optJSONArray("args") ?: JSONArray()
        if (id.isBlank() || method.isBlank()) {
            return errorResponse(id, BridgeErrorCode.INVALID_ARGUMENT, "Chybí id nebo method.")
        }

        if (!policy.bridgeEnabled) {
            return errorResponse(id, BridgeErrorCode.MODULE_DISABLED, "AndroidBridge je v této konfiguraci vypnutý.")
        }

        return try {
            val result = dispatchMethod(method, args)
            JSONObject().apply {
                put("id", id)
                put("ok", true)
                put("result", JsonCodec.toJsonValue(result))
            }
        } catch (be: BridgeException) {
            errorResponse(id, be.code, be.message, be.details)
        } catch (se: SecurityException) {
            errorResponse(id, BridgeErrorCode.ACCESS_DENIED, se.message ?: "Přístup odepřen.")
        } catch (t: Throwable) {
            errorResponse(id, BridgeErrorCode.INTERNAL_ERROR, t.message ?: "Neočekávaná interní chyba.")
        }
    }

    private suspend fun dispatchMethod(method: String, args: JSONArray): Any? {
        if (method == "bridge.handshake") {
            handshakeCompleted = true
            val mods = JSONObject()
            for (m in BridgeModule.entries) mods.put(m.id, m in policy.enabledModules)
            return JSONObject().apply {
                put("apiVersion", BRIDGE_CONTRACT_VERSION)
                put("mode", policy.mode)
                put("modules", mods)
            }
        }
        if (!handshakeCompleted) {
            throw BridgeException(BridgeErrorCode.NOT_READY, "Nejprve zavolej await AndroidBridge.ready().")
        }

        // Capabilities & permissions are available whenever Bridge is active per §4
        if (method == "device.getCapabilities") return device.getCapabilities()

        val moduleName = method.substringBefore('.')
        val requiredModule = BridgeModule.fromId(moduleName)
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámá metoda SDK: $method")

        if (requiredModule != BridgeModule.PERMISSIONS && requiredModule !in policy.enabledModules) {
            throw BridgeException(BridgeErrorCode.MODULE_DISABLED, "Modul '${requiredModule.id}' není v této aplikaci povolen.")
        }

        return when (method) {
            // permissions
            "permissions.check" -> permissions.check(reqString(args, 0, "name"))
            "permissions.request" -> permissions.request(reqString(args, 0, "name"))
            "permissions.getAll" -> permissions.getAll()
            "permissions.openSettings" -> host.openAppSettings()

            // files
            "files.getRoots" -> files.getRoots()
            "files.list" -> files.list(reqString(args, 0, "directory"), optObj(args, 1))
            "files.stat" -> files.stat(reqString(args, 0, "ref"))
            "files.exists" -> files.exists(reqString(args, 0, "ref"))
            "files.getParent" -> files.getParent(reqString(args, 0, "ref"))
            "files.search" -> files.search(reqString(args, 0, "directory"), reqString(args, 1, "query"), optObj(args, 2))
            "files.getStorageInfo" -> files.getStorageInfo(reqString(args, 0, "ref"))
            "files.getMimeType" -> files.getMimeType(reqString(args, 0, "ref"))
            "files.mkdir" -> files.mkdir(reqString(args, 0, "parent"), reqString(args, 1, "name"))
            "files.createFile" -> files.createFile(reqString(args, 0, "parent"), reqString(args, 1, "name"), optString(args, 2))
            "files.readText" -> files.readText(reqString(args, 0, "ref"), optObj(args, 1))
            "files.writeText" -> files.writeText(reqString(args, 0, "ref"), reqString(args, 1, "text"))
            "files.readBytes" -> files.readBytes(reqString(args, 0, "ref"), optLong(args, 1), optInt(args, 2))
            "files.writeBytes" -> files.writeBytes(reqString(args, 0, "ref"), reqString(args, 1, "base64"), optObj(args, 2))
            "files.append" -> files.append(reqString(args, 0, "ref"), reqString(args, 1, "text"))
            "files.copy" -> files.copy(reqString(args, 0, "source"), reqString(args, 1, "destinationDir"), optObj(args, 2))
            "files.move" -> files.move(reqString(args, 0, "source"), reqString(args, 1, "destinationDir"), optObj(args, 2))
            "files.rename" -> files.rename(reqString(args, 0, "ref"), reqString(args, 1, "newName"), optObj(args, 2))
            "files.delete" -> files.delete(reqString(args, 0, "ref"), optObj(args, 1))
            "files.zip" -> files.zip(reqArray(args, 0, "sources"), reqString(args, 1, "destinationDir"), reqString(args, 2, "archiveName"), optObj(args, 3))
            "files.unzip" -> files.unzip(reqString(args, 0, "archive"), reqString(args, 1, "destinationDir"), optObj(args, 2))
            "files.cancelOperation" -> files.cancelOperation(reqString(args, 0, "operationId"))
            "files.pickFile" -> files.pickFile(optObj(args, 0))
            "files.pickDirectory" -> files.pickDirectory(optObj(args, 0))
            "files.releaseGrant" -> files.releaseGrant(reqString(args, 0, "ref"))
            "files.open" -> files.open(reqString(args, 0, "ref"), optString(args, 1))
            "files.share" -> files.share(reqArray(args, 0, "refs"))
            "files.getThumbnail" -> files.getThumbnail(reqString(args, 0, "ref"), optObj(args, 1))
            "files.getContentUrl" -> files.getContentUrl(reqString(args, 0, "ref"))
            "files.revokeContentUrl" -> files.revokeContentUrl(reqString(args, 0, "url"))

            // haptics
            "haptics.isSupported" -> haptics.isSupported()
            "haptics.vibrate" -> haptics.vibrate(reqInt(args, 0, "ms"))
            "haptics.pattern" -> haptics.pattern(reqArray(args, 0, "timings"))
            "haptics.click" -> haptics.click()
            "haptics.success" -> haptics.success()
            "haptics.error" -> haptics.error()
            "haptics.cancel" -> haptics.cancel()

            // clipboard
            "clipboard.readText" -> clipboard.readText()
            "clipboard.writeText" -> clipboard.writeText(reqString(args, 0, "text"))
            "clipboard.hasText" -> clipboard.hasText()
            "clipboard.clear" -> clipboard.clear()

            // http
            "http.request" -> http.request(reqString(args, 0, "method"), reqString(args, 1, "url"), optObj(args, 2))
            "http.get" -> http.request("GET", reqString(args, 0, "url"), optObj(args, 1))
            "http.post" -> http.request("POST", reqString(args, 0, "url"), optObj(args, 1))
            "http.put" -> http.request("PUT", reqString(args, 0, "url"), optObj(args, 1))
            "http.patch" -> http.request("PATCH", reqString(args, 0, "url"), optObj(args, 1))
            "http.delete" -> http.request("DELETE", reqString(args, 0, "url"), optObj(args, 1))
            "http.download" -> http.download(reqString(args, 0, "url"), reqString(args, 1, "destinationDir"), reqString(args, 2, "filename"), optObj(args, 3))
            "http.upload" -> http.upload(reqString(args, 0, "url"), reqString(args, 1, "file"), optObj(args, 2))
            "http.cancel" -> http.cancel(reqString(args, 0, "operationId"))

            // device
            "device.getInfo" -> device.getInfo()
            "device.getBattery" -> device.getBattery()
            "device.getMemory" -> device.getMemory()
            "device.getStorage" -> device.getStorage()
            "device.getScreen" -> device.getScreen()
            "device.getNetwork" -> device.getNetwork()
            "device.getLocale" -> device.getLocale()
            "device.getTimeZone" -> device.getTimeZone()
            "device.getAppInfo" -> device.getAppInfo()

            // systemUI
            "systemUI.setStatusBar" -> {
                val o = reqObj(args, 0, "options")
                val color = optHexColor(o, "color")
                host.updateStatusBar(optBool(o, "visible"), color, optBool(o, "darkIcons"))
                true
            }
            "systemUI.setNavigationBar" -> {
                val o = reqObj(args, 0, "options")
                val color = optHexColor(o, "color")
                host.updateNavigationBar(optBool(o, "visible"), color, optBool(o, "darkIcons"))
                true
            }
            "systemUI.setFullscreen" -> {
                host.setFullscreen(reqBoolean(args, 0, "enabled"))
                true
            }
            "systemUI.setEdgeToEdge" -> {
                host.setEdgeToEdge(reqBoolean(args, 0, "enabled"))
                true
            }
            "systemUI.getInsets" -> host.getInsets().toJson()

            // app
            "app.getInfo" -> device.getAppInfo()
            "app.exit" -> {
                host.exitApp()
                true
            }
            "app.setBackHandler" -> {
                host.setBackHandlerEnabled(reqBoolean(args, 0, "enabled"))
                true
            }
            "app.defaultBack" -> {
                host.performDefaultBack()
                true
            }
            "app.openSettings" -> host.openAppSettings()

            // screen
            "screen.setOrientation" -> {
                val modeStr = reqString(args, 0, "mode")
                if (modeStr !in setOf("auto", "portrait", "landscape")) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatná orientace: $modeStr")
                }
                host.setOrientation(OrientationMode.fromWire(modeStr))
                true
            }
            "screen.setBrightness" -> {
                val raw = args.opt(0)
                if (raw == null || raw == JSONObject.NULL) {
                    host.setBrightness(null)
                } else {
                    val v = (raw as? Number)?.toFloat()
                        ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Jas musí být číslo 0..1 nebo null.")
                    if (v < 0f || v > 1f) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Jas musí být v rozsahu 0..1.")
                    host.setBrightness(v)
                }
                true
            }
            "screen.keepAwake" -> {
                host.keepAwake(reqBoolean(args, 0, "enabled"))
                true
            }

            // share
            "share.text" -> host.shareText(reqString(args, 0, "text"), optString(args, 1))
            "share.files" -> {
                if (BridgeModule.FILES !in policy.enabledModules) {
                    throw BridgeException(BridgeErrorCode.MODULE_DISABLED, "share.files vyžaduje také zapnutý modul Files.")
                }
                files.share(reqArray(args, 0, "refs"))
            }

            // preferences
            "preferences.get" -> preferences.get(reqString(args, 0, "key"))
            "preferences.set" -> {
                val key = reqString(args, 0, "key")
                val value = if (args.length() > 1) args.get(1) else JSONObject.NULL
                preferences.set(key, value)
            }
            "preferences.has" -> preferences.has(reqString(args, 0, "key"))
            "preferences.remove" -> preferences.remove(reqString(args, 0, "key"))
            "preferences.keys" -> preferences.keys()
            "preferences.clear" -> preferences.clear()

            // dialog
            "dialog.alert" -> {
                val o = reqObj(args, 0, "options")
                host.showAlert(
                    title = o.optString("title").takeIf { it.isNotBlank() },
                    message = o.optString("message"),
                    button = o.optString("button").ifBlank { "OK" }
                )
            }
            "dialog.confirm" -> {
                val o = reqObj(args, 0, "options")
                host.showConfirm(
                    title = o.optString("title").takeIf { it.isNotBlank() },
                    message = o.optString("message"),
                    positive = o.optString("positive").ifBlank { "Potvrdit" },
                    negative = o.optString("negative").ifBlank { "Zrušit" }
                )
            }
            "dialog.prompt" -> {
                val o = reqObj(args, 0, "options")
                host.showPrompt(
                    title = o.optString("title").takeIf { it.isNotBlank() },
                    message = o.optString("message"),
                    defaultValue = o.optString("defaultValue", ""),
                    positive = o.optString("positive").ifBlank { "OK" },
                    negative = o.optString("negative").ifBlank { "Zrušit" }
                ) ?: JSONObject.NULL
            }

            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámá metoda SDK: $method")
        }
    }

    private fun errorResponse(id: String, code: BridgeErrorCode, message: String, details: Any? = null): JSONObject {
        val err = JSONObject().apply {
            put("code", code.wire)
            put("message", message)
            if (details != null) put("details", JsonCodec.toJsonValue(details))
        }
        return JSONObject().apply {
            put("id", id)
            put("ok", false)
            put("error", err)
        }
    }

    private fun reqString(args: JSONArray, index: Int, label: String): String {
        val v = args.opt(index) as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr '$label' musí být řetězec.")
        return v
    }

    private fun optString(args: JSONArray, index: Int): String? {
        if (index >= args.length()) return null
        val v = args.opt(index)
        return if (v == null || v == JSONObject.NULL) null else v as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Volitelný parametr [$index] musí být řetězec.")
    }

    private fun reqInt(args: JSONArray, index: Int, label: String): Int {
        val v = args.opt(index) as? Number
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr '$label' musí být číslo.")
        return v.toInt()
    }

    private fun optInt(args: JSONArray, index: Int): Int? {
        if (index >= args.length()) return null
        val v = args.opt(index)
        return if (v == null || v == JSONObject.NULL) null else (v as? Number)?.toInt()
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr [$index] musí být číslo.")
    }

    private fun optLong(args: JSONArray, index: Int): Long? {
        if (index >= args.length()) return null
        val v = args.opt(index)
        return if (v == null || v == JSONObject.NULL) null else (v as? Number)?.toLong()
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr [$index] musí být číslo.")
    }

    private fun reqBoolean(args: JSONArray, index: Int, label: String): Boolean {
        val v = args.opt(index)
        return v as? Boolean ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr '$label' musí být boolean.")
    }

    private fun reqObj(args: JSONArray, index: Int, label: String): JSONObject {
        return args.opt(index) as? JSONObject
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr '$label' musí být objekt.")
    }

    private fun optObj(args: JSONArray, index: Int): JSONObject? {
        if (index >= args.length()) return null
        val v = args.opt(index)
        return if (v == null || v == JSONObject.NULL) null else v as? JSONObject
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Volitelný parametr [$index] musí být objekt.")
    }

    private fun reqArray(args: JSONArray, index: Int, label: String): JSONArray {
        return args.opt(index) as? JSONArray
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Parametr '$label' musí být pole.")
    }

    private fun optBool(obj: JSONObject, key: String): Boolean? =
        if (obj.has(key) && !obj.isNull(key)) obj.getBoolean(key) else null

    private fun optHexColor(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.getString(key)
        val hexRegex = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
        if (!hexRegex.matches(raw)) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Barva musí být ve formátu #RRGGBB nebo #RRGGBBAA.")
        }
        return raw
    }
}
