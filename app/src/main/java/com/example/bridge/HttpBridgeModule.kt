package com.example.bridge

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Native HTTP client for the `http` SDK module (Contract 1.0.0 §8).
 * Enforces explicit host allowlist, HTTPS default with separate cleartext HTTP & LAN opt-ins,
 * redirect validation on every hop, standard TLS verification, response size limits,
 * streaming download/upload with consent, and cancellation.
 */
class HttpBridgeModule(
    private val policy: BridgePolicy,
    private val host: BridgeHostCallbacks,
    private val filesModule: FilesBridgeModule,
    private val emitEvent: (String, JSONObject) -> Unit
) {
    private val activeCalls = ConcurrentHashMap<String, Call>()

    private val baseClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun request(method: String, urlStr: String, options: JSONObject?): JSONObject {
        val upperMethod = method.uppercase()
        if (upperMethod !in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Nepodporovaná HTTP metoda: $method")
        }
        val timeoutMs = (options?.optInt("timeoutMs", 30_000) ?: 30_000).coerceIn(1_000, 120_000)
        val responseType = options?.optString("responseType", "text") ?: "text"
        if (responseType !in setOf("text", "json", "base64")) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatný responseType: $responseType")
        }
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val requestBody = buildBody(upperMethod, options?.optJSONObject("body"))

        return withContext(Dispatchers.IO) {
            executeWithValidatedRedirects(
                method = upperMethod,
                initialUrl = urlStr,
                headersJson = options?.optJSONObject("headers"),
                body = requestBody,
                timeoutMs = timeoutMs,
                opId = opId
            ) { finalUrl, resp ->
                val rawBytes = readResponseLimited(resp.body?.byteStream(), BridgeLimits.MAX_HTTP_RESPONSE_BYTES)
                val parsedData: Any = when (responseType) {
                    "base64" -> Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                    "json" -> {
                        val txt = String(rawBytes, Charsets.UTF_8)
                        runCatching {
                            when {
                                txt.trimStart().startsWith("[") -> JSONArray(txt)
                                txt.trimStart().startsWith("{") -> JSONObject(txt)
                                else -> JSONObject.NULL.also {
                                    // Allow JSON primitives
                                    val probe = JSONArray("[$txt]")
                                    return@runCatching probe.get(0)
                                }
                            }
                        }.getOrElse {
                            throw BridgeException(
                                BridgeErrorCode.IO_ERROR,
                                "Neplatný JSON v HTTP odpovědi.",
                                JSONObject().put("status", resp.code)
                            )
                        }
                    }
                    else -> String(rawBytes, Charsets.UTF_8)
                }

                JSONObject().apply {
                    put("status", resp.code)
                    put("ok", resp.isSuccessful)
                    put("headers", headersToJson(resp))
                    put("url", finalUrl)
                    put("data", parsedData)
                }
            }
        }
    }

    suspend fun download(
        urlStr: String,
        destDirRef: String,
        filename: String,
        options: JSONObject?
    ): JSONObject {
        if (filename.isBlank() || filename.contains('/') || filename.contains('\\') || filename == "." || filename == "..") {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatný název cílového souboru: '$filename'")
        }
        val timeoutMs = (options?.optInt("timeoutMs", 30_000) ?: 30_000).coerceIn(1_000, 120_000)
        val conflict = options?.optString("conflict", "error") ?: "error"
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()

        // Ensure target directory is inside allowed local storage via filesModule
        val destStat = filesModule.stat(destDirRef)
        if (destStat.optString("kind") != "directory") {
            throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Cíl stahování není složka.")
        }
        if (destDirRef.startsWith("content://")) {
            throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "Přímé stahování vyžaduje lokální cestu (app/shared), poté lze přesunout do SAF.")
        }
        val destDir = File(destDirRef).canonicalFile
        val targetFile = File(destDir, filename)
        val finalTarget = when {
            !targetFile.exists() -> targetFile
            conflict == "error" -> throw BridgeException(BridgeErrorCode.ALREADY_EXISTS, "Soubor '$filename' již existuje.")
            conflict == "overwrite" -> {
                if (!host.confirmOverwrite(filename)) {
                    throw BridgeException(BridgeErrorCode.CANCELLED, "Přepsání zrušeno.")
                }
                targetFile
            }
            conflict == "rename" -> {
                val dot = filename.lastIndexOf('.')
                val base = if (dot > 0) filename.substring(0, dot) else filename
                val ext = if (dot > 0) filename.substring(dot) else ""
                var idx = 1
                var cand: File
                do {
                    cand = File(destDir, "$base ($idx)$ext")
                    idx++
                } while (cand.exists())
                cand
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatná politika konfliktu: $conflict")
        }

        return withContext(Dispatchers.IO) {
            val tempFile = File(destDir, ".dl_${opId.take(8)}.tmp")
            try {
                var totalWritten = 0L
                executeWithValidatedRedirects(
                    method = "GET",
                    initialUrl = urlStr,
                    headersJson = options?.optJSONObject("headers"),
                    body = null,
                    timeoutMs = timeoutMs,
                    opId = opId
                ) { _, resp ->
                    if (!resp.isSuccessful) {
                        throw BridgeException(
                            BridgeErrorCode.NETWORK_ERROR,
                            "Stahování selhalo s HTTP ${resp.code}",
                            JSONObject().put("status", resp.code)
                        )
                    }
                    val totalLen = resp.body?.contentLength()?.takeIf { it > 0 }
                    val stream = resp.body?.byteStream()
                        ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Prázdná HTTP odpověď.")
                    val buf = ByteArray(64 * 1024)
                    FileOutputStream(tempFile).use { fos ->
                        while (true) {
                            val r = stream.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            totalWritten += r
                            if (totalWritten % (256 * 1024) < 64 * 1024) {
                                emitEvent(
                                    "operationProgress",
                                    JSONObject().apply {
                                        put("operationId", opId)
                                        put("kind", "download")
                                        put("phase", "Stahuji $filename")
                                        put("bytesDone", totalWritten)
                                        put("bytesTotal", totalLen ?: JSONObject.NULL)
                                        put("entriesDone", 0)
                                        put("entriesTotal", 1)
                                    }
                                )
                            }
                        }
                    }
                    if (finalTarget.exists() && conflict == "overwrite") finalTarget.delete()
                    if (!tempFile.renameTo(finalTarget)) {
                        tempFile.copyTo(finalTarget, overwrite = true)
                        tempFile.delete()
                    }
                    JSONObject().apply {
                        put("ref", finalTarget.canonicalPath)
                        put("bytes", totalWritten)
                        put("entries", 1)
                        put("operationId", opId)
                    }
                }
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

    suspend fun upload(urlStr: String, fileRef: String, options: JSONObject?): JSONObject {
        val stat = filesModule.stat(fileRef)
        if (stat.optString("kind") != "file") {
            throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Nahrávat lze pouze soubor.")
        }
        val fileName = stat.getString("name")
        val fileSize = if (stat.isNull("size")) -1L else stat.getLong("size")
        val parsedUrl = validateUrlAndHost(urlStr)

        // Informed consent before file upload
        val consented = host.confirmUpload(parsedUrl.host, fileName, fileSize)
        if (!consented) throw BridgeException(BridgeErrorCode.CANCELLED, "Nahrání souboru zrušeno uživatelem.")

        val fieldName = options?.optString("fieldName", "file")?.takeIf { it.isNotBlank() } ?: "file"
        val timeoutMs = (options?.optInt("timeoutMs", 30_000) ?: 30_000).coerceIn(1_000, 120_000)
        val responseType = options?.optString("responseType", "text") ?: "text"
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()

        if (fileRef.startsWith("content://")) {
            throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "Upload vyžaduje lokální soubor (zkopíruj ze SAF nejprve).")
        }
        val localFile = File(fileRef).canonicalFile
        val mime = filesModule.getMimeType(fileRef)

        val mpBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
        val extraFields = options?.optJSONObject("fields")
        if (extraFields != null) {
            val keys = extraFields.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                mpBuilder.addFormDataPart(k, extraFields.optString(k))
            }
        }
        val fileBody = object : RequestBody() {
            override fun contentType() = mime.toMediaTypeOrNull()
            override fun contentLength() = localFile.length()
            override fun writeTo(sink: BufferedSink) {
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                val total = localFile.length()
                localFile.inputStream().use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        sink.write(buf, 0, r)
                        sent += r
                        if (sent % (256 * 1024) < 64 * 1024) {
                            emitEvent(
                                "operationProgress",
                                JSONObject().apply {
                                    put("operationId", opId)
                                    put("kind", "upload")
                                    put("phase", "Nahrávám $fileName")
                                    put("bytesDone", sent)
                                    put("bytesTotal", total)
                                    put("entriesDone", 0)
                                    put("entriesTotal", 1)
                                }
                            )
                        }
                    }
                }
            }
        }
        mpBuilder.addFormDataPart(fieldName, fileName, fileBody)

        return withContext(Dispatchers.IO) {
            executeWithValidatedRedirects(
                method = "POST",
                initialUrl = urlStr,
                headersJson = options?.optJSONObject("headers"),
                body = mpBuilder.build(),
                timeoutMs = timeoutMs,
                opId = opId
            ) { finalUrl, resp ->
                val rawBytes = readResponseLimited(resp.body?.byteStream(), BridgeLimits.MAX_HTTP_RESPONSE_BYTES)
                val data: Any = when (responseType) {
                    "base64" -> Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                    "json" -> runCatching {
                        val t = String(rawBytes, Charsets.UTF_8)
                        if (t.trimStart().startsWith("[")) JSONArray(t) else JSONObject(t)
                    }.getOrElse {
                        throw BridgeException(
                            BridgeErrorCode.IO_ERROR,
                            "Neplatný JSON v HTTP odpovědi.",
                            JSONObject().put("status", resp.code)
                        )
                    }
                    else -> String(rawBytes, Charsets.UTF_8)
                }
                JSONObject().apply {
                    put("status", resp.code)
                    put("ok", resp.isSuccessful)
                    put("headers", headersToJson(resp))
                    put("url", finalUrl)
                    put("data", data)
                }
            }
        }
    }

    fun cancel(operationId: String): Boolean {
        val call = activeCalls.remove(operationId) ?: return false
        call.cancel()
        return true
    }

    private fun <T> executeWithValidatedRedirects(
        method: String,
        initialUrl: String,
        headersJson: JSONObject?,
        body: RequestBody?,
        timeoutMs: Int,
        opId: String,
        handler: (String, okhttp3.Response) -> T
    ): T {
        val client = baseClient.newBuilder()
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()

        var currentUrl = initialUrl
        var currentMethod = method
        var currentBody = body
        var redirects = 0

        try {
            while (true) {
                val parsed = validateUrlAndHost(currentUrl)
                validateResolvedIps(parsed.host)

                val reqBuilder = Request.Builder().url(parsed)
                if (headersJson != null) {
                    val keys = headersJson.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        reqBuilder.header(k, headersJson.optString(k))
                    }
                }
                reqBuilder.method(currentMethod, currentBody)

                val call = client.newCall(reqBuilder.build())
                if (activeCalls.putIfAbsent(opId, call) != null && redirects == 0) {
                    throw BridgeException(BridgeErrorCode.BUSY, "HTTP operace '$opId' již běží.")
                } else {
                    activeCalls[opId] = call
                }

                val resp = try {
                    call.execute()
                } catch (ssl: SSLException) {
                    throw BridgeException(BridgeErrorCode.TLS_ERROR, "TLS ověření selhalo: ${ssl.message}")
                } catch (io: InterruptedIOException) {
                    if (call.isCanceled()) throw BridgeException(BridgeErrorCode.CANCELLED, "HTTP požadavek zrušen.")
                    throw BridgeException(BridgeErrorCode.TIMEOUT, "HTTP požadavek vypršel.")
                } catch (e: Throwable) {
                    if (call.isCanceled()) throw BridgeException(BridgeErrorCode.CANCELLED, "HTTP požadavek zrušen.")
                    throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "Síťová chyba: ${e.message}")
                }

                resp.use { r ->
                    if (r.code in setOf(301, 302, 303, 307, 308)) {
                        val location = r.header("Location")
                            ?: throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "Přesměrování bez hlavičky Location.")
                        if (++redirects > 5) {
                            throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "Příliš mnoho HTTP přesměrování.")
                        }
                        val nextUrl = parsed.resolve(location)
                            ?: throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "Neplatná cílová URL přesměrování.")
                        currentUrl = nextUrl.toString()
                        if (r.code == 303 || ((r.code == 301 || r.code == 302) && currentMethod == "POST")) {
                            currentMethod = "GET"
                            currentBody = null
                        }
                        continue
                    }
                    return handler(currentUrl, r)
                }
            }
        } finally {
            activeCalls.remove(opId)
        }
    }

    internal fun validateUrlAndHost(rawUrl: String): okhttp3.HttpUrl =
        Companion.validateUrlAndHost(policy, rawUrl)

    internal fun validateResolvedIps(host: String) =
        Companion.validateResolvedIps(policy, host)

    companion object {
        internal fun validateUrlAndHost(policy: BridgePolicy, rawUrl: String): okhttp3.HttpUrl {
            if (!policy.internetEnabled) {
                throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "Oprávnění INTERNET je v konfiguraci vypnuto.")
            }
            val parsed = rawUrl.toHttpUrlOrNull()
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatná URL adresa: $rawUrl")
            if (parsed.scheme == "http" && !policy.allowCleartextHttp) {
                throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Nešifrované HTTP vyžaduje výslovný opt-in v konfiguraci.")
            }
            val hostLower = parsed.host.lowercase()
            val allowed = policy.allowedHttpsHosts.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (hostLower !in allowed) {
                throw BridgeException(
                    BridgeErrorCode.ACCESS_DENIED,
                    "Doména '$hostLower' není na seznamu povolených hostů ve Studiu."
                )
            }
            return parsed
        }

        internal fun validateResolvedIps(policy: BridgePolicy, host: String) {
            if (policy.allowLanAccess) return
            val addrs = runCatching { InetAddress.getAllByName(host) }
                .getOrElse { throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "DNS selhalo pro '$host': ${it.message}") }
            for (addr in addrs) {
                if (isPrivateOrLocalAddress(addr)) {
                    throw BridgeException(
                        BridgeErrorCode.ACCESS_DENIED,
                        "Přístup k lokální/privátní adrese (${addr.hostAddress}) je bez opt-in zakázán."
                    )
                }
            }
        }

        internal fun isPrivateOrLocalAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) return true
            val raw = addr.address
            if (addr is Inet4Address && raw.size == 4) {
                val b0 = raw[0].toInt() and 0xFF
                val b1 = raw[1].toInt() and 0xFF
                if (b0 == 100 && b1 in 64..127) return true
                if (b0 == 169 && b1 == 254) return true
                if (b0 == 0) return true
            }
            if (addr is Inet6Address && raw.size == 16) {
                val first = raw[0].toInt() and 0xFF
                if ((first and 0xFE) == 0xFC) return true
            }
            return false
        }
    }

    private fun isPrivateOrLocal(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) return true
        val raw = addr.address
        if (addr is Inet4Address && raw.size == 4) {
            val b0 = raw[0].toInt() and 0xFF
            val b1 = raw[1].toInt() and 0xFF
            if (b0 == 100 && b1 in 64..127) return true // CGNAT 100.64.0.0/10
            if (b0 == 169 && b1 == 254) return true // Link-local
            if (b0 == 0) return true
        }
        if (addr is Inet6Address && raw.size == 16) {
            val first = raw[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return true // Unique local fc00::/7
        }
        return false
    }

    private fun buildBody(method: String, bodyJson: JSONObject?): RequestBody? {
        if (method in setOf("GET", "HEAD")) return null
        if (bodyJson == null) return ByteArray(0).toRequestBody(null)
        val type = bodyJson.optString("type")
        val data = bodyJson.opt("data")
        return when (type) {
            "json" -> {
                val str = when (data) {
                    is JSONObject -> data.toString()
                    is JSONArray -> data.toString()
                    null, JSONObject.NULL -> "null"
                    is String -> JSONObject.quote(data)
                    else -> data.toString()
                }
                val bytes = str.toByteArray(Charsets.UTF_8)
                if (bytes.size > BridgeLimits.MAX_TEXT_BYTES) throw BridgeException(BridgeErrorCode.TOO_LARGE, "Tělo požadavku přesahuje 1 MiB.")
                bytes.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            }
            "text" -> {
                val str = data?.toString() ?: ""
                val bytes = str.toByteArray(Charsets.UTF_8)
                if (bytes.size > BridgeLimits.MAX_TEXT_BYTES) throw BridgeException(BridgeErrorCode.TOO_LARGE, "Tělo požadavku přesahuje 1 MiB.")
                bytes.toRequestBody("text/plain; charset=utf-8".toMediaTypeOrNull())
            }
            "base64" -> {
                val b64 = data as? String ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "body.data musí být Base64 string.")
                val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }
                    .getOrElse { throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatné Base64 tělo.") }
                if (bytes.size > BridgeLimits.MAX_BINARY_BYTES) throw BridgeException(BridgeErrorCode.TOO_LARGE, "Tělo přesahuje 1 MiB.")
                bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull())
            }
            "form" -> {
                val obj = data as? JSONObject ?: throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "form body.data musí být objekt.")
                val fb = FormBody.Builder()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    fb.add(k, obj.optString(k))
                }
                fb.build()
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatný typ těla HTTP: $type")
        }
    }

    private fun readResponseLimited(stream: java.io.InputStream?, limitBytes: Int): ByteArray {
        if (stream == null) return ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var total = 0
        stream.use { input ->
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                total += r
                if (total > limitBytes) {
                    throw BridgeException(BridgeErrorCode.TOO_LARGE, "HTTP odpověď přesáhla limit 2 MiB; použij http.download().")
                }
                out.write(buf, 0, r)
            }
        }
        return out.toByteArray()
    }

    private fun headersToJson(resp: okhttp3.Response): JSONObject {
        val obj = JSONObject()
        for (name in resp.headers.names()) {
            obj.put(name, JSONArray(resp.headers.values(name)))
        }
        return obj
    }
}
