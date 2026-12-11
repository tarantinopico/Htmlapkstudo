package com.example.builder

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Deterministic APK ZIP writer that supports STORED entry alignment (4-byte for resources.arsc
 * and uncompressed assets, 16384-byte (16 KB) for .so libraries), deduplication, CRC-32
 * calculation, and streaming writes before apksig signing.
 */
object ApkZipAligner {

    private val UNCOMPRESSED_EXTENSIONS = setOf(
        "arsc", "png", "jpg", "jpeg", "webp", "gif",
        "ttf", "otf", "woff", "woff2",
        "mp3", "ogg", "wav", "m4a", "mp4", "webm", "so"
    )

    fun shouldStoreUncompressed(name: String, templateMethod: Int? = null): Boolean {
        if (name == "resources.arsc") return true
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in UNCOMPRESSED_EXTENSIONS) return true
        return templateMethod == ZipEntry.STORED
    }

    /**
     * Writes an aligned, unsigned APK from [templateApk] applying [replacements], [additions],
     * and skipping any entries matching [skipPredicate].
     */
    fun writeAlignedApk(
        templateApk: File,
        outputUnsignedApk: File,
        replacements: Map<String, ByteArray>,
        additions: Map<String, () -> InputStream>,
        skipPredicate: (String) -> Boolean,
        onEntryWritten: ((String, Int, Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false }
    ) {
        val seen = HashSet<String>()
        val tempUnaligned = File(outputUnsignedApk.parentFile, "${outputUnsignedApk.name}.unaligned.tmp")
        try {
            ZipFile(templateApk).use { zipFile ->
                val templateEntries = zipFile.entries().toList()
                val totalWork = templateEntries.size + additions.size
                var processed = 0

                ZipOutputStream(tempUnaligned.outputStream().buffered()).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)

                    for (entry in templateEntries) {
                        if (isCancelled()) throw InterruptedException("Build cancelled")
                        val name = entry.name
                        if (entry.isDirectory || skipPredicate(name) || !seen.add(name)) {
                            processed++
                            continue
                        }

                        val overrideBytes = replacements[name]
                        val store = shouldStoreUncompressed(name, entry.method)
                        if (overrideBytes != null) {
                            writeBytesEntry(zos, name, overrideBytes, store)
                        } else {
                            zipFile.getInputStream(entry).use { input ->
                                if (store) {
                                    // Stream into temp buffer or compute CRC/size directly
                                    if (entry.method == ZipEntry.STORED && entry.crc >= 0 && entry.size >= 0) {
                                        writeStreamStoredKnown(zos, name, input, entry.size, entry.crc)
                                    } else {
                                        val bytes = input.readBytes()
                                        writeBytesEntry(zos, name, bytes, store = true)
                                    }
                                } else {
                                    val newEntry = ZipEntry(name).apply {
                                        method = ZipEntry.DEFLATED
                                        time = 0L
                                    }
                                    zos.putNextEntry(newEntry)
                                    input.copyTo(zos, 64 * 1024)
                                    zos.closeEntry()
                                }
                            }
                        }
                        processed++
                        onEntryWritten?.invoke(name, processed, totalWork)
                    }

                    for ((name, streamProvider) in additions) {
                        if (isCancelled()) throw InterruptedException("Build cancelled")
                        if (skipPredicate(name) || !seen.add(name)) {
                            processed++
                            continue
                        }
                        val store = shouldStoreUncompressed(name)
                        streamProvider().use { input ->
                            if (store) {
                                val bytes = input.readBytes()
                                writeBytesEntry(zos, name, bytes, store = true)
                            } else {
                                val newEntry = ZipEntry(name).apply {
                                    method = ZipEntry.DEFLATED
                                    time = 0L
                                }
                                zos.putNextEntry(newEntry)
                                input.copyTo(zos, 64 * 1024)
                                zos.closeEntry()
                            }
                        }
                        processed++
                        onEntryWritten?.invoke(name, processed, totalWork)
                    }
                }
            }

            alignZip(tempUnaligned, outputUnsignedApk, isCancelled)
        } finally {
            tempUnaligned.delete()
        }
    }

    private fun writeBytesEntry(zos: ZipOutputStream, name: String, data: ByteArray, store: Boolean) {
        val entry = ZipEntry(name).apply {
            time = 0L
            if (store) {
                method = ZipEntry.STORED
                size = data.size.toLong()
                compressedSize = data.size.toLong()
                val crc32 = CRC32().apply { update(data) }
                crc = crc32.value
            } else {
                method = ZipEntry.DEFLATED
            }
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun writeStreamStoredKnown(
        zos: ZipOutputStream,
        name: String,
        input: InputStream,
        size: Long,
        crc: Long
    ) {
        val entry = ZipEntry(name).apply {
            time = 0L
            method = ZipEntry.STORED
            this.size = size
            this.compressedSize = size
            this.crc = crc
        }
        zos.putNextEntry(entry)
        input.copyTo(zos, 64 * 1024)
        zos.closeEntry()
    }

    /**
     * Rewrites [inputZip] into [alignedZip] so every STORED entry's data payload starts
     * at a 4-byte boundary (4096-byte boundary for .so files) per Android zipalign specification.
     */
    fun alignZip(inputZip: File, alignedZip: File, isCancelled: () -> Boolean = { false }) {
        val centralHeaders = mutableListOf<CentralDirRecord>()
        var currentOffset = 0L

        ZipFile(inputZip).use { zf ->
            FileOutputStream(alignedZip).buffered().use { fos ->
                val entries = zf.entries().toList()
                // Read raw compressed/uncompressed bytes cleanly via raw ZIP parsing or ZipFile
                // Using ZipFile to read decompressed entries and re-storing or deflating cleanly guarantees
                // exact LFH + data + CD offsets without Data Descriptor ambiguity.
                for (entry in entries) {
                    if (isCancelled()) throw InterruptedException("Build cancelled")
                    if (entry.isDirectory) continue

                    val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
                    val isStored = entry.method == ZipEntry.STORED
                    val alignment = when {
                        !isStored -> 0
                        entry.name.endsWith(".so") -> 16384
                        else -> 4
                    }

                    val payloadStream = zf.getInputStream(entry)
                    val rawPayload: ByteArray
                    val crcValue: Long
                    val uncompressedSize: Long
                    val compressedSize: Long
                    val methodCode: Int

                    if (isStored) {
                        rawPayload = payloadStream.use { it.readBytes() }
                        uncompressedSize = rawPayload.size.toLong()
                        compressedSize = uncompressedSize
                        crcValue = if (entry.crc >= 0) entry.crc else CRC32().apply { update(rawPayload) }.value
                        methodCode = ZipEntry.STORED
                    } else {
                        val plain = payloadStream.use { it.readBytes() }
                        uncompressedSize = plain.size.toLong()
                        crcValue = CRC32().apply { update(plain) }.value
                        rawPayload = deflateRaw(plain)
                        compressedSize = rawPayload.size.toLong()
                        methodCode = ZipEntry.DEFLATED
                    }

                    val baseHeaderLen = 30 + nameBytes.size
                    val extraPadLen = if (alignment > 0) {
                        val dataStartWithoutPad = currentOffset + baseHeaderLen
                        val rem = (dataStartWithoutPad % alignment).toInt()
                        if (rem == 0) 0 else alignment - rem
                    } else {
                        0
                    }

                    val extraBytes = if (extraPadLen > 0) ByteArray(extraPadLen) else ByteArray(0)
                    val lfhOffset = currentOffset

                    val lfh = ByteBuffer.allocate(30 + nameBytes.size + extraBytes.size)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    lfh.putInt(0x04034B50) // LFH signature
                    lfh.putShort(20) // version needed
                    lfh.putShort(0x0800.toShort()) // UTF-8 flag
                    lfh.putShort(methodCode.toShort())
                    lfh.putShort(0) // mod time
                    lfh.putShort(0x0021.toShort()) // mod date (1980-01-01)
                    lfh.putInt(crcValue.toInt())
                    lfh.putInt(compressedSize.toInt())
                    lfh.putInt(uncompressedSize.toInt())
                    lfh.putShort(nameBytes.size.toShort())
                    lfh.putShort(extraBytes.size.toShort())
                    lfh.put(nameBytes)
                    lfh.put(extraBytes)

                    val lfhArray = lfh.array()
                    fos.write(lfhArray)
                    fos.write(rawPayload)
                    currentOffset += lfhArray.size + rawPayload.size

                    centralHeaders.add(
                        CentralDirRecord(
                            nameBytes = nameBytes,
                            method = methodCode,
                            crc = crcValue,
                            compressedSize = compressedSize,
                            uncompressedSize = uncompressedSize,
                            localHeaderOffset = lfhOffset
                        )
                    )
                }

                val cdStart = currentOffset
                var cdSize = 0L
                for (rec in centralHeaders) {
                    val cdh = ByteBuffer.allocate(46 + rec.nameBytes.size)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    cdh.putInt(0x02014B50) // CDH signature
                    cdh.putShort(20) // version made by
                    cdh.putShort(20) // version needed
                    cdh.putShort(0x0800.toShort()) // UTF-8 flag
                    cdh.putShort(rec.method.toShort())
                    cdh.putShort(0) // mod time
                    cdh.putShort(0x0021.toShort()) // mod date
                    cdh.putInt(rec.crc.toInt())
                    cdh.putInt(rec.compressedSize.toInt())
                    cdh.putInt(rec.uncompressedSize.toInt())
                    cdh.putShort(rec.nameBytes.size.toShort())
                    cdh.putShort(0) // extra length
                    cdh.putShort(0) // comment length
                    cdh.putShort(0) // disk number
                    cdh.putShort(0) // internal attrs
                    cdh.putInt(0) // external attrs
                    cdh.putInt(rec.localHeaderOffset.toInt())
                    cdh.put(rec.nameBytes)
                    val arr = cdh.array()
                    fos.write(arr)
                    cdSize += arr.size
                }

                val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
                eocd.putInt(0x06054B50) // EOCD signature
                eocd.putShort(0) // disk number
                eocd.putShort(0) // cd start disk
                eocd.putShort(centralHeaders.size.toShort())
                eocd.putShort(centralHeaders.size.toShort())
                eocd.putInt(cdSize.toInt())
                eocd.putInt(cdStart.toInt())
                eocd.putShort(0) // comment length
                fos.write(eocd.array())
            }
        }
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buffer = ByteArray(16384)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            out.write(buffer, 0, count)
        }
        deflater.end()
        return out.toByteArray()
    }

    private data class CentralDirRecord(
        val nameBytes: ByteArray,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long
    )

    /**
     * Verifies that all STORED entries in [apkFile] are properly aligned (4 bytes, 4096 for .so).
     */
    fun verifyAlignment(apkFile: File): Boolean {
        FileInputStream(apkFile).buffered().use { fis ->
            val bytes = fis.readBytes()
            var offset = 0
            while (offset + 30 <= bytes.size) {
                val sig = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (sig != 0x04034B50) break
                val method = ByteBuffer.wrap(bytes, offset + 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val compSize = ByteBuffer.wrap(bytes, offset + 18, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val nameLen = ByteBuffer.wrap(bytes, offset + 26, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val extraLen = ByteBuffer.wrap(bytes, offset + 28, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val name = String(bytes, offset + 30, nameLen, Charsets.UTF_8)
                val dataOffset = offset + 30 + nameLen + extraLen
                if (method == ZipEntry.STORED) {
                    val req = if (name.endsWith(".so")) 16384 else 4
                    if (dataOffset % req != 0) return false
                }
                offset = (dataOffset + compSize).toInt()
            }
            return true
        }
    }
}
