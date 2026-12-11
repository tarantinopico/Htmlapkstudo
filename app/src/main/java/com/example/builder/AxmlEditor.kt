package com.example.builder

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin parser and editor for Android Binary XML (AXML / ResXMLTree).
 * Preserves resource ID mappings, namespace structure, and typed attribute values
 * while allowing safe updates to package, label, version, orientation, authorities,
 * debuggable flag, and uses-permission declarations.
 */
object AxmlEditor {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_CDATA_TYPE = 0x0104
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val UTF8_FLAG = 0x00000100

    private const val TYPE_NULL = 0x00
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    // Well-known Android framework attribute resource IDs (android.R.attr.*)
    private val KNOWN_ATTR_RESOURCE_IDS = mapOf(
        "theme" to 0x01010000,
        "label" to 0x01010001,
        "icon" to 0x01010002,
        "name" to 0x01010003,
        "exported" to 0x01010010,
        "debuggable" to 0x0101000f,
        "authorities" to 0x01010018,
        "grantUriPermissions" to 0x0101001b,
        "screenOrientation" to 0x0101001e,
        "configChanges" to 0x0101001f,
        "allowBackup" to 0x01010280,
        "supportsRtl" to 0x010103af,
        "versionCode" to 0x0101021b,
        "versionName" to 0x0101021c,
        "windowSoftInputMode" to 0x0101022b,
        "usesCleartextTraffic" to 0x010104ec,
        "roundIcon" to 0x0101052c,
        "fullBackupContent" to 0x010104eb,
        "dataExtractionRules" to 0x0101063e
    )

    data class ManifestPatch(
        val targetPackage: String,
        val appLabel: String,
        val versionCode: Int,
        val versionName: String,
        val screenOrientation: String, // "unspecified", "portrait", "landscape"
        val usesCleartextTraffic: Boolean,
        val requiredPermissions: Set<String>,
        val stripPermissions: Set<String>
    )

    data class ParsedManifestInfo(
        val packageName: String?,
        val versionCode: Int?,
        val versionName: String?,
        val label: String?,
        val permissions: List<String>,
        val definedPermissions: List<String>,
        val componentClasses: List<String>,
        val authorities: List<String>
    )

    private data class AxmlAttribute(
        var namespaceUri: String?,
        var name: String,
        var resourceId: Int?,
        var dataType: Int,
        var intData: Int,
        var stringData: String?
    )

    private sealed class XmlNode {
        data class StartNamespace(
            val lineNumber: Int,
            val comment: String?,
            val prefix: String,
            val uri: String
        ) : XmlNode()

        data class EndNamespace(
            val lineNumber: Int,
            val comment: String?,
            val prefix: String,
            val uri: String
        ) : XmlNode()

        data class StartElement(
            val lineNumber: Int,
            val comment: String?,
            val namespaceUri: String?,
            val name: String,
            val attributes: MutableList<AxmlAttribute>
        ) : XmlNode()

        data class EndElement(
            val lineNumber: Int,
            val comment: String?,
            val namespaceUri: String?,
            val name: String
        ) : XmlNode()

        data class CData(
            val lineNumber: Int,
            val comment: String?,
            val data: String,
            val typedDataType: Int,
            val typedDataValue: Int
        ) : XmlNode()
    }

    private data class DecodedAxml(
        val strings: List<String>,
        val resourceIds: List<Int>,
        val nodes: List<XmlNode>
    )

    fun inspect(axmlBytes: ByteArray): ParsedManifestInfo {
        val decoded = decode(axmlBytes)
        var packageName: String? = null
        var versionCode: Int? = null
        var versionName: String? = null
        var label: String? = null
        val permissions = mutableListOf<String>()
        val definedPermissions = mutableListOf<String>()
        val components = mutableListOf<String>()
        val authorities = mutableListOf<String>()

        for (node in decoded.nodes) {
            if (node !is XmlNode.StartElement) continue
            when (node.name) {
                "manifest" -> {
                    packageName = node.attributes.firstOrNull { it.name == "package" }?.stringData
                    versionCode = node.attributes.firstOrNull { it.name == "versionCode" }?.intData
                    versionName = node.attributes.firstOrNull { it.name == "versionName" }?.stringData
                }
                "application" -> {
                    val lblAttr = node.attributes.firstOrNull { it.name == "label" }
                    label = lblAttr?.stringData ?: lblAttr?.let { "res:0x${it.intData.toString(16)}" }
                }
                "permission" -> {
                    node.attributes.firstOrNull { it.name == "name" }?.stringData?.let { definedPermissions.add(it) }
                }
                "uses-permission" -> {
                    node.attributes.firstOrNull { it.name == "name" }?.stringData?.let { permissions.add(it) }
                }
                "activity", "service", "receiver", "provider" -> {
                    node.attributes.firstOrNull { it.name == "name" }?.stringData?.let { components.add(it) }
                    if (node.name == "provider") {
                        node.attributes.firstOrNull { it.name == "authorities" }?.stringData?.let {
                            authorities.add(it)
                        }
                    }
                }
            }
        }
        return ParsedManifestInfo(
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            label = label,
            permissions = permissions,
            definedPermissions = definedPermissions,
            componentClasses = components,
            authorities = authorities
        )
    }

    fun patchManifest(axmlBytes: ByteArray, patch: ManifestPatch): ByteArray {
        val decoded = decode(axmlBytes)
        val originalPackage = decoded.nodes
            .filterIsInstance<XmlNode.StartElement>()
            .firstOrNull { it.name == "manifest" }
            ?.attributes
            ?.firstOrNull { it.name == "package" }
            ?.stringData
            ?: error("AndroidManifest.xml missing <manifest package=...>")

        val patchedNodes = mutableListOf<XmlNode>()
        var skippingUsesPermission = false
        var insideManifest = false
        var permissionsInserted = false
        val existingKeptPermissions = mutableSetOf<String>()

        // First pass: identify kept permissions after stripping disallowed ones
        val rawNodes = decoded.nodes
        for (i in rawNodes.indices) {
            val node = rawNodes[i]
            if (node is XmlNode.StartElement && node.name == "manifest") {
                insideManifest = true
            }
            if (node is XmlNode.StartElement && node.name == "uses-permission") {
                val permName = node.attributes.firstOrNull { it.name == "name" }?.stringData
                val isPackageScopedPerm = permName != null && permName.startsWith("$originalPackage.")
                if (!isPackageScopedPerm && permName != null &&
                    (permName in patch.stripPermissions || permName !in patch.requiredPermissions)
                ) {
                    skippingUsesPermission = true
                    continue
                }
                if (permName != null) {
                    val effectiveName = if (isPackageScopedPerm) {
                        "${patch.targetPackage}." + permName.removePrefix("$originalPackage.")
                    } else {
                        permName
                    }
                    existingKeptPermissions.add(effectiveName)
                }
            }
            if (skippingUsesPermission) {
                if (node is XmlNode.EndElement && node.name == "uses-permission") {
                    skippingUsesPermission = false
                }
                continue
            }

            // Before <application>, insert any missing required permissions
            if (insideManifest && !permissionsInserted && node is XmlNode.StartElement && node.name == "application") {
                val toAdd = patch.requiredPermissions.filter { it !in existingKeptPermissions }.sorted()
                for (perm in toAdd) {
                    patchedNodes.add(
                        XmlNode.StartElement(
                            lineNumber = node.lineNumber,
                            comment = null,
                            namespaceUri = null,
                            name = "uses-permission",
                            attributes = mutableListOf(
                                AxmlAttribute(
                                    namespaceUri = ANDROID_NS,
                                    name = "name",
                                    resourceId = KNOWN_ATTR_RESOURCE_IDS["name"],
                                    dataType = TYPE_STRING,
                                    intData = 0,
                                    stringData = perm
                                )
                            )
                        )
                    )
                    patchedNodes.add(
                        XmlNode.EndElement(
                            lineNumber = node.lineNumber,
                            comment = null,
                            namespaceUri = null,
                            name = "uses-permission"
                        )
                    )
                }
                permissionsInserted = true
            }

            if (node is XmlNode.StartElement) {
                val updatedAttrs = node.attributes.map { it.copy() }.toMutableList()
                when (node.name) {
                    "manifest" -> {
                        upsertStringAttr(updatedAttrs, null, "package", null, patch.targetPackage)
                        upsertIntAttr(updatedAttrs, ANDROID_NS, "versionCode", KNOWN_ATTR_RESOURCE_IDS["versionCode"], TYPE_INT_DEC, patch.versionCode)
                        upsertStringAttr(updatedAttrs, ANDROID_NS, "versionName", KNOWN_ATTR_RESOURCE_IDS["versionName"], patch.versionName)
                    }
                    "permission", "uses-permission" -> {
                        val nameAttr = updatedAttrs.firstOrNull { it.name == "name" && it.namespaceUri == ANDROID_NS }
                        val permName = nameAttr?.stringData
                        if (permName != null && permName.startsWith("$originalPackage.")) {
                            nameAttr.stringData = "${patch.targetPackage}." + permName.removePrefix("$originalPackage.")
                        }
                    }
                    "application" -> {
                        upsertStringAttr(updatedAttrs, ANDROID_NS, "label", KNOWN_ATTR_RESOURCE_IDS["label"], patch.appLabel)
                        upsertBooleanAttr(updatedAttrs, ANDROID_NS, "debuggable", KNOWN_ATTR_RESOURCE_IDS["debuggable"], false)
                        upsertBooleanAttr(updatedAttrs, ANDROID_NS, "usesCleartextTraffic", KNOWN_ATTR_RESOURCE_IDS["usesCleartextTraffic"], patch.usesCleartextTraffic)
                    }
                    "activity", "service", "receiver", "provider" -> {
                        // Qualify relative class names against originalPackage so DEX class resolution survives package rename
                        val nameAttr = updatedAttrs.firstOrNull { it.name == "name" && it.namespaceUri == ANDROID_NS }
                        if (nameAttr?.stringData != null) {
                            val cls = nameAttr.stringData!!
                            val qualified = when {
                                cls.startsWith(".") -> "$originalPackage$cls"
                                !cls.contains(".") -> "$originalPackage.$cls"
                                else -> cls
                            }
                            nameAttr.stringData = qualified
                        }
                        if (node.name == "activity") {
                            upsertStringAttr(updatedAttrs, ANDROID_NS, "label", KNOWN_ATTR_RESOURCE_IDS["label"], patch.appLabel)
                            val orientationInt = when (patch.screenOrientation) {
                                "portrait" -> 1 // ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                "landscape" -> 0 // ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                else -> -1 // ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                            upsertIntAttr(
                                updatedAttrs,
                                ANDROID_NS,
                                "screenOrientation",
                                KNOWN_ATTR_RESOURCE_IDS["screenOrientation"],
                                TYPE_INT_DEC,
                                orientationInt
                            )
                        }
                        if (node.name == "provider") {
                            val authAttr = updatedAttrs.firstOrNull { it.name == "authorities" && it.namespaceUri == ANDROID_NS }
                            val rawAuth = authAttr?.stringData
                            if (rawAuth != null) {
                                val rewrittenAuth = rawAuth.split(";").joinToString(";") { segment ->
                                    when {
                                        segment == originalPackage -> patch.targetPackage
                                        segment.startsWith("$originalPackage.") ->
                                            "${patch.targetPackage}." + segment.removePrefix("$originalPackage.")
                                        else -> "${patch.targetPackage}.$segment"
                                    }
                                }
                                authAttr.stringData = rewrittenAuth
                            }
                        }
                    }
                }
                patchedNodes.add(node.copy(attributes = updatedAttrs))
            } else {
                patchedNodes.add(node)
            }
        }

        return encode(decoded.strings, decoded.resourceIds, patchedNodes)
    }

    private fun upsertStringAttr(
        attrs: MutableList<AxmlAttribute>,
        ns: String?,
        name: String,
        resId: Int?,
        value: String
    ) {
        val existing = attrs.firstOrNull { it.name == name && it.namespaceUri == ns }
        if (existing != null) {
            existing.dataType = TYPE_STRING
            existing.stringData = value
            existing.intData = 0
            if (existing.resourceId == null) existing.resourceId = resId
        } else {
            attrs.add(AxmlAttribute(ns, name, resId, TYPE_STRING, 0, value))
        }
    }

    private fun upsertIntAttr(
        attrs: MutableList<AxmlAttribute>,
        ns: String?,
        name: String,
        resId: Int?,
        type: Int,
        value: Int
    ) {
        val existing = attrs.firstOrNull { it.name == name && it.namespaceUri == ns }
        if (existing != null) {
            existing.dataType = type
            existing.intData = value
            existing.stringData = null
            if (existing.resourceId == null) existing.resourceId = resId
        } else {
            attrs.add(AxmlAttribute(ns, name, resId, type, value, null))
        }
    }

    private fun upsertBooleanAttr(
        attrs: MutableList<AxmlAttribute>,
        ns: String?,
        name: String,
        resId: Int?,
        value: Boolean
    ) {
        val intVal = if (value) -1 else 0
        val existing = attrs.firstOrNull { it.name == name && it.namespaceUri == ns }
        if (existing != null) {
            existing.dataType = TYPE_INT_BOOLEAN
            existing.intData = intVal
            existing.stringData = null
            if (existing.resourceId == null) existing.resourceId = resId
        } else {
            attrs.add(AxmlAttribute(ns, name, resId, TYPE_INT_BOOLEAN, intVal, null))
        }
    }

    private fun decode(bytes: ByteArray): DecodedAxml {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.short.toInt() and 0xFFFF
        val fileHeaderSize = buf.short.toInt() and 0xFFFF
        val fileSize = buf.int
        require(fileType == RES_XML_TYPE) { "Invalid AXML header type: 0x${fileType.toString(16)}" }
        require(fileSize <= bytes.size) { "Truncated AXML: expected $fileSize bytes, got ${bytes.size}" }
        buf.position(fileHeaderSize)

        var strings: List<String> = emptyList()
        var resourceIds: List<Int> = emptyList()
        val nodes = mutableListOf<XmlNode>()

        while (buf.position() < fileSize) {
            val chunkStart = buf.position()
            val type = buf.short.toInt() and 0xFFFF
            val headerSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            require(chunkSize >= 8 && chunkStart + chunkSize <= fileSize) {
                "Invalid AXML chunk at $chunkStart: type=0x${type.toString(16)}, size=$chunkSize"
            }

            when (type) {
                RES_STRING_POOL_TYPE -> {
                    strings = parseStringPool(bytes, chunkStart, headerSize)
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize - headerSize) / 4
                    val list = ArrayList<Int>(count)
                    buf.position(chunkStart + headerSize)
                    repeat(count) { list.add(buf.int) }
                    resourceIds = list
                }
                RES_XML_START_NAMESPACE_TYPE -> {
                    val line = buf.int
                    val commentIdx = buf.int
                    buf.position(chunkStart + headerSize)
                    val prefixIdx = buf.int
                    val uriIdx = buf.int
                    nodes.add(
                        XmlNode.StartNamespace(
                            lineNumber = line,
                            comment = strings.getOrNull(commentIdx),
                            prefix = strings.getOrElse(prefixIdx) { "" },
                            uri = strings.getOrElse(uriIdx) { "" }
                        )
                    )
                }
                RES_XML_END_NAMESPACE_TYPE -> {
                    val line = buf.int
                    val commentIdx = buf.int
                    buf.position(chunkStart + headerSize)
                    val prefixIdx = buf.int
                    val uriIdx = buf.int
                    nodes.add(
                        XmlNode.EndNamespace(
                            lineNumber = line,
                            comment = strings.getOrNull(commentIdx),
                            prefix = strings.getOrElse(prefixIdx) { "" },
                            uri = strings.getOrElse(uriIdx) { "" }
                        )
                    )
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    val line = buf.int
                    val commentIdx = buf.int
                    buf.position(chunkStart + headerSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    val attrStart = buf.short.toInt() and 0xFFFF
                    val attrSize = buf.short.toInt() and 0xFFFF
                    val attrCount = buf.short.toInt() and 0xFFFF
                    buf.short // idIndex
                    buf.short // classIndex
                    buf.short // styleIndex

                    val attrsBase = chunkStart + headerSize + attrStart
                    val attrs = mutableListOf<AxmlAttribute>()
                    for (i in 0 until attrCount) {
                        buf.position(attrsBase + i * attrSize)
                        val aNsIdx = buf.int
                        val aNameIdx = buf.int
                        val aRawIdx = buf.int
                        val tvSize = buf.short.toInt() and 0xFFFF
                        val tvRes0 = buf.get().toInt() and 0xFF
                        val tvType = buf.get().toInt() and 0xFF
                        val tvData = buf.int
                        val nameStr = strings.getOrElse(aNameIdx) { "" }
                        val resId = resourceIds.getOrNull(aNameIdx)
                        val strVal = when {
                            tvType == TYPE_STRING -> strings.getOrNull(tvData)
                            aRawIdx >= 0 -> strings.getOrNull(aRawIdx)
                            else -> null
                        }
                        attrs.add(
                            AxmlAttribute(
                                namespaceUri = if (aNsIdx >= 0) strings.getOrNull(aNsIdx) else null,
                                name = nameStr,
                                resourceId = resId,
                                dataType = tvType,
                                intData = tvData,
                                stringData = strVal
                            )
                        )
                    }
                    nodes.add(
                        XmlNode.StartElement(
                            lineNumber = line,
                            comment = strings.getOrNull(commentIdx),
                            namespaceUri = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null,
                            name = strings.getOrElse(nameIdx) { "" },
                            attributes = attrs
                        )
                    )
                }
                RES_XML_END_ELEMENT_TYPE -> {
                    val line = buf.int
                    val commentIdx = buf.int
                    buf.position(chunkStart + headerSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    nodes.add(
                        XmlNode.EndElement(
                            lineNumber = line,
                            comment = strings.getOrNull(commentIdx),
                            namespaceUri = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null,
                            name = strings.getOrElse(nameIdx) { "" }
                        )
                    )
                }
                RES_XML_CDATA_TYPE -> {
                    val line = buf.int
                    val commentIdx = buf.int
                    buf.position(chunkStart + headerSize)
                    val dataIdx = buf.int
                    buf.short // size
                    buf.get() // res0
                    val tdType = buf.get().toInt() and 0xFF
                    val tdData = buf.int
                    nodes.add(
                        XmlNode.CData(
                            lineNumber = line,
                            comment = strings.getOrNull(commentIdx),
                            data = strings.getOrElse(dataIdx) { "" },
                            typedDataType = tdType,
                            typedDataValue = tdData
                        )
                    )
                }
            }
            buf.position(chunkStart + chunkSize)
        }

        return DecodedAxml(strings, resourceIds, nodes)
    }

    private fun parseStringPool(bytes: ByteArray, chunkStart: Int, headerSize: Int): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsStart = buf.int
        buf.int // stylesStart
        val isUtf8 = (flags and UTF8_FLAG) != 0

        buf.position(chunkStart + headerSize)
        val offsets = IntArray(stringCount) { buf.int }
        val poolDataStart = chunkStart + stringsStart
        val result = ArrayList<String>(stringCount)

        for (i in 0 until stringCount) {
            var pos = poolDataStart + offsets[i]
            if (isUtf8) {
                // Skip char count (1 or 2 bytes)
                val c1 = bytes[pos++].toInt() and 0xFF
                if ((c1 and 0x80) != 0) pos++
                // Read byte count (1 or 2 bytes)
                val b1 = bytes[pos++].toInt() and 0xFF
                val byteLen = if ((b1 and 0x80) != 0) {
                    val b2 = bytes[pos++].toInt() and 0xFF
                    ((b1 and 0x7F) shl 8) or b2
                } else {
                    b1
                }
                result.add(String(bytes, pos, byteLen, Charsets.UTF_8))
            } else {
                val l1 = ((bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8))
                pos += 2
                val charLen = if ((l1 and 0x8000) != 0) {
                    val l2 = ((bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8))
                    pos += 2
                    ((l1 and 0x7FFF) shl 16) or l2
                } else {
                    l1
                }
                result.add(String(bytes, pos, charLen * 2, Charsets.UTF_16LE))
            }
        }
        return result
    }

    private fun encode(
        originalStrings: List<String>,
        originalResourceIds: List<Int>,
        nodes: List<XmlNode>
    ): ByteArray {
        // Map known resource IDs from original string pool
        val nameToResId = LinkedHashMap<String, Int>()
        for (i in originalResourceIds.indices) {
            val s = originalStrings.getOrNull(i) ?: continue
            nameToResId[s] = originalResourceIds[i]
        }
        for ((k, v) in KNOWN_ATTR_RESOURCE_IDS) {
            nameToResId.putIfAbsent(k, v)
        }

        // Collect all strings that need a resource map entry first, then all other strings
        val resMappedStrings = LinkedHashMap<String, Int>() // string -> resId
        val otherStrings = LinkedHashSet<String>()

        fun registerAttrName(name: String, explicitResId: Int?) {
            val resId = explicitResId ?: nameToResId[name]
            if (resId != null) {
                resMappedStrings.putIfAbsent(name, resId)
            } else {
                otherStrings.add(name)
            }
        }

        fun registerOther(s: String?) {
            if (s != null && !resMappedStrings.containsKey(s)) {
                otherStrings.add(s)
            }
        }

        for (node in nodes) {
            when (node) {
                is XmlNode.StartNamespace -> {
                    registerOther(node.comment)
                    registerOther(node.prefix)
                    registerOther(node.uri)
                }
                is XmlNode.EndNamespace -> {
                    registerOther(node.comment)
                    registerOther(node.prefix)
                    registerOther(node.uri)
                }
                is XmlNode.StartElement -> {
                    registerOther(node.comment)
                    registerOther(node.namespaceUri)
                    registerOther(node.name)
                    for (attr in node.attributes) {
                        registerAttrName(attr.name, attr.resourceId)
                    }
                    for (attr in node.attributes) {
                        registerOther(attr.namespaceUri)
                        if (attr.dataType == TYPE_STRING) {
                            registerOther(attr.stringData)
                        }
                    }
                }
                is XmlNode.EndElement -> {
                    registerOther(node.comment)
                    registerOther(node.namespaceUri)
                    registerOther(node.name)
                }
                is XmlNode.CData -> {
                    registerOther(node.comment)
                    registerOther(node.data)
                }
            }
        }

        // Remove any overlap where a string ended up in both sets
        otherStrings.removeAll(resMappedStrings.keys)

        val finalStrings = ArrayList<String>(resMappedStrings.size + otherStrings.size)
        val finalResIds = ArrayList<Int>(resMappedStrings.size)
        for ((s, id) in resMappedStrings) {
            finalStrings.add(s)
            finalResIds.add(id)
        }
        finalStrings.addAll(otherStrings)

        val stringIndex = HashMap<String, Int>(finalStrings.size * 2)
        finalStrings.forEachIndexed { idx, s -> stringIndex[s] = idx }
        fun idxOf(s: String?): Int = if (s == null) -1 else (stringIndex[s] ?: -1)

        val bodyOut = ByteArrayOutputStream()
        bodyOut.write(encodeStringPoolUtf16(finalStrings))
        bodyOut.write(encodeResourceMap(finalResIds))

        for (node in nodes) {
            when (node) {
                is XmlNode.StartNamespace -> {
                    val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                    b.putShort(RES_XML_START_NAMESPACE_TYPE.toShort())
                    b.putShort(16)
                    b.putInt(24)
                    b.putInt(node.lineNumber)
                    b.putInt(idxOf(node.comment))
                    b.putInt(idxOf(node.prefix))
                    b.putInt(idxOf(node.uri))
                    bodyOut.write(b.array())
                }
                is XmlNode.EndNamespace -> {
                    val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                    b.putShort(RES_XML_END_NAMESPACE_TYPE.toShort())
                    b.putShort(16)
                    b.putInt(24)
                    b.putInt(node.lineNumber)
                    b.putInt(idxOf(node.comment))
                    b.putInt(idxOf(node.prefix))
                    b.putInt(idxOf(node.uri))
                    bodyOut.write(b.array())
                }
                is XmlNode.StartElement -> {
                    val sortedAttrs = node.attributes.sortedBy {
                        val resId = it.resourceId ?: nameToResId[it.name]
                        resId ?: Int.MAX_VALUE
                    }
                    val chunkSize = 36 + sortedAttrs.size * 20
                    val b = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
                    b.putShort(RES_XML_START_ELEMENT_TYPE.toShort())
                    b.putShort(16)
                    b.putInt(chunkSize)
                    b.putInt(node.lineNumber)
                    b.putInt(idxOf(node.comment))
                    b.putInt(idxOf(node.namespaceUri))
                    b.putInt(idxOf(node.name))
                    b.putShort(20) // attributeStart
                    b.putShort(20) // attributeSize
                    b.putShort(sortedAttrs.size.toShort())
                    b.putShort(0) // idIndex
                    b.putShort(0) // classIndex
                    b.putShort(0) // styleIndex
                    for (attr in sortedAttrs) {
                        b.putInt(idxOf(attr.namespaceUri))
                        b.putInt(idxOf(attr.name))
                        val sIdx = if (attr.dataType == TYPE_STRING) idxOf(attr.stringData) else -1
                        b.putInt(sIdx)
                        b.putShort(8) // typedValue size
                        b.put(0) // res0
                        b.put(attr.dataType.toByte())
                        b.putInt(if (attr.dataType == TYPE_STRING) sIdx else attr.intData)
                    }
                    bodyOut.write(b.array())
                }
                is XmlNode.EndElement -> {
                    val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                    b.putShort(RES_XML_END_ELEMENT_TYPE.toShort())
                    b.putShort(16)
                    b.putInt(24)
                    b.putInt(node.lineNumber)
                    b.putInt(idxOf(node.comment))
                    b.putInt(idxOf(node.namespaceUri))
                    b.putInt(idxOf(node.name))
                    bodyOut.write(b.array())
                }
                is XmlNode.CData -> {
                    val b = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
                    b.putShort(RES_XML_CDATA_TYPE.toShort())
                    b.putShort(16)
                    b.putInt(28)
                    b.putInt(node.lineNumber)
                    b.putInt(idxOf(node.comment))
                    b.putInt(idxOf(node.data))
                    b.putShort(8)
                    b.put(0)
                    b.put(node.typedDataType.toByte())
                    b.putInt(node.typedDataValue)
                    bodyOut.write(b.array())
                }
            }
        }

        val bodyBytes = bodyOut.toByteArray()
        val totalSize = 8 + bodyBytes.size
        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(RES_XML_TYPE.toShort())
        out.putShort(8)
        out.putInt(totalSize)
        out.put(bodyBytes)
        return out.array()
    }

    private fun encodeStringPoolUtf16(strings: List<String>): ByteArray {
        val stringDataOut = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for (i in strings.indices) {
            offsets[i] = stringDataOut.size()
            val s = strings[i]
            val charLen = s.length
            if (charLen > 0x7FFF) {
                val hi = ((charLen shr 16) and 0x7FFF) or 0x8000
                val lo = charLen and 0xFFFF
                stringDataOut.write(hi and 0xFF)
                stringDataOut.write((hi shr 8) and 0xFF)
                stringDataOut.write(lo and 0xFF)
                stringDataOut.write((lo shr 8) and 0xFF)
            } else {
                stringDataOut.write(charLen and 0xFF)
                stringDataOut.write((charLen shr 8) and 0xFF)
            }
            stringDataOut.write(s.toByteArray(Charsets.UTF_16LE))
            // Null terminator (2 bytes)
            stringDataOut.write(0)
            stringDataOut.write(0)
        }
        // Pad string data to 4-byte boundary
        while (stringDataOut.size() % 4 != 0) {
            stringDataOut.write(0)
        }

        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + stringDataOut.size()
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_STRING_POOL_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(strings.size)
        buf.putInt(0) // styleCount
        buf.putInt(0) // flags (UTF-16LE)
        buf.putInt(stringsStart)
        buf.putInt(0) // stylesStart
        for (off in offsets) buf.putInt(off)
        buf.put(stringDataOut.toByteArray())
        return buf.array()
    }

    private fun encodeResourceMap(resIds: List<Int>): ByteArray {
        val headerSize = 8
        val chunkSize = headerSize + resIds.size * 4
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_RESOURCE_MAP_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        for (id in resIds) buf.putInt(id)
        return buf.array()
    }
}
