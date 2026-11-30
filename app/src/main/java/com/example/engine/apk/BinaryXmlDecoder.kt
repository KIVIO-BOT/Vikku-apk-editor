package com.example.engine.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ParsedManifestInfo(
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val minSdk: Int = 21,
    val targetSdk: Int = 34,
    val labelResId: Int? = null,
    val labelLiteral: String? = null,
    val iconResId: Int? = null,
    val roundIconResId: Int? = null,
    val descriptionResId: Int? = null,
    val descriptionLiteral: String? = null,
    val decodedXml: String = ""
)

object BinaryXmlDecoder {
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_CDATA_TYPE = 0x0104
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val ATTR_LABEL = 0x01010001
    private const val ATTR_ICON = 0x01010002
    private const val ATTR_NAME = 0x01010003
    private const val ATTR_DESCRIPTION = 0x01010020
    private const val ATTR_MIN_SDK = 0x0101020c
    private const val ATTR_VERSION_CODE = 0x0101021b
    private const val ATTR_VERSION_NAME = 0x0101021c
    private const val ATTR_TARGET_SDK = 0x01010270
    private const val ATTR_ROUND_ICON = 0x0101052c
    private const val ATTR_VERSION_CODE_MAJOR = 0x01010576

    fun isBinaryXml(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val type = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        return type == RES_XML_TYPE
    }

    fun decodeToXml(bytes: ByteArray, arscTable: ArscTable? = null): String {
        return parseManifest(bytes, arscTable).decodedXml
    }

    fun parseManifest(bytes: ByteArray, arscTable: ArscTable? = null): ParsedManifestInfo {
        if (bytes.size < 8) {
            throw IllegalArgumentException("Binary XML file is empty or truncated.")
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = buf.short.toInt() and 0xFFFF
        val rootHeaderSize = buf.short.toInt() and 0xFFFF
        val rootSize = buf.int

        if (rootType != RES_XML_TYPE) {
            val asText = bytes.decodeToString()
            if (asText.trimStart().startsWith("<")) {
                return ParsedManifestInfo(decodedXml = asText)
            }
            throw IllegalArgumentException("Invalid binary XML magic header: 0x${rootType.toString(16)}")
        }

        var strings: List<String> = emptyList()
        var resourceMap: IntArray = IntArray(0)
        val namespaces = mutableMapOf<String, String>() // uri -> prefix
        val pendingNamespaces = mutableListOf<Pair<String, String>>()
        val xmlOut = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        var indent = 0

        var pkgName = ""
        var verName = ""
        var verCodeLow = 0L
        var verCodeHigh = 0L
        var hasVerCodeLow = false
        var minSdk = 21
        var targetSdk = 34
        var labelResId: Int? = null
        var labelLiteral: String? = null
        var iconResId: Int? = null
        var roundIconResId: Int? = null
        var descResId: Int? = null
        var descLiteral: String? = null

        var pos = rootHeaderSize
        val limit = minOf(bytes.size, rootSize)

        while (pos + 8 <= limit) {
            buf.position(pos)
            val chunkType = buf.short.toInt() and 0xFFFF
            val chunkHeaderSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            if (chunkSize < 8 || pos + chunkSize > bytes.size) break

            when (chunkType) {
                RES_STRING_POOL_TYPE -> {
                    strings = readStringPool(bytes, pos, chunkHeaderSize, chunkSize)
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize - chunkHeaderSize) / 4
                    resourceMap = IntArray(count)
                    buf.position(pos + chunkHeaderSize)
                    for (i in 0 until count) {
                        resourceMap[i] = buf.int
                    }
                }
                RES_XML_START_NAMESPACE_TYPE -> {
                    buf.position(pos + chunkHeaderSize)
                    val prefixIdx = buf.int
                    val uriIdx = buf.int
                    val prefix = strings.getOrNull(prefixIdx).orEmpty()
                    val uri = strings.getOrNull(uriIdx).orEmpty()
                    if (uri.isNotEmpty()) {
                        namespaces[uri] = prefix
                        pendingNamespaces.add(prefix to uri)
                    }
                }
                RES_XML_END_NAMESPACE_TYPE -> {
                    // Keep namespace tracking simple for XML output
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    buf.position(pos + chunkHeaderSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    val attrStart = buf.short.toInt() and 0xFFFF
                    val attrSize = buf.short.toInt() and 0xFFFF
                    val attrCount = buf.short.toInt() and 0xFFFF
                    buf.short // idIndex
                    buf.short // classIndex
                    buf.short // styleIndex

                    val elemName = strings.getOrNull(nameIdx) ?: "element"
                    val elemNs = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null
                    val elemPrefix = elemNs?.let { namespaces[it] }
                    val qElemName = if (!elemPrefix.isNullOrEmpty()) "$elemPrefix:$elemName" else elemName

                    xmlOut.append("  ".repeat(indent)).append("<").append(qElemName)

                    if (pendingNamespaces.isNotEmpty()) {
                        for ((pfx, uri) in pendingNamespaces) {
                            if (pfx.isNotEmpty()) {
                                xmlOut.append("\n").append("  ".repeat(indent + 1))
                                    .append("xmlns:").append(pfx).append("=\"")
                                    .append(escapeXml(uri)).append("\"")
                            }
                        }
                        pendingNamespaces.clear()
                    }

                    val attrsBase = pos + chunkHeaderSize + attrStart
                    for (i in 0 until attrCount) {
                        val attrPos = attrsBase + i * attrSize
                        if (attrPos + 20 > pos + chunkSize) break
                        buf.position(attrPos)
                        val aNsIdx = buf.int
                        val aNameIdx = buf.int
                        val aRawValIdx = buf.int
                        buf.short // valueSize
                        buf.get() // res0
                        val valueType = buf.get().toInt() and 0xFF
                        val valueData = buf.int

                        val aName = strings.getOrNull(aNameIdx) ?: "attr_$i"
                        val aNsUri = if (aNsIdx >= 0) strings.getOrNull(aNsIdx) else null
                        val aPrefix = aNsUri?.let { namespaces[it] }
                        val qAttrName = if (!aPrefix.isNullOrEmpty()) "$aPrefix:$aName" else aName

                        val attrResId = if (aNameIdx in resourceMap.indices) resourceMap[aNameIdx] else 0
                        val rawStr = if (aRawValIdx >= 0) strings.getOrNull(aRawValIdx) else null
                        val formattedValue = formatTypedValue(
                            valueType = valueType,
                            valueData = valueData,
                            rawString = rawStr,
                            strings = strings,
                            arscTable = arscTable
                        )

                        xmlOut.append("\n").append("  ".repeat(indent + 1))
                            .append(qAttrName).append("=\"")
                            .append(escapeXml(formattedValue)).append("\"")

                        when (elemName) {
                            "manifest" -> {
                                when {
                                    aName == "package" && aNsIdx < 0 -> pkgName = formattedValue
                                    attrResId == ATTR_VERSION_NAME || aName == "versionName" -> verName = formattedValue
                                    attrResId == ATTR_VERSION_CODE || aName == "versionCode" -> {
                                        hasVerCodeLow = true
                                        verCodeLow = valueData.toLong() and 0xFFFFFFFFL
                                    }
                                    attrResId == ATTR_VERSION_CODE_MAJOR || aName == "versionCodeMajor" -> {
                                        verCodeHigh = valueData.toLong() and 0xFFFFFFFFL
                                    }
                                }
                            }
                            "uses-sdk" -> {
                                when {
                                    attrResId == ATTR_MIN_SDK || aName == "minSdkVersion" -> {
                                        minSdk = formattedValue.toIntOrNull() ?: valueData
                                    }
                                    attrResId == ATTR_TARGET_SDK || aName == "targetSdkVersion" -> {
                                        targetSdk = formattedValue.toIntOrNull() ?: valueData
                                    }
                                }
                            }
                            "application" -> {
                                when {
                                    attrResId == ATTR_LABEL || aName == "label" -> {
                                        if (valueType == 0x01) labelResId = valueData
                                        else if (valueType == 0x03) labelLiteral = formattedValue
                                    }
                                    attrResId == ATTR_ICON || aName == "icon" -> {
                                        if (valueType == 0x01) iconResId = valueData
                                    }
                                    attrResId == ATTR_ROUND_ICON || aName == "roundIcon" -> {
                                        if (valueType == 0x01) roundIconResId = valueData
                                    }
                                    attrResId == ATTR_DESCRIPTION || aName == "description" -> {
                                        if (valueType == 0x01) descResId = valueData
                                        else if (valueType == 0x03) descLiteral = formattedValue
                                    }
                                }
                            }
                        }
                    }

                    xmlOut.append(">\n")
                    indent++
                }
                RES_XML_END_ELEMENT_TYPE -> {
                    buf.position(pos + chunkHeaderSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    indent = maxOf(0, indent - 1)
                    val elemName = strings.getOrNull(nameIdx) ?: "element"
                    val elemNs = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null
                    val elemPrefix = elemNs?.let { namespaces[it] }
                    val qElemName = if (!elemPrefix.isNullOrEmpty()) "$elemPrefix:$elemName" else elemName
                    xmlOut.append("  ".repeat(indent)).append("</").append(qElemName).append(">\n")
                }
                RES_XML_CDATA_TYPE -> {
                    buf.position(pos + chunkHeaderSize)
                    val dataIdx = buf.int
                    val text = strings.getOrNull(dataIdx).orEmpty()
                    if (text.isNotBlank()) {
                        xmlOut.append("  ".repeat(indent)).append(escapeXml(text)).append("\n")
                    }
                }
            }
            pos += chunkSize
        }

        val combinedVersionCode = if (hasVerCodeLow) (verCodeHigh shl 32) or verCodeLow else 0L

        return ParsedManifestInfo(
            packageName = pkgName,
            versionName = verName,
            versionCode = combinedVersionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            labelResId = labelResId,
            labelLiteral = labelLiteral,
            iconResId = iconResId,
            roundIconResId = roundIconResId,
            descriptionResId = descResId,
            descriptionLiteral = descLiteral,
            decodedXml = xmlOut.toString()
        )
    }

    internal fun readStringPool(
        bytes: ByteArray,
        chunkStart: Int,
        chunkHeaderSize: Int,
        chunkSize: Int
    ): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsStart = buf.int
        buf.int // stylesStart
        val isUtf8 = (flags and 0x0100) != 0

        if (stringCount <= 0 || stringCount > 500_000) return emptyList()

        val offsetsBase = chunkStart + chunkHeaderSize
        val stringsPoolBase = chunkStart + stringsStart
        val poolLimit = chunkStart + chunkSize

        val result = ArrayList<String>(stringCount)
        for (i in 0 until stringCount) {
            val offsetPos = offsetsBase + i * 4
            if (offsetPos + 4 > poolLimit) break
            buf.position(offsetPos)
            val strOffset = buf.int
            val strPos = stringsPoolBase + strOffset
            if (strPos < 0 || strPos >= poolLimit) {
                result.add("")
                continue
            }
            val decoded = if (isUtf8) {
                readUtf8PoolString(bytes, strPos, poolLimit)
            } else {
                readUtf16PoolString(bytes, strPos, poolLimit)
            }
            result.add(decoded)
        }
        return result
    }

    private fun readUtf8PoolString(bytes: ByteArray, start: Int, limit: Int): String {
        var pos = start
        if (pos >= limit) return ""
        // Skip UTF-16 char length (1 or 2 bytes)
        val c1 = bytes[pos].toInt() and 0xFF
        pos += if ((c1 and 0x80) != 0) 2 else 1
        if (pos >= limit) return ""
        // Read UTF-8 byte length (1 or 2 bytes)
        var byteLen = bytes[pos].toInt() and 0xFF
        pos++
        if ((byteLen and 0x80) != 0) {
            if (pos >= limit) return ""
            byteLen = ((byteLen and 0x7F) shl 8) or (bytes[pos].toInt() and 0xFF)
            pos++
        }
        val safeLen = minOf(byteLen, maxOf(0, limit - pos))
        return String(bytes, pos, safeLen, Charsets.UTF_8)
    }

    private fun readUtf16PoolString(bytes: ByteArray, start: Int, limit: Int): String {
        if (start + 2 > limit) return ""
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(start)
        var charLen = buf.short.toInt() and 0xFFFF
        var pos = start + 2
        if ((charLen and 0x8000) != 0) {
            if (pos + 2 > limit) return ""
            charLen = ((charLen and 0x7FFF) shl 16) or (buf.short.toInt() and 0xFFFF)
            pos += 2
        }
        val byteLen = minOf(charLen * 2, maxOf(0, limit - pos))
        return String(bytes, pos, byteLen, Charsets.UTF_16LE)
    }

    private fun formatTypedValue(
        valueType: Int,
        valueData: Int,
        rawString: String?,
        strings: List<String>,
        arscTable: ArscTable?
    ): String {
        return when (valueType) {
            0x00 -> rawString ?: ""
            0x01 -> { // TYPE_REFERENCE
                val named = arscTable?.resolveResourceName(valueData)
                if (named != null) "@$named" else "@0x${valueData.toUInt().toString(16).padStart(8, '0')}"
            }
            0x02 -> "?0x${valueData.toUInt().toString(16).padStart(8, '0')}"
            0x03 -> strings.getOrNull(valueData) ?: rawString.orEmpty()
            0x04 -> java.lang.Float.intBitsToFloat(valueData).toString()
            0x05 -> formatDimension(valueData)
            0x06 -> formatFraction(valueData)
            0x10 -> valueData.toString()
            0x11 -> "0x${valueData.toUInt().toString(16)}"
            0x12 -> (valueData != 0).toString()
            in 0x1c..0x1f -> "#${valueData.toUInt().toString(16).padStart(8, '0').uppercase()}"
            else -> rawString ?: "0x${valueData.toUInt().toString(16)}"
        }
    }

    private fun formatDimension(data: Int): String {
        val units = arrayOf("px", "dp", "sp", "pt", "in", "mm")
        val unitIdx = data and 0x0F
        val unit = units.getOrElse(unitIdx) { "px" }
        val value = complexToFloat(data)
        return if (value % 1f == 0f) "${value.toInt()}$unit" else "$value$unit"
    }

    private fun formatFraction(data: Int): String {
        val unit = if ((data and 0x0F) == 1) "%p" else "%"
        val value = complexToFloat(data) * 100f
        return "$value$unit"
    }

    private fun complexToFloat(complex: Int): Float {
        val radixShifts = intArrayOf(23, 16, 8, 0)
        val mantissa = (complex and 0xFFFFFF00.toInt())
        val radix = (complex shr 4) and 0x03
        val shift = radixShifts[radix]
        return mantissa.toFloat() / (1 shl shift).toFloat()
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
