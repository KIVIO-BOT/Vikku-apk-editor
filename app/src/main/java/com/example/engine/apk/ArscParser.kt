package com.example.engine.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ArscEntry(
    val resId: Int,
    val typeName: String,
    val entryName: String,
    val valueType: Int,
    val data: Int,
    val stringValue: String? = null
)

class ArscTable(
    val packageName: String,
    val packageId: Int,
    val globalStrings: List<String>,
    val entriesById: Map<Int, List<ArscEntry>>
) {
    fun resolveResourceName(resId: Int): String? {
        val first = entriesById[resId]?.firstOrNull() ?: return null
        return "${first.typeName}/${first.entryName}"
    }

    fun resolveString(resId: Int): String? {
        val list = entriesById[resId] ?: return null
        val entry = list.firstOrNull { it.valueType == 0x03 && !it.stringValue.isNullOrEmpty() }
            ?: list.firstOrNull { !it.stringValue.isNullOrEmpty() }
        return entry?.stringValue
    }

    fun resolveFilePath(resId: Int): String? {
        val list = entriesById[resId] ?: return null
        val candidates = list.mapNotNull { it.stringValue }.filter {
            it.startsWith("res/") && (
                it.endsWith(".png", ignoreCase = true) ||
                    it.endsWith(".webp", ignoreCase = true) ||
                    it.endsWith(".jpg", ignoreCase = true) ||
                    it.endsWith(".jpeg", ignoreCase = true)
                )
        }
        // Prefer xxxhdpi / xxhdpi / xhdpi / anydpi bitmap over lower density
        return candidates.maxByOrNull { path ->
            when {
                "xxxhdpi" in path -> 5
                "xxhdpi" in path -> 4
                "xhdpi" in path -> 3
                "hdpi" in path -> 2
                "mdpi" in path -> 1
                else -> 0
            }
        } ?: list.firstOrNull { it.stringValue?.startsWith("res/") == true }?.stringValue
    }

    fun getAllStrings(): List<ArscEntry> {
        return entriesById.values.mapNotNull { list ->
            list.firstOrNull { it.typeName == "string" && it.valueType == 0x03 && it.stringValue != null }
        }.sortedBy { it.entryName }
    }

    fun getAllColors(): List<ArscEntry> {
        return entriesById.values.mapNotNull { list ->
            list.firstOrNull { it.typeName == "color" && it.valueType in 0x1c..0x1f }
        }.sortedBy { it.entryName }
    }

    fun generateStringsXml(): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
        for (entry in getAllStrings()) {
            val escaped = entry.stringValue.orEmpty()
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            sb.append("    <string name=\"").append(entry.entryName).append("\">")
                .append(escaped).append("</string>\n")
        }
        sb.append("</resources>\n")
        return sb.toString()
    }

    fun generateColorsXml(): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
        for (entry in getAllColors()) {
            val hex = "#${entry.data.toUInt().toString(16).padStart(8, '0').uppercase()}"
            sb.append("    <color name=\"").append(entry.entryName).append("\">")
                .append(hex).append("</color>\n")
        }
        sb.append("</resources>\n")
        return sb.toString()
    }

    fun generatePublicXml(): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
        entriesById.entries.sortedBy { it.key }.forEach { (id, list) ->
            val first = list.firstOrNull() ?: return@forEach
            val hexId = "0x${id.toUInt().toString(16).padStart(8, '0')}"
            sb.append("    <public type=\"").append(first.typeName)
                .append("\" name=\"").append(first.entryName)
                .append("\" id=\"").append(hexId).append("\" />\n")
        }
        sb.append("</resources>\n")
        return sb.toString()
    }
}

object ArscParser {
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201
    private const val RES_TABLE_TYPE_SPEC_TYPE = 0x0202

    private const val FLAG_SPARSE = 0x01
    private const val FLAG_OFFSET16 = 0x02

    fun parse(bytes: ByteArray): ArscTable {
        if (bytes.size < 12) throw IllegalArgumentException("resources.arsc is empty or truncated.")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = buf.short.toInt() and 0xFFFF
        val rootHeaderSize = buf.short.toInt() and 0xFFFF
        val rootSize = buf.int
        buf.int // packageCount

        if (rootType != RES_TABLE_TYPE) {
            throw IllegalArgumentException("Invalid resources.arsc header: 0x${rootType.toString(16)}")
        }

        var globalStrings: List<String> = emptyList()
        var pkgName = ""
        var pkgId = 0x7f
        val entriesById = linkedMapOf<Int, MutableList<ArscEntry>>()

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
                    globalStrings = BinaryXmlDecoder.readStringPool(bytes, pos, chunkHeaderSize, chunkSize)
                }
                RES_TABLE_PACKAGE_TYPE -> {
                    buf.position(pos + 8)
                    val id = buf.int
                    val nameBytes = ByteArray(256)
                    buf.get(nameBytes)
                    val decodedName = String(nameBytes, Charsets.UTF_16LE).substringBefore('\u0000')
                    if (pkgName.isEmpty()) {
                        pkgName = decodedName
                        pkgId = id
                    }
                    val typeStringsOffset = buf.int
                    buf.int // lastPublicType
                    val keyStringsOffset = buf.int

                    val typeStrings = if (typeStringsOffset > 0 && pos + typeStringsOffset + 8 <= pos + chunkSize) {
                        buf.position(pos + typeStringsOffset)
                        val tType = buf.short.toInt() and 0xFFFF
                        val tHdr = buf.short.toInt() and 0xFFFF
                        val tSize = buf.int
                        if (tType == RES_STRING_POOL_TYPE && pos + typeStringsOffset + tSize <= pos + chunkSize) {
                            BinaryXmlDecoder.readStringPool(bytes, pos + typeStringsOffset, tHdr, tSize)
                        } else emptyList()
                    } else emptyList()

                    val keyStrings = if (keyStringsOffset > 0 && pos + keyStringsOffset + 8 <= pos + chunkSize) {
                        buf.position(pos + keyStringsOffset)
                        val kType = buf.short.toInt() and 0xFFFF
                        val kHdr = buf.short.toInt() and 0xFFFF
                        val kSize = buf.int
                        if (kType == RES_STRING_POOL_TYPE && pos + keyStringsOffset + kSize <= pos + chunkSize) {
                            BinaryXmlDecoder.readStringPool(bytes, pos + keyStringsOffset, kHdr, kSize)
                        } else emptyList()
                    } else emptyList()

                    // Parse subchunks inside ResTable_package
                    var subPos = pos + chunkHeaderSize
                    val pkgEnd = pos + chunkSize
                    while (subPos + 8 <= pkgEnd) {
                        buf.position(subPos)
                        val sType = buf.short.toInt() and 0xFFFF
                        val sHdr = buf.short.toInt() and 0xFFFF
                        val sSize = buf.int
                        if (sSize < 8 || subPos + sSize > pkgEnd) break

                        if (sType == RES_TABLE_TYPE_TYPE) {
                            parseTypeChunk(
                                bytes = bytes,
                                chunkStart = subPos,
                                headerSize = sHdr,
                                chunkSize = sSize,
                                pkgId = id,
                                typeStrings = typeStrings,
                                keyStrings = keyStrings,
                                globalStrings = globalStrings,
                                out = entriesById
                            )
                        }
                        subPos += sSize
                    }
                }
            }
            pos += chunkSize
        }

        return ArscTable(
            packageName = pkgName,
            packageId = pkgId,
            globalStrings = globalStrings,
            entriesById = entriesById
        )
    }

    private fun parseTypeChunk(
        bytes: ByteArray,
        chunkStart: Int,
        headerSize: Int,
        chunkSize: Int,
        pkgId: Int,
        typeStrings: List<String>,
        keyStrings: List<String>,
        globalStrings: List<String>,
        out: MutableMap<Int, MutableList<ArscEntry>>
    ) {
        if (chunkStart + 20 > chunkStart + chunkSize) return
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val typeId = buf.get().toInt() and 0xFF
        val flags = buf.get().toInt() and 0xFF
        buf.short // reserved
        val entryCount = buf.int
        val entriesStart = buf.int

        val typeName = typeStrings.getOrNull(typeId - 1) ?: "type_$typeId"
        val isSparse = (flags and FLAG_SPARSE) != 0
        val isOffset16 = (flags and FLAG_OFFSET16) != 0

        val offsetsBase = chunkStart + headerSize
        val entriesBase = chunkStart + entriesStart
        val chunkEnd = chunkStart + chunkSize

        if (entryCount <= 0 || entryCount > 200_000) return

        for (i in 0 until entryCount) {
            val entryIndex: Int
            val entryOffset: Int

            if (isSparse) {
                val pairPos = offsetsBase + i * 4
                if (pairPos + 4 > chunkEnd) break
                buf.position(pairPos)
                entryIndex = buf.short.toInt() and 0xFFFF
                val rawOff = buf.short.toInt() and 0xFFFF
                entryOffset = rawOff * 4
            } else if (isOffset16) {
                val offPos = offsetsBase + i * 2
                if (offPos + 2 > chunkEnd) break
                buf.position(offPos)
                val rawOff = buf.short.toInt() and 0xFFFF
                if (rawOff == 0xFFFF) continue
                entryIndex = i
                entryOffset = rawOff * 4
            } else {
                val offPos = offsetsBase + i * 4
                if (offPos + 4 > chunkEnd) break
                buf.position(offPos)
                val rawOff = buf.int
                if (rawOff == -1) continue
                entryIndex = i
                entryOffset = rawOff
            }

            val entryPos = entriesBase + entryOffset
            if (entryPos + 8 > chunkEnd) continue
            buf.position(entryPos)
            val entrySize = buf.short.toInt() and 0xFFFF
            val entryFlags = buf.short.toInt() and 0xFFFF
            val keyIdx = buf.int

            val isComplex = (entryFlags and 0x0001) != 0
            val isCompact = (entryFlags and 0x0008) != 0
            val entryName = keyStrings.getOrNull(keyIdx) ?: "res_${typeId}_$entryIndex"
            val resId = (pkgId shl 24) or (typeId shl 16) or entryIndex

            if (isCompact) {
                // Compact entry: 8-byte header has valueType in high byte of flags/data in newer AAPT2
                val valueType = (entryFlags shr 8) and 0xFF
                val data = keyIdx
                val strVal = if (valueType == 0x03) globalStrings.getOrNull(data) else null
                out.getOrPut(resId) { mutableListOf() }.add(
                    ArscEntry(
                        resId = resId,
                        typeName = typeName,
                        entryName = entryName,
                        valueType = valueType,
                        data = data,
                        stringValue = strVal
                    )
                )
            } else if (!isComplex && entryPos + 16 <= chunkEnd) {
                buf.position(entryPos + entrySize)
                buf.short // Res_value size
                buf.get() // res0
                val valueType = buf.get().toInt() and 0xFF
                val data = buf.int
                val strVal = if (valueType == 0x03) globalStrings.getOrNull(data) else null
                out.getOrPut(resId) { mutableListOf() }.add(
                    ArscEntry(
                        resId = resId,
                        typeName = typeName,
                        entryName = entryName,
                        valueType = valueType,
                        data = data,
                        stringValue = strVal
                    )
                )
            }
        }
    }
}
