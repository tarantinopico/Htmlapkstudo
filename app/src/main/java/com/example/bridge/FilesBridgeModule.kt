package com.example.bridge

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Full implementation of the `files` SDK module (Contract 1.0.0 §5).
 * Enforces canonical root confinement, symlink rejection, Studio/keystore vault isolation,
 * Android/data & Android/obb protection, SAF vs canonical path distinction, native streaming
 * copy/move/zip/unzip with progress & cancellation, and safe content URLs.
 */
class FilesBridgeModule(
    private val context: Context,
    private val policy: BridgePolicy,
    private val host: BridgeHostCallbacks,
    private val emitEvent: (String, JSONObject) -> Unit
) {
    private val activeOps = ConcurrentHashMap<String, AtomicBoolean>()
    private val contentMediaRegistry = ConcurrentHashMap<String, MediaEntry>()

    data class MediaEntry(val token: String, val ref: String, val mimeType: String, val sizeBytes: Long?)

    private sealed class ResolvedRef {
        data class Local(val file: File, val root: RootInfo) : ResolvedRef()
        data class Saf(val uri: Uri, val treeUri: Uri, val docId: String, val root: RootInfo) : ResolvedRef()
    }

    private data class RootInfo(
        val ref: String,
        val name: String,
        val kind: String,
        val readable: Boolean,
        val writable: Boolean,
        val fileDir: File? = null,
        val safUri: Uri? = null
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("ref", ref)
            put("name", name)
            put("kind", kind)
            put("readable", readable)
            put("writable", writable)
        }
    }

    private val executableContentMimeTypes = setOf(
        "text/html", "application/xhtml+xml", "application/javascript",
        "text/javascript", "image/svg+xml", "application/xml", "text/xml"
    )

    fun hasAllFilesPermission(): Boolean =
        policy.allFilesAccess && Environment.isExternalStorageManager()

    private fun computeRoots(): List<RootInfo> {
        val roots = mutableListOf<RootInfo>()
        policy.sandboxAppDataDir.mkdirs()
        val appCanonical = policy.sandboxAppDataDir.canonicalFile
        roots.add(
            RootInfo(
                ref = appCanonical.path,
                name = "Úložiště aplikace",
                kind = "app",
                readable = appCanonical.canRead(),
                writable = appCanonical.canWrite(),
                fileDir = appCanonical
            )
        )

        if (hasAllFilesPermission()) {
            val primary = Environment.getExternalStorageDirectory().canonicalFile
            if (primary.exists()) {
                roots.add(
                    RootInfo(
                        ref = primary.path,
                        name = "Interní sdílené úložiště",
                        kind = "shared",
                        readable = primary.canRead(),
                        writable = primary.canWrite(),
                        fileDir = primary
                    )
                )
            }
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            sm?.storageVolumes?.forEach { vol ->
                val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                if (dir != null) {
                    val cDir = dir.canonicalFile
                    if (cDir != primary && cDir.exists()) {
                        val desc = vol.getDescription(context) ?: cDir.name
                        val kind = if (desc.contains("USB", ignoreCase = true)) "usb" else "sd"
                        roots.add(
                            RootInfo(
                                ref = cDir.path,
                                name = desc,
                                kind = kind,
                                readable = cDir.canRead(),
                                writable = cDir.canWrite(),
                                fileDir = cDir
                            )
                        )
                    }
                }
            }
        }

        if (policy.safEnabled) {
            val persisted = context.contentResolver.persistedUriPermissions
            for (perm in persisted) {
                if (perm.isReadPermission && DocumentsContract.isTreeUri(perm.uri)) {
                    val docId = runCatching { DocumentsContract.getTreeDocumentId(perm.uri) }.getOrNull() ?: continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(perm.uri, docId)
                    val label = querySafDisplayName(docUri) ?: docId
                    roots.add(
                        RootInfo(
                            ref = perm.uri.toString(),
                            name = "SAF: $label",
                            kind = "saf",
                            readable = perm.isReadPermission,
                            writable = perm.isWritePermission,
                            safUri = perm.uri
                        )
                    )
                }
            }
        }
        return roots
    }

    suspend fun getRoots(): JSONArray = withContext(Dispatchers.IO) {
        JSONArray().apply {
            computeRoots().forEach { put(it.toJson()) }
        }
    }

    suspend fun list(directoryRef: String, options: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        val limit = (options?.optInt("limit", 100) ?: 100).coerceIn(1, 500)
        val includeHidden = options?.optBoolean("includeHidden", false) ?: false
        val sort = options?.optString("sort", "name") ?: "name"
        val descending = options?.optBoolean("descending", false) ?: false
        val offset = decodeCursor(options?.optString("cursor")?.takeIf { it.isNotBlank() })

        val resolved = resolveExisting(directoryRef)
        val allEntries = when (resolved) {
            is ResolvedRef.Local -> {
                if (!resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Cesta není složka.")
                val children = resolved.file.listFiles()
                    ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Adresář nelze vypsat (omezený přístup).")
                children.mapNotNull { child ->
                    if (isForbiddenOrProtectedFile(child)) return@mapNotNull null
                    if (Files.isSymbolicLink(child.toPath())) return@mapNotNull null
                    val hidden = child.name.startsWith(".") || child.isHidden
                    if (!includeHidden && hidden) return@mapNotNull null
                    localToEntry(child, resolved.file.path)
                }
            }
            is ResolvedRef.Saf -> {
                val stat = statSaf(resolved)
                if (stat.optString("kind") != "directory") {
                    throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "SAF objekt není složka.")
                }
                listSafChildren(resolved, includeHidden)
            }
        }

        val comparator = buildEntryComparator(sort, descending)
        val sorted = allEntries.sortedWith(comparator)
        val pageItems = sorted.drop(offset).take(limit)
        val nextOffset = offset + pageItems.size
        val nextCursor = if (nextOffset < sorted.size) encodeCursor(nextOffset) else null

        JSONObject().apply {
            put("items", JSONArray(pageItems))
            put("nextCursor", nextCursor ?: JSONObject.NULL)
        }
    }

    suspend fun stat(ref: String): JSONObject = withContext(Dispatchers.IO) {
        when (val resolved = resolveExisting(ref)) {
            is ResolvedRef.Local -> localToEntry(resolved.file, computeParentRef(resolved))
            is ResolvedRef.Saf -> statSaf(resolved)
        }
    }

    suspend fun exists(ref: String): Boolean = withContext(Dispatchers.IO) {
        if (ref.isBlank()) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Prázdný ref.")
        if (ref.startsWith("content://")) {
            val uri = Uri.parse(ref)
            val root = findMatchingSafRoot(uri)
                ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "SAF URI nemá platný grant.")
            return@withContext runCatching {
                context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use {
                    it.moveToFirst()
                } ?: false
            }.getOrDefault(false)
        }
        val candidate = File(ref)
        if (Files.isSymbolicLink(candidate.toPath())) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Přístup k symlinkům je zakázán.")
        }
        val canonical = candidate.canonicalFile
        val root = findMatchingLocalRootForCandidate(canonical)
            ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Cesta je mimo povolené kořeny.")
        if (isForbiddenOrProtectedFile(canonical)) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Přístup k chráněné cestě je zakázán.")
        }
        if (!isInsideRoot(canonical, root.fileDir!!)) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Cesta uniká mimo povolený kořen.")
        }
        canonical.exists()
    }

    suspend fun getParent(ref: String): Any = withContext(Dispatchers.IO) {
        when (val resolved = resolveExisting(ref)) {
            is ResolvedRef.Local -> computeParentRef(resolved) ?: JSONObject.NULL
            is ResolvedRef.Saf -> {
                if (resolved.uri.toString() == resolved.root.ref) {
                    JSONObject.NULL
                } else {
                    val rootDocId = DocumentsContract.getTreeDocumentId(resolved.treeUri)
                    if (resolved.docId == rootDocId) JSONObject.NULL else resolved.root.ref
                }
            }
        }
    }

    suspend fun search(directoryRef: String, query: String, options: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        if (query.isBlank()) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Hledaný dotaz nesmí být prázdný.")
        val recursive = options?.optBoolean("recursive", true) ?: true
        val includeHidden = options?.optBoolean("includeHidden", false) ?: false
        val limit = (options?.optInt("limit", 100) ?: 100).coerceIn(1, 500)
        val offset = decodeCursor(options?.optString("cursor")?.takeIf { it.isNotBlank() })
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val cancelFlag = registerOperation(opId)

        try {
            val resolved = resolveExisting(directoryRef)
            val matches = mutableListOf<JSONObject>()
            val q = query.lowercase()
            var visited = 0
            val maxVisited = 25_000

            when (resolved) {
                is ResolvedRef.Local -> {
                    if (!resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Cesta není složka.")
                    val queue = ArrayDeque<File>()
                    queue.add(resolved.file)
                    while (queue.isNotEmpty() && visited < maxVisited) {
                        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Vyhledávání zrušeno.")
                        val dir = queue.removeFirst()
                        val children = dir.listFiles() ?: continue
                        for (child in children) {
                            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Vyhledávání zrušeno.")
                            if (isForbiddenOrProtectedFile(child) || Files.isSymbolicLink(child.toPath())) continue
                            val hidden = child.name.startsWith(".") || child.isHidden
                            if (!includeHidden && hidden) continue
                            visited++
                            if (child.name.lowercase().contains(q)) {
                                matches.add(localToEntry(child, dir.path))
                            }
                            if (recursive && child.isDirectory && visited < maxVisited) {
                                queue.add(child)
                            }
                            if (visited % 100 == 0) {
                                emitProgress(opId, "search", "Prohledávám", 0L, null, visited, null)
                            }
                        }
                    }
                }
                is ResolvedRef.Saf -> {
                    val queue = ArrayDeque<ResolvedRef.Saf>()
                    queue.add(resolved)
                    while (queue.isNotEmpty() && visited < maxVisited) {
                        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Vyhledávání zrušeno.")
                        val dir = queue.removeFirst()
                        for (entry in listSafChildren(dir, includeHidden)) {
                            visited++
                            if (entry.getString("name").lowercase().contains(q)) {
                                matches.add(entry)
                            }
                            if (recursive && entry.getString("kind") == "directory" && visited < maxVisited) {
                                val childUri = Uri.parse(entry.getString("ref"))
                                val childId = DocumentsContract.getDocumentId(childUri)
                                queue.add(ResolvedRef.Saf(childUri, dir.treeUri, childId, dir.root))
                            }
                        }
                    }
                }
            }

            val page = matches.drop(offset).take(limit)
            val next = offset + page.size
            JSONObject().apply {
                put("items", JSONArray(page))
                put("nextCursor", if (next < matches.size) encodeCursor(next) else JSONObject.NULL)
            }
        } finally {
            activeOps.remove(opId)
        }
    }

    suspend fun getStorageInfo(ref: String): JSONObject = withContext(Dispatchers.IO) {
        when (val resolved = resolveExisting(ref)) {
            is ResolvedRef.Local -> {
                val stat = StatFs(resolved.file.path)
                JSONObject().apply {
                    put("totalBytes", stat.totalBytes)
                    put("freeBytes", stat.freeBytes)
                    put("availableBytes", stat.availableBytes)
                }
            }
            is ResolvedRef.Saf -> JSONObject().apply {
                put("totalBytes", JSONObject.NULL)
                put("freeBytes", JSONObject.NULL)
                put("availableBytes", JSONObject.NULL)
            }
        }
    }

    suspend fun getMimeType(ref: String): String = withContext(Dispatchers.IO) {
        when (val resolved = resolveExisting(ref)) {
            is ResolvedRef.Local -> guessMimeFromName(resolved.file.name)
            is ResolvedRef.Saf -> context.contentResolver.getType(resolved.uri) ?: "application/octet-stream"
        }
    }

    suspend fun mkdir(parentRef: String, name: String): JSONObject = withContext(Dispatchers.IO) {
        validateSafeEntryName(name)
        val parent = resolveExisting(parentRef)
        when (parent) {
            is ResolvedRef.Local -> {
                if (!parent.file.isDirectory) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Rodič není složka.")
                val target = File(parent.file, name)
                if (target.exists()) throw BridgeException(BridgeErrorCode.ALREADY_EXISTS, "Složka '$name' již existuje.")
                if (!target.mkdir()) throw BridgeException(BridgeErrorCode.IO_ERROR, "Nepodařilo se vytvořit složku '$name'.")
                localToEntry(target, parent.file.path)
            }
            is ResolvedRef.Saf -> {
                val created = DocumentsContract.createDocument(
                    context.contentResolver,
                    parent.uri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name
                ) ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "SAF provider odmítl vytvoření složky.")
                stat(created.toString())
            }
        }
    }

    suspend fun createFile(parentRef: String, name: String, mimeType: String?): JSONObject = withContext(Dispatchers.IO) {
        validateSafeEntryName(name)
        val mime = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val parent = resolveExisting(parentRef)
        when (parent) {
            is ResolvedRef.Local -> {
                if (!parent.file.isDirectory) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Rodič není složka.")
                val target = File(parent.file, name)
                if (target.exists()) throw BridgeException(BridgeErrorCode.ALREADY_EXISTS, "Soubor '$name' již existuje.")
                if (!target.createNewFile()) throw BridgeException(BridgeErrorCode.IO_ERROR, "Nepodařilo se vytvořit soubor.")
                localToEntry(target, parent.file.path)
            }
            is ResolvedRef.Saf -> {
                val created = DocumentsContract.createDocument(context.contentResolver, parent.uri, mime, name)
                    ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "SAF provider odmítl vytvoření souboru.")
                stat(created.toString())
            }
        }
    }

    suspend fun readText(ref: String, options: JSONObject?): String = withContext(Dispatchers.IO) {
        val maxBytes = (options?.optInt("maxBytes", BridgeLimits.MAX_TEXT_BYTES) ?: BridgeLimits.MAX_TEXT_BYTES)
            .coerceIn(1, BridgeLimits.MAX_TEXT_BYTES)
        val resolved = resolveExisting(ref)
        val raw = when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Nelze číst složku jako text.")
                if (resolved.file.length() > maxBytes) {
                    throw BridgeException(BridgeErrorCode.TOO_LARGE, "Soubor přesahuje limit $maxBytes B.")
                }
                resolved.file.readBytes()
            }
            is ResolvedRef.Saf -> {
                openInputStream(resolved).use { input ->
                    readLimitedBytes(input, maxBytes)
                }
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        runCatching {
            decoder.decode(ByteBuffer.wrap(raw)).toString()
        }.getOrElse {
            throw BridgeException(BridgeErrorCode.IO_ERROR, "Soubor neobsahuje platný UTF-8 text.")
        }
    }

    suspend fun writeText(ref: String, text: String): JSONObject = withContext(Dispatchers.IO) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > BridgeLimits.MAX_TEXT_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Text přesahuje limit 1 MiB.")
        }
        val resolved = resolveExisting(ref)
        when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Cíl je složka.")
                atomicWriteLocal(resolved.file, bytes)
                localToEntry(resolved.file, computeParentRef(resolved))
            }
            is ResolvedRef.Saf -> {
                context.contentResolver.openOutputStream(resolved.uri, "wt")?.use { out ->
                    out.write(bytes)
                } ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze otevřít SAF výstup.")
                statSaf(resolved)
            }
        }
    }

    suspend fun readBytes(ref: String, offset: Long?, length: Int?): JSONObject = withContext(Dispatchers.IO) {
        val off = (offset ?: 0L)
        if (off < 0) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Offset nesmí být záporný.")
        val len = (length ?: 65536).coerceIn(0, BridgeLimits.MAX_BINARY_BYTES)
        if (length != null && (length < 0 || length > BridgeLimits.MAX_BINARY_BYTES)) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Délka čtení musí být 0..1 MiB.")
        }

        val resolved = resolveExisting(ref)
        when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Objekt je složka.")
                val buf = ByteArray(len)
                var readCount = 0
                var eof = true
                RandomAccessFile(resolved.file, "r").use { raf ->
                    if (off < raf.length()) {
                        raf.seek(off)
                        val r = raf.read(buf, 0, len)
                        readCount = max(0, r)
                        eof = (off + readCount) >= raf.length()
                    }
                }
                val slice = if (readCount == buf.size) buf else buf.copyOf(readCount)
                JSONObject().apply {
                    put("base64", Base64.encodeToString(slice, Base64.NO_WRAP))
                    put("bytesRead", readCount)
                    put("eof", eof)
                }
            }
            is ResolvedRef.Saf -> {
                openInputStream(resolved).use { input ->
                    skipFully(input, off)
                    val out = ByteArray(len)
                    var total = 0
                    while (total < len) {
                        val r = input.read(out, total, len - total)
                        if (r <= 0) break
                        total += r
                    }
                    val eof = input.read() == -1
                    val slice = if (total == out.size) out else out.copyOf(total)
                    JSONObject().apply {
                        put("base64", Base64.encodeToString(slice, Base64.NO_WRAP))
                        put("bytesRead", total)
                        put("eof", eof)
                    }
                }
            }
        }
    }

    suspend fun writeBytes(ref: String, base64: String, options: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        val raw = runCatching { Base64.decode(base64, Base64.DEFAULT) }
            .getOrElse { throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatné Base64.") }
        if (raw.size > BridgeLimits.MAX_BINARY_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Data přesahují limit 1 MiB.")
        }
        val offset = options?.optLong("offset", 0L) ?: 0L
        if (offset < 0L) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Offset nesmí být záporný.")
        val truncate = options?.optBoolean("truncate", true) ?: true

        val resolved = resolveExisting(ref)
        when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Objekt je složka.")
                RandomAccessFile(resolved.file, "rw").use { raf ->
                    if (offset > raf.length()) {
                        raf.setLength(offset)
                    }
                    raf.seek(offset)
                    raf.write(raw)
                    if (truncate) {
                        raf.setLength(offset + raw.size)
                    }
                }
                localToEntry(resolved.file, computeParentRef(resolved))
            }
            is ResolvedRef.Saf -> {
                if (offset != 0L || !truncate) {
                    throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "SAF provider nepodporuje random-access zápis s offsetem.")
                }
                context.contentResolver.openOutputStream(resolved.uri, "wt")?.use { out ->
                    out.write(raw)
                } ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze zapsat do SAF objektu.")
                statSaf(resolved)
            }
        }
    }

    suspend fun append(ref: String, text: String): JSONObject = withContext(Dispatchers.IO) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > BridgeLimits.MAX_TEXT_BYTES) {
            throw BridgeException(BridgeErrorCode.TOO_LARGE, "Text přesahuje limit 1 MiB.")
        }
        val resolved = resolveExisting(ref)
        when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Cíl je složka.")
                FileOutputStream(resolved.file, true).use { it.write(bytes) }
                localToEntry(resolved.file, computeParentRef(resolved))
            }
            is ResolvedRef.Saf -> {
                context.contentResolver.openOutputStream(resolved.uri, "wa")?.use { it.write(bytes) }
                    ?: throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "SAF provider nepodporuje append.")
                statSaf(resolved)
            }
        }
    }

    suspend fun copy(sourceRef: String, destDirRef: String, options: JSONObject?): JSONObject =
        transferInternal(sourceRef, destDirRef, options, move = false)

    suspend fun move(sourceRef: String, destDirRef: String, options: JSONObject?): JSONObject =
        transferInternal(sourceRef, destDirRef, options, move = true)

    private suspend fun transferInternal(
        sourceRef: String,
        destDirRef: String,
        options: JSONObject?,
        move: Boolean
    ): JSONObject = withContext(Dispatchers.IO) {
        val conflict = options?.optString("conflict", "error") ?: "error"
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val cancelFlag = registerOperation(opId)
        val kind = if (move) "move" else "copy"

        try {
            val source = resolveExisting(sourceRef)
            val destDir = resolveExisting(destDirRef)
            val destIsDir = when (destDir) {
                is ResolvedRef.Local -> destDir.file.isDirectory
                is ResolvedRef.Saf -> statSaf(destDir).optString("kind") == "directory"
            }
            if (!destIsDir) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Cíl musí být složka.")

            // Cycle prevention for local directory transfers
            if (source is ResolvedRef.Local && destDir is ResolvedRef.Local && source.file.isDirectory) {
                val srcPath = source.file.canonicalFile.toPath()
                val dstPath = destDir.file.canonicalFile.toPath()
                if (dstPath.startsWith(srcPath)) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Nelze kopírovat nebo přesunout složku do sebe sama.")
                }
            }

            // Fast local atomic rename when moving within the same filesystem root
            if (move && source is ResolvedRef.Local && destDir is ResolvedRef.Local) {
                val targetName = resolveTargetNameLocal(destDir.file, source.file.name, conflict)
                val targetFile = File(destDir.file, targetName)
                if (targetFile.canonicalFile == source.file.canonicalFile) {
                    val bytes = if (source.file.isFile) source.file.length() else 0L
                    emitProgress(opId, kind, "Dokončeno", bytes, bytes, 1, 1)
                    return@withContext JSONObject().apply {
                        put("ref", source.file.canonicalPath)
                        put("bytes", bytes)
                        put("entries", 1)
                        put("operationId", opId)
                    }
                }
                if (targetFile.exists() && conflict == "overwrite") {
                    targetFile.deleteRecursively()
                }
                if (source.file.renameTo(targetFile)) {
                    val bytes = if (targetFile.isFile) targetFile.length() else 0L
                    emitProgress(opId, kind, "Dokončeno", bytes, bytes, 1, 1)
                    return@withContext JSONObject().apply {
                        put("ref", targetFile.canonicalPath)
                        put("bytes", bytes)
                        put("entries", 1)
                        put("operationId", opId)
                    }
                }
            }

            // Streamed recursive copy
            var bytesDone = 0L
            var entriesDone = 0
            val createdTopRef: String

            when {
                source is ResolvedRef.Local && destDir is ResolvedRef.Local -> {
                    val targetName = resolveTargetNameLocal(destDir.file, source.file.name, conflict)
                    val targetFile = File(destDir.file, targetName)
                    if (targetFile.canonicalFile == source.file.canonicalFile) {
                        val bytes = if (source.file.isFile) source.file.length() else 0L
                        emitProgress(opId, kind, "Dokončeno", bytes, bytes, 1, 1)
                        return@withContext JSONObject().apply {
                            put("ref", source.file.canonicalPath)
                            put("bytes", bytes)
                            put("entries", 1)
                            put("operationId", opId)
                        }
                    }
                    if (targetFile.exists() && conflict == "overwrite") {
                        targetFile.deleteRecursively()
                    }
                    try {
                        val (b, e) = copyLocalRecursive(source.file, targetFile, opId, kind, cancelFlag) { bd, ed ->
                            bytesDone = bd
                            entriesDone = ed
                        }
                        bytesDone = b
                        entriesDone = e
                    } catch (ex: Throwable) {
                        targetFile.deleteRecursively()
                        throw ex
                    }
                    createdTopRef = targetFile.canonicalPath
                }
                else -> {
                    // Cross-provider or SAF-involved streamed copy
                    val srcEntry = stat(sourceRef)
                    val srcName = srcEntry.getString("name")
                    val targetName = when (destDir) {
                        is ResolvedRef.Local -> resolveTargetNameLocal(destDir.file, srcName, conflict)
                        is ResolvedRef.Saf -> resolveTargetNameSaf(destDir, srcName, conflict)
                    }
                    val (refOut, b, e) = copyCrossProviderRecursive(
                        source = source,
                        destDir = destDir,
                        targetName = targetName,
                        opId = opId,
                        kind = kind,
                        cancelFlag = cancelFlag
                    )
                    createdTopRef = refOut
                    bytesDone = b
                    entriesDone = e
                }
            }

            if (move) {
                val deleted = runCatching {
                    deleteWithoutPromptInternal(source, recursive = true)
                }.getOrDefault(false)
                if (!deleted) {
                    throw BridgeException(
                        BridgeErrorCode.PARTIAL_FAILURE,
                        "Cíl byl zkopírován, ale zdroj se nepodařilo odstranit.",
                        JSONObject().apply {
                            put("destinationRef", createdTopRef)
                            put("sourceRef", sourceRef)
                        }
                    )
                }
            }

            JSONObject().apply {
                put("ref", createdTopRef)
                put("bytes", bytesDone)
                put("entries", entriesDone)
                put("operationId", opId)
            }
        } finally {
            activeOps.remove(opId)
        }
    }

    suspend fun rename(ref: String, newName: String, options: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        validateSafeEntryName(newName)
        val conflict = options?.optString("conflict", "error") ?: "error"
        val resolved = resolveExisting(ref)
        when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file == resolved.root.fileDir) {
                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Kořenový adresář nelze přejmenovat.")
                }
                val parent = resolved.file.parentFile ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Chybí rodič.")
                val finalName = resolveTargetNameLocal(parent, newName, conflict)
                val target = File(parent, finalName)
                if (target.exists() && target != resolved.file && conflict == "overwrite") {
                    target.deleteRecursively()
                }
                if (!resolved.file.renameTo(target)) {
                    throw BridgeException(BridgeErrorCode.IO_ERROR, "Přejmenování selhalo.")
                }
                localToEntry(target, parent.path)
            }
            is ResolvedRef.Saf -> {
                val renamedUri = runCatching {
                    DocumentsContract.renameDocument(context.contentResolver, resolved.uri, newName)
                }.getOrNull() ?: throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "SAF provider nepodporuje přejmenování.")
                stat(renamedUri.toString())
            }
        }
    }

    suspend fun delete(ref: String, options: JSONObject?): JSONObject {
        val recursive = options?.optBoolean("recursive", false) ?: false
        val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val resolved = withContext(Dispatchers.IO) { resolveExisting(ref) }

        val targetName = when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file == resolved.root.fileDir) {
                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Kořenové úložiště nelze smazat.")
                }
                resolved.file.name
            }
            is ResolvedRef.Saf -> {
                if (resolved.uri.toString() == resolved.root.ref) {
                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Kořen SAF nelze smazat.")
                }
                statSaf(resolved).optString("name", "SAF položka")
            }
        }

        val confirmed = host.confirmDelete(targetName, recursive)
        if (!confirmed) throw BridgeException(BridgeErrorCode.CANCELLED, "Mazání zrušeno uživatelem.")

        val cancelFlag = registerOperation(opId)
        return try {
            withContext(Dispatchers.IO) {
                val ok = deleteInternal(resolved, recursive, opId, cancelFlag)
                JSONObject().put("deleted", ok)
            }
        } finally {
            activeOps.remove(opId)
        }
    }

    suspend fun zip(sourcesArr: JSONArray, destDirRef: String, archiveName: String, options: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            validateSafeEntryName(archiveName)
            val safeArchiveName = if (archiveName.endsWith(".zip", ignoreCase = true)) archiveName else "$archiveName.zip"
            val conflict = options?.optString("conflict", "error") ?: "error"
            val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            if (sourcesArr.length() == 0) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Seznam zdrojů pro ZIP je prázdný.")

            val cancelFlag = registerOperation(opId)
            try {
                val destDir = resolveExisting(destDirRef)
                val sourceRefs = buildList {
                    for (i in 0 until sourcesArr.length()) add(resolveExisting(sourcesArr.getString(i)))
                }

                var totalBytes = 0L
                var totalEntries = 0
                val outRef: String

                when (destDir) {
                    is ResolvedRef.Local -> {
                        if (!destDir.file.isDirectory) throw BridgeException(BridgeErrorCode.NOT_DIRECTORY, "Cíl není složka.")
                        val finalName = resolveTargetNameLocal(destDir.file, safeArchiveName, conflict)
                        val outFile = File(destDir.file, finalName)
                        val tmp = File(destDir.file, ".$finalName.${opId.take(6)}.tmp")
                        try {
                            ZipOutputStream(tmp.outputStream().buffered()).use { zos ->
                                for (src in sourceRefs) {
                                    val (b, e) = writeToZipRecursive(zos, src, "", opId, cancelFlag)
                                    totalBytes += b
                                    totalEntries += e
                                }
                            }
                            if (outFile.exists() && conflict == "overwrite") outFile.delete()
                            if (!tmp.renameTo(outFile)) {
                                tmp.copyTo(outFile, overwrite = true)
                                tmp.delete()
                            }
                        } catch (t: Throwable) {
                            tmp.delete()
                            throw t
                        }
                        outRef = outFile.canonicalPath
                    }
                    is ResolvedRef.Saf -> {
                        val finalName = resolveTargetNameSaf(destDir, safeArchiveName, conflict)
                        val docUri = DocumentsContract.createDocument(context.contentResolver, destDir.uri, "application/zip", finalName)
                            ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze vytvořit ZIP přes SAF.")
                        try {
                            context.contentResolver.openOutputStream(docUri, "wt")?.use { rawOut ->
                                ZipOutputStream(rawOut.buffered()).use { zos ->
                                    for (src in sourceRefs) {
                                        val (b, e) = writeToZipRecursive(zos, src, "", opId, cancelFlag)
                                        totalBytes += b
                                        totalEntries += e
                                    }
                                }
                            } ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze otevřít výstupní proud SAF.")
                        } catch (t: Throwable) {
                            runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                            throw t
                        }
                        outRef = docUri.toString()
                    }
                }

                JSONObject().apply {
                    put("ref", outRef)
                    put("bytes", totalBytes)
                    put("entries", totalEntries)
                    put("operationId", opId)
                }
            } finally {
                activeOps.remove(opId)
            }
        }

    suspend fun unzip(archiveRef: String, destDirRef: String, options: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            val conflict = options?.optString("conflict", "error") ?: "error"
            val opId = options?.optString("operationId")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val cancelFlag = registerOperation(opId)

            try {
                val archive = resolveExisting(archiveRef)
                val destDir = resolveExisting(destDirRef)
                if (destDir !is ResolvedRef.Local || !destDir.file.isDirectory) {
                    throw BridgeException(BridgeErrorCode.NOT_SUPPORTED, "Rozbalení vyžaduje lokální cílovou složku.")
                }

                val archiveName = when (archive) {
                    is ResolvedRef.Local -> archive.file.name
                    is ResolvedRef.Saf -> statSaf(archive).optString("name", "archiv.zip")
                }
                val baseFolderName = archiveName.removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "rozbaleno" }
                validateSafeEntryName(baseFolderName)

                val targetFolderName = resolveTargetNameLocal(destDir.file, baseFolderName, conflict)
                val targetDir = File(destDir.file, targetFolderName)
                if (targetDir.exists() && conflict == "overwrite") {
                    targetDir.deleteRecursively()
                }
                if (!targetDir.mkdirs() && !targetDir.isDirectory) {
                    throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze vytvořit cílovou složku '$targetFolderName'.")
                }
                val canonicalTarget = targetDir.canonicalFile

                var totalExpanded = 0L
                var entriesCount = 0

                try {
                    openInputStream(archive).use { rawIn ->
                        ZipInputStream(rawIn.buffered()).use { zis ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Rozbalování zrušeno.")
                                val entry = zis.nextEntry ?: break
                                entriesCount++
                                if (entriesCount > BridgeLimits.MAX_ZIP_ENTRIES) {
                                    throw BridgeException(BridgeErrorCode.TOO_LARGE, "Archiv překročil limit ${BridgeLimits.MAX_ZIP_ENTRIES} položek.")
                                }
                                val outFile = File(canonicalTarget, entry.name).canonicalFile
                                if (!outFile.toPath().startsWith(canonicalTarget.toPath())) {
                                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Zablokován Zip Slip pokus: ${entry.name}")
                                }
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Rozbalování zrušeno.")
                                            val r = zis.read(buf)
                                            if (r <= 0) break
                                            totalExpanded += r
                                            if (totalExpanded > BridgeLimits.MAX_ZIP_EXPANDED_BYTES) {
                                                throw BridgeException(BridgeErrorCode.TOO_LARGE, "Rozbalená data překročila limit 512 MiB.")
                                            }
                                            fos.write(buf, 0, r)
                                        }
                                    }
                                    emitProgress(opId, "unzip", "Rozbaluji", totalExpanded, null, entriesCount, null)
                                }
                                zis.closeEntry()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    canonicalTarget.deleteRecursively()
                    throw t
                }

                JSONObject().apply {
                    put("ref", canonicalTarget.path)
                    put("bytes", totalExpanded)
                    put("entries", entriesCount)
                    put("operationId", opId)
                }
            } finally {
                activeOps.remove(opId)
            }
        }

    fun cancelOperation(operationId: String): Boolean {
        val flag = activeOps[operationId] ?: return false
        flag.set(true)
        return true
    }

    suspend fun pickFile(options: JSONObject?): JSONArray {
        val mimeArr = options?.optJSONArray("mimeTypes")
        val mimes = buildList {
            if (mimeArr != null) {
                for (i in 0 until mimeArr.length()) add(mimeArr.getString(i))
            }
        }.ifEmpty { listOf("*/*") }
        val multiple = options?.optBoolean("multiple", false) ?: false
        val persist = options?.optBoolean("persist", true) ?: true

        val uris = host.launchFilePicker(mimes, multiple, persist)
        if (uris.isEmpty()) throw BridgeException(BridgeErrorCode.CANCELLED, "Výběr souboru zrušen.")

        return withContext(Dispatchers.IO) {
            JSONArray().apply {
                for (uri in uris) {
                    val entry = querySafDocumentDirect(uri)
                    put(entry)
                }
            }
        }
    }

    suspend fun pickDirectory(options: JSONObject?): JSONObject {
        if (!policy.safEnabled) {
            throw BridgeException(BridgeErrorCode.MODULE_DISABLED, "SAF není v této konfiguraci povolen.")
        }
        val persist = options?.optBoolean("persist", true) ?: true
        val uri = host.launchDirectoryPicker(persist)
            ?: throw BridgeException(BridgeErrorCode.CANCELLED, "Výběr složky zrušen.")
        return withContext(Dispatchers.IO) {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, docId)
            val label = querySafDisplayName(docUri) ?: docId
            RootInfo(
                ref = uri.toString(),
                name = "SAF: $label",
                kind = "saf",
                readable = true,
                writable = true,
                safUri = uri
            ).toJson()
        }
    }

    suspend fun releaseGrant(ref: String): Boolean = withContext(Dispatchers.IO) {
        if (!ref.startsWith("content://")) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "releaseGrant očekává content:// SAF URI.")
        }
        val uri = Uri.parse(ref)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.releasePersistableUriPermission(uri, flags)
            true
        }.getOrDefault(false)
    }

    suspend fun open(ref: String, mimeType: String?): Boolean {
        val resolved = withContext(Dispatchers.IO) { resolveExisting(ref) }
        val (uri, mime) = when (resolved) {
            is ResolvedRef.Local -> {
                val u = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", resolved.file)
                val m = mimeType ?: guessMimeFromName(resolved.file.name)
                u to m
            }
            is ResolvedRef.Saf -> {
                val m = mimeType ?: context.contentResolver.getType(resolved.uri) ?: "*/*"
                resolved.uri to m
            }
        }
        return host.openExternalFile(uri, mime)
    }

    suspend fun share(refsArr: JSONArray): Boolean {
        if (refsArr.length() == 0) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Žádné soubory ke sdílení.")
        val uris = withContext(Dispatchers.IO) {
            buildList {
                for (i in 0 until refsArr.length()) {
                    when (val resolved = resolveExisting(refsArr.getString(i))) {
                        is ResolvedRef.Local -> add(
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", resolved.file)
                        )
                        is ResolvedRef.Saf -> add(resolved.uri)
                    }
                }
            }
        }
        return host.shareFiles(uris)
    }

    suspend fun getThumbnail(ref: String, options: JSONObject?): Any = withContext(Dispatchers.IO) {
        val width = (options?.optInt("width", 128) ?: 128).coerceIn(16, 512)
        val height = (options?.optInt("height", 128) ?: 128).coerceIn(16, 512)
        val resolved = resolveExisting(ref)
        val mime = when (resolved) {
            is ResolvedRef.Local -> guessMimeFromName(resolved.file.name)
            is ResolvedRef.Saf -> context.contentResolver.getType(resolved.uri) ?: "application/octet-stream"
        }
        if (!mime.startsWith("image/") || mime == "image/svg+xml") return@withContext JSONObject.NULL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInputStream(resolved).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext JSONObject.NULL

        var sample = 1
        while (bounds.outWidth / sample > width * 2 || bounds.outHeight / sample > height * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = openInputStream(resolved).use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return@withContext JSONObject.NULL

        val scaled = Bitmap.createScaledBitmap(bmp, min(width, bmp.width), min(height, bmp.height), true)
        if (scaled != bmp) bmp.recycle()
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
        scaled.recycle()
        "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    suspend fun getContentUrl(ref: String): String = withContext(Dispatchers.IO) {
        val resolved = resolveExisting(ref)
        val (mime, size) = when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory) throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Nelze vytvořit URL pro složku.")
                guessMimeFromName(resolved.file.name) to resolved.file.length()
            }
            is ResolvedRef.Saf -> {
                val s = statSaf(resolved)
                if (s.optString("kind") == "directory") throw BridgeException(BridgeErrorCode.IS_DIRECTORY, "Nelze vytvořit URL pro složku.")
                (s.optString("mimeType").takeIf { it.isNotBlank() } ?: "application/octet-stream") to
                    if (s.isNull("size")) null else s.getLong("size")
            }
        }
        if (mime.lowercase() in executableContentMimeTypes) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Spustitelné typy (HTML/JS/SVG) nejsou přes getContentUrl povoleny.")
        }
        val token = UUID.randomUUID().toString().replace("-", "")
        contentMediaRegistry[token] = MediaEntry(token, ref, mime, size)
        host.registerContentMedia(token, ref, mime, size)
        "https://appassets.androidplatform.net/__bridge_media__/$token"
    }

    fun revokeContentUrl(url: String): Boolean {
        val prefix = "https://appassets.androidplatform.net/__bridge_media__/"
        if (!url.startsWith(prefix)) return false
        val token = url.removePrefix(prefix)
        val removed = contentMediaRegistry.remove(token) != null
        host.revokeContentMedia(token)
        return removed
    }

    fun openStreamForToken(token: String): Triple<InputStream, String, Long?>? {
        val entry = contentMediaRegistry[token] ?: return null
        val resolved = runCatching { resolveExisting(entry.ref) }.getOrNull() ?: return null
        val stream = runCatching { openInputStream(resolved) }.getOrNull() ?: return null
        return Triple(stream, entry.mimeType, entry.sizeBytes)
    }

    // ---- Helpers & Security Confinement ----

    private fun resolveExisting(ref: String): ResolvedRef {
        if (ref.isBlank()) throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Ref nesmí být prázdný.")
        if (ref.startsWith("content://")) {
            if (!policy.safEnabled) throw BridgeException(BridgeErrorCode.MODULE_DISABLED, "SAF je vypnutý.")
            val uri = Uri.parse(ref)
            val root = findMatchingSafRoot(uri)
                ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "SAF URI nemá platné oprávnění.")
            val docId = runCatching {
                if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri)
                else DocumentsContract.getTreeDocumentId(uri)
            }.getOrElse { throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatné SAF URI.") }
            val docUri = if (DocumentsContract.isDocumentUri(context, uri)) uri
            else DocumentsContract.buildDocumentUriUsingTree(root.safUri!!, docId)
            // Verify existence
            context.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use {
                if (!it.moveToFirst()) throw BridgeException(BridgeErrorCode.NOT_FOUND, "SAF objekt neexistuje.")
            } ?: throw BridgeException(BridgeErrorCode.NOT_FOUND, "SAF objekt neexistuje.")
            return ResolvedRef.Saf(docUri, root.safUri!!, docId, root)
        }

        val rawFile = File(ref)
        if (Files.isSymbolicLink(rawFile.toPath())) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Přístup k symlinkům je zakázán.")
        }
        val canonical = rawFile.canonicalFile
        if (isForbiddenOrProtectedFile(canonical)) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Přístup k chráněné cestě je zakázán.")
        }
        val root = findMatchingLocalRootForCandidate(canonical)
            ?: throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Cesta '$ref' je mimo povolené kořeny.")
        if (!canonical.exists()) {
            throw BridgeException(BridgeErrorCode.NOT_FOUND, "Soubor nebo složka '$ref' neexistuje.")
        }
        return ResolvedRef.Local(canonical, root)
    }

    private fun findMatchingLocalRootForCandidate(candidate: File): RootInfo? {
        val c = candidate.canonicalFile
        return computeRoots()
            .filter { it.fileDir != null }
            .sortedByDescending { it.fileDir!!.path.length }
            .firstOrNull { isInsideRoot(c, it.fileDir!!) }
    }

    private fun findMatchingSafRoot(uri: Uri): RootInfo? {
        val authority = uri.authority ?: return null
        return computeRoots()
            .filter { it.safUri != null && it.safUri.authority == authority }
            .firstOrNull { root ->
                val treeId = DocumentsContract.getTreeDocumentId(root.safUri)
                val uriStr = uri.toString()
                uriStr == root.safUri.toString() || uriStr.contains("/tree/${Uri.encode(treeId)}")
            }
    }

    private fun isInsideRoot(candidate: File, rootDir: File): Boolean {
        val cPath = candidate.canonicalFile.toPath()
        val rPath = rootDir.canonicalFile.toPath()
        return cPath.startsWith(rPath)
    }

    private fun isForbiddenOrProtectedFile(file: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrDefault(file)
        val cPath = canonical.toPath()
        for (forbidden in policy.forbiddenRoots) {
            val fPath = runCatching { forbidden.canonicalFile.toPath() }.getOrNull() ?: continue
            if (cPath.startsWith(fPath)) return true
        }
        val normalized = canonical.path.replace('\\', '/')
        val externalBase = Environment.getExternalStorageDirectory().path.replace('\\', '/')
        val restrictedData = "$externalBase/Android/data"
        val restrictedObb = "$externalBase/Android/obb"
        if (normalized == restrictedData || normalized.startsWith("$restrictedData/")) {
            val ownData = "$restrictedData/${context.packageName}"
            if (normalized != ownData && !normalized.startsWith("$ownData/")) return true
        }
        if (normalized == restrictedObb || normalized.startsWith("$restrictedObb/")) {
            val ownObb = "$restrictedObb/${context.packageName}"
            if (normalized != ownObb && !normalized.startsWith("$ownObb/")) return true
        }
        return false
    }

    private fun computeParentRef(resolved: ResolvedRef.Local): String? {
        val rootPath = resolved.root.fileDir!!.canonicalPath
        if (resolved.file.canonicalPath == rootPath) return null
        val parent = resolved.file.parentFile?.canonicalFile ?: return null
        return if (isInsideRoot(parent, resolved.root.fileDir)) parent.path else null
    }

    private fun localToEntry(file: File, parentRef: String?): JSONObject {
        val isDir = file.isDirectory
        val mime = if (isDir) null else guessMimeFromName(file.name)
        return JSONObject().apply {
            put("ref", file.canonicalPath)
            put("parentRef", parentRef ?: JSONObject.NULL)
            put("name", file.name)
            put("kind", if (isDir) "directory" else "file")
            put("size", if (isDir) JSONObject.NULL else file.length())
            put("modifiedAt", file.lastModified())
            put("mimeType", mime ?: JSONObject.NULL)
            put("hidden", file.name.startsWith(".") || file.isHidden)
            put("readable", file.canRead())
            put("writable", file.canWrite())
        }
    }

    private fun statSaf(resolved: ResolvedRef.Saf): JSONObject {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        context.contentResolver.query(resolved.uri, projection, null, null, null)?.use { c ->
            if (!c.moveToFirst()) throw BridgeException(BridgeErrorCode.NOT_FOUND, "SAF dokument nenalezen.")
            val name = c.getString(1) ?: resolved.docId
            val mime = c.getString(2)
            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
            val size = if (c.isNull(3) || isDir) null else c.getLong(3)
            val mod = if (c.isNull(4)) null else c.getLong(4)
            val flags = if (c.isNull(5)) 0 else c.getInt(5)
            return JSONObject().apply {
                put("ref", resolved.uri.toString())
                put("parentRef", if (resolved.uri.toString() == resolved.root.ref) JSONObject.NULL else resolved.root.ref)
                put("name", name)
                put("kind", if (isDir) "directory" else "file")
                put("size", size ?: JSONObject.NULL)
                put("modifiedAt", mod ?: JSONObject.NULL)
                put("mimeType", if (isDir) JSONObject.NULL else (mime ?: "application/octet-stream"))
                put("hidden", name.startsWith("."))
                put("readable", resolved.root.readable)
                put("writable", (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 || resolved.root.writable)
            }
        }
        throw BridgeException(BridgeErrorCode.NOT_FOUND, "Nelze načíst metadata SAF.")
    }

    private fun listSafChildren(parent: ResolvedRef.Saf, includeHidden: Boolean): List<JSONObject> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parent.treeUri, parent.docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        val out = mutableListOf<JSONObject>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: docId
                val hidden = name.startsWith(".")
                if (!includeHidden && hidden) continue
                val mime = c.getString(2)
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (c.isNull(3) || isDir) null else c.getLong(3)
                val mod = if (c.isNull(4)) null else c.getLong(4)
                val flags = if (c.isNull(5)) 0 else c.getInt(5)
                val childUri = DocumentsContract.buildDocumentUriUsingTree(parent.treeUri, docId)
                out.add(JSONObject().apply {
                    put("ref", childUri.toString())
                    put("parentRef", parent.uri.toString())
                    put("name", name)
                    put("kind", if (isDir) "directory" else "file")
                    put("size", size ?: JSONObject.NULL)
                    put("modifiedAt", mod ?: JSONObject.NULL)
                    put("mimeType", if (isDir) JSONObject.NULL else (mime ?: "application/octet-stream"))
                    put("hidden", hidden)
                    put("readable", parent.root.readable)
                    put("writable", (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 || parent.root.writable)
                })
            }
        }
        return out
    }

    private fun querySafDocumentDirect(uri: Uri): JSONObject {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        var name = uri.lastPathSegment ?: "soubor"
        var size: Long? = null
        var mod: Long? = null
        val mime = context.contentResolver.getType(uri)
        context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(2)) size = c.getLong(2)
                if (!c.isNull(3)) mod = c.getLong(3)
            }
        }
        return JSONObject().apply {
            put("ref", uri.toString())
            put("parentRef", JSONObject.NULL)
            put("name", name)
            put("kind", if (mime == DocumentsContract.Document.MIME_TYPE_DIR) "directory" else "file")
            put("size", size ?: JSONObject.NULL)
            put("modifiedAt", mod ?: JSONObject.NULL)
            put("mimeType", mime ?: "application/octet-stream")
            put("hidden", name.startsWith("."))
            put("readable", true)
            put("writable", false)
        }
    }

    private fun querySafDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private suspend fun resolveTargetNameLocal(destDir: File, desiredName: String, conflict: String): String {
        val existing = File(destDir, desiredName)
        if (!existing.exists()) return desiredName
        when (conflict) {
            "error" -> throw BridgeException(BridgeErrorCode.ALREADY_EXISTS, "Cíl '$desiredName' již existuje.")
            "overwrite" -> {
                if (!host.confirmOverwrite(desiredName)) {
                    throw BridgeException(BridgeErrorCode.CANCELLED, "Přepsání zrušeno uživatelem.")
                }
                return desiredName
            }
            "rename" -> {
                val dot = desiredName.lastIndexOf('.')
                val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
                val ext = if (dot > 0) desiredName.substring(dot) else ""
                var idx = 1
                while (true) {
                    val cand = "$base ($idx)$ext"
                    if (!File(destDir, cand).exists()) return cand
                    idx++
                }
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámá konfliktní politika: $conflict")
        }
    }

    private suspend fun resolveTargetNameSaf(destDir: ResolvedRef.Saf, desiredName: String, conflict: String): String {
        val existingNames = listSafChildren(destDir, includeHidden = true).map { it.getString("name") }.toSet()
        if (desiredName !in existingNames) return desiredName
        when (conflict) {
            "error" -> throw BridgeException(BridgeErrorCode.ALREADY_EXISTS, "Cíl '$desiredName' již existuje.")
            "overwrite" -> {
                if (!host.confirmOverwrite(desiredName)) {
                    throw BridgeException(BridgeErrorCode.CANCELLED, "Přepsání zrušeno uživatelem.")
                }
                return desiredName
            }
            "rename" -> {
                val dot = desiredName.lastIndexOf('.')
                val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
                val ext = if (dot > 0) desiredName.substring(dot) else ""
                var idx = 1
                while (true) {
                    val cand = "$base ($idx)$ext"
                    if (cand !in existingNames) return cand
                    idx++
                }
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neznámá konfliktní politika: $conflict")
        }
    }

    private fun copyLocalRecursive(
        src: File,
        dst: File,
        opId: String,
        kind: String,
        cancelFlag: AtomicBoolean,
        onTotals: (Long, Int) -> Unit
    ): Pair<Long, Int> {
        var bytesDone = 0L
        var entriesDone = 0
        val buf = ByteArray(64 * 1024)

        fun copyNode(s: File, d: File) {
            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Operace zrušena.")
            if (Files.isSymbolicLink(s.toPath())) throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "Symlink přeskočen.")
            if (s.isDirectory) {
                if (!d.exists() && !d.mkdirs()) throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze vytvořit ${d.name}")
                entriesDone++
                s.listFiles()?.forEach { child ->
                    copyNode(child, File(d, child.name))
                }
            } else {
                d.parentFile?.mkdirs()
                val total = s.length()
                FileInputStream(s).use { input ->
                    FileOutputStream(d).use { output ->
                        while (true) {
                            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Operace zrušena.")
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            bytesDone += r
                            if (bytesDone % (256 * 1024) < 64 * 1024) {
                                emitProgress(opId, kind, "Kopíruji ${s.name}", bytesDone, total, entriesDone, null)
                            }
                        }
                    }
                }
                entriesDone++
                emitProgress(opId, kind, "Zkopírováno ${s.name}", bytesDone, total, entriesDone, null)
            }
        }

        copyNode(src, dst)
        onTotals(bytesDone, entriesDone)
        return bytesDone to entriesDone
    }

    private fun copyCrossProviderRecursive(
        source: ResolvedRef,
        destDir: ResolvedRef,
        targetName: String,
        opId: String,
        kind: String,
        cancelFlag: AtomicBoolean
    ): Triple<String, Long, Int> {
        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Operace zrušena.")
        val isDir = when (source) {
            is ResolvedRef.Local -> source.file.isDirectory
            is ResolvedRef.Saf -> statSaf(source).optString("kind") == "directory"
        }

        if (isDir) {
            val createdDirRef = when (destDir) {
                is ResolvedRef.Local -> {
                    val d = File(destDir.file, targetName)
                    d.mkdirs()
                    d.canonicalPath
                }
                is ResolvedRef.Saf -> {
                    val u = DocumentsContract.createDocument(
                        context.contentResolver, destDir.uri, DocumentsContract.Document.MIME_TYPE_DIR, targetName
                    ) ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze vytvořit SAF složku.")
                    u.toString()
                }
            }
            val createdDest = resolveExisting(createdDirRef)
            var bytes = 0L
            var entries = 1
            val childrenRefs = when (source) {
                is ResolvedRef.Local -> source.file.listFiles()?.map { it.canonicalPath to it.name } ?: emptyList()
                is ResolvedRef.Saf -> listSafChildren(source, true).map { it.getString("ref") to it.getString("name") }
            }
            for ((childRef, childName) in childrenRefs) {
                val childSrc = resolveExisting(childRef)
                val (_, b, e) = copyCrossProviderRecursive(childSrc, createdDest, childName, opId, kind, cancelFlag)
                bytes += b
                entries += e
            }
            return Triple(createdDirRef, bytes, entries)
        } else {
            val mime = when (source) {
                is ResolvedRef.Local -> guessMimeFromName(source.file.name)
                is ResolvedRef.Saf -> context.contentResolver.getType(source.uri) ?: "application/octet-stream"
            }
            val outRef: String
            val outStream: OutputStream = when (destDir) {
                is ResolvedRef.Local -> {
                    val f = File(destDir.file, targetName)
                    outRef = f.canonicalPath
                    FileOutputStream(f)
                }
                is ResolvedRef.Saf -> {
                    val u = DocumentsContract.createDocument(context.contentResolver, destDir.uri, mime, targetName)
                        ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze vytvořit SAF soubor.")
                    outRef = u.toString()
                    context.contentResolver.openOutputStream(u, "wt")
                        ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze zapsat do SAF.")
                }
            }
            var copied = 0L
            val buf = ByteArray(64 * 1024)
            openInputStream(source).use { input ->
                outStream.use { output ->
                    while (true) {
                        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Operace zrušena.")
                        val r = input.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                        copied += r
                    }
                }
            }
            emitProgress(opId, kind, "Přeneseno $targetName", copied, null, 1, null)
            return Triple(outRef, copied, 1)
        }
    }

    private fun deleteInternal(
        resolved: ResolvedRef,
        recursive: Boolean,
        opId: String,
        cancelFlag: AtomicBoolean
    ): Boolean {
        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "Mazání zrušeno.")
        return when (resolved) {
            is ResolvedRef.Local -> {
                if (resolved.file.isDirectory && !recursive && (resolved.file.listFiles()?.isNotEmpty() == true)) {
                    throw BridgeException(BridgeErrorCode.IO_ERROR, "Adresář není prázdný (použij recursive: true).")
                }
                emitProgress(opId, "delete", "Mažu ${resolved.file.name}", 0L, null, 1, null)
                if (recursive) resolved.file.deleteRecursively() else resolved.file.delete()
            }
            is ResolvedRef.Saf -> {
                if (!recursive && statSaf(resolved).optString("kind") == "directory" && listSafChildren(resolved, true).isNotEmpty()) {
                    throw BridgeException(BridgeErrorCode.IO_ERROR, "SAF adresář není prázdný (použij recursive: true).")
                }
                DocumentsContract.deleteDocument(context.contentResolver, resolved.uri)
            }
        }
    }

    private fun deleteWithoutPromptInternal(resolved: ResolvedRef, recursive: Boolean): Boolean = when (resolved) {
        is ResolvedRef.Local -> if (recursive) resolved.file.deleteRecursively() else resolved.file.delete()
        is ResolvedRef.Saf -> DocumentsContract.deleteDocument(context.contentResolver, resolved.uri)
    }

    private fun writeToZipRecursive(
        zos: ZipOutputStream,
        source: ResolvedRef,
        prefix: String,
        opId: String,
        cancelFlag: AtomicBoolean
    ): Pair<Long, Int> {
        if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "ZIP operace zrušena.")
        var bytes = 0L
        var entries = 0
        val buf = ByteArray(64 * 1024)

        when (source) {
            is ResolvedRef.Local -> {
                val entryName = if (prefix.isEmpty()) source.file.name else "$prefix/${source.file.name}"
                if (source.file.isDirectory) {
                    zos.putNextEntry(ZipEntry("$entryName/"))
                    zos.closeEntry()
                    entries++
                    source.file.listFiles()?.forEach { child ->
                        if (!Files.isSymbolicLink(child.toPath())) {
                            val (b, e) = writeToZipRecursive(zos, ResolvedRef.Local(child, source.root), entryName, opId, cancelFlag)
                            bytes += b
                            entries += e
                        }
                    }
                } else {
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(source.file).use { input ->
                        while (true) {
                            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "ZIP operace zrušena.")
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                            bytes += r
                        }
                    }
                    zos.closeEntry()
                    entries++
                    emitProgress(opId, "zip", "Komprimuji ${source.file.name}", bytes, null, entries, null)
                }
            }
            is ResolvedRef.Saf -> {
                val meta = statSaf(source)
                val name = meta.getString("name")
                val entryName = if (prefix.isEmpty()) name else "$prefix/$name"
                if (meta.getString("kind") == "directory") {
                    zos.putNextEntry(ZipEntry("$entryName/"))
                    zos.closeEntry()
                    entries++
                    listSafChildren(source, true).forEach { child ->
                        val childUri = Uri.parse(child.getString("ref"))
                        val childId = DocumentsContract.getDocumentId(childUri)
                        val (b, e) = writeToZipRecursive(
                            zos, ResolvedRef.Saf(childUri, source.treeUri, childId, source.root), entryName, opId, cancelFlag
                        )
                        bytes += b
                        entries += e
                    }
                } else {
                    zos.putNextEntry(ZipEntry(entryName))
                    openInputStream(source).use { input ->
                        while (true) {
                            if (cancelFlag.get()) throw BridgeException(BridgeErrorCode.CANCELLED, "ZIP operace zrušena.")
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                            bytes += r
                        }
                    }
                    zos.closeEntry()
                    entries++
                }
            }
        }
        return bytes to entries
    }

    private fun openInputStream(resolved: ResolvedRef): InputStream = when (resolved) {
        is ResolvedRef.Local -> FileInputStream(resolved.file)
        is ResolvedRef.Saf -> context.contentResolver.openInputStream(resolved.uri)
            ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Nelze otevřít SAF vstupní proud.")
    }

    private fun atomicWriteLocal(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw BridgeException(BridgeErrorCode.IO_ERROR, "Chybí rodičovský adresář.")
        val tmp = File(parent, ".${target.name}.${UUID.randomUUID().toString().take(6)}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun validateSafeEntryName(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\') || name.contains('\u0000')) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatný název položky: '$name'")
        }
    }

    private fun readLimitedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var total = 0
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            total += r
            if (total > maxBytes) throw BridgeException(BridgeErrorCode.TOO_LARGE, "Soubor přesahuje limit $maxBytes B.")
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(8192)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val r = input.read(skipBuf, 0, min(skipBuf.size.toLong(), remaining).toInt())
                if (r <= 0) break
                remaining -= r
            }
        }
    }

    private fun guessMimeFromName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "json" -> "application/json"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "html", "htm" -> "text/html"
            "md" -> "text/markdown"
            "svg" -> "image/svg+xml"
            "ts" -> "text/typescript"
            else -> "application/octet-stream"
        }
    }

    private fun buildEntryComparator(sort: String, descending: Boolean): Comparator<JSONObject> {
        return Comparator { a, b ->
            val aDir = a.optString("kind") == "directory"
            val bDir = b.optString("kind") == "directory"
            if (aDir != bDir) return@Comparator if (aDir) -1 else 1
            val cmp = when (sort) {
                "size" -> (a.optLong("size", -1L)).compareTo(b.optLong("size", -1L))
                "modified" -> (a.optLong("modifiedAt", -1L)).compareTo(b.optLong("modifiedAt", -1L))
                else -> a.optString("name").compareTo(b.optString("name"), ignoreCase = true)
            }
            if (descending) -cmp else cmp
        }
    }

    private fun encodeCursor(offset: Int): String =
        Base64.encodeToString(offset.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun decodeCursor(cursor: String?): Int {
        if (cursor == null) return 0
        return runCatching {
            val s = String(Base64.decode(cursor, Base64.DEFAULT), Charsets.UTF_8)
            s.toInt().coerceAtLeast(0)
        }.getOrElse {
            throw BridgeException(BridgeErrorCode.INVALID_ARGUMENT, "Neplatný kurzor stránkování.")
        }
    }

    private fun registerOperation(opId: String): AtomicBoolean {
        val flag = AtomicBoolean(false)
        if (activeOps.putIfAbsent(opId, flag) != null) {
            throw BridgeException(BridgeErrorCode.BUSY, "Operace s ID '$opId' již běží.")
        }
        return flag
    }

    private fun emitProgress(
        operationId: String,
        kind: String,
        phase: String,
        bytesDone: Long,
        bytesTotal: Long?,
        entriesDone: Int,
        entriesTotal: Int?
    ) {
        emitEvent(
            "operationProgress",
            JSONObject().apply {
                put("operationId", operationId)
                put("kind", kind)
                put("phase", phase)
                put("bytesDone", bytesDone)
                put("bytesTotal", bytesTotal ?: JSONObject.NULL)
                put("entriesDone", entriesDone)
                put("entriesTotal", entriesTotal ?: JSONObject.NULL)
            }
        )
    }

}
