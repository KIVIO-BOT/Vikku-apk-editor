package com.example.engine.apk

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ManifestPatchRequest(
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val appLabelLiteral: String? = null,
    val appDescriptionLiteral: String? = null
)

data class ArscPatchRequest(
    val updatedStrings: Map<String, String> = emptyMap(), // resource entryName -> new string value
    val updatedColors: Map<String, Int> = emptyMap() // resource entryName -> ARGB color int
)

/**
 * Real binary AXML & ARSC patcher plus minimal valid APK binary resource writer for new projects.
 * Preserves chunk structure, updates string pools cleanly without corrupting shared string indices,
 * and recalculates all chunk lengths and offsets.
 */
object BinaryApkPatcher {
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201

    private const val ATTR_LABEL = 0x01010001
    private const val ATTR_ICON = 0x01010002
    private const val ATTR_NAME = 0x01010003
    private const val ATTR_DESCRIPTION = 0x01010020
    private const val ATTR_MIN_SDK = 0x0101020c
    private const val ATTR_VERSION_CODE = 0x0101021b
    private const val ATTR_VERSION_NAME = 0x0101021c
    private const val ATTR_TARGET_SDK = 0x01010270

    fun patchBinaryManifest(originalBytes: ByteArray, patch: ManifestPatchRequest): ByteArray {
        val work = originalBytes.copyOf()
        val buf = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN)
        if (work.size < 8 || (buf.short.toInt() and 0xFFFF) != RES_XML_TYPE) {
            return originalBytes
        }
        val rootHeaderSize = buf.short.toInt() and 0xFFFF
        val rootSize = buf.int

        var stringPoolPos = -1
        var stringPoolHeaderSize = 0
        var stringPoolSize = 0
        var strings = mutableListOf<String>()
        var isUtf8Pool = false
        var resourceMap = IntArray(0)

        var pos = rootHeaderSize
        val limit = minOf(work.size, rootSize)
        while (pos + 8 <= limit) {
            buf.position(pos)
            val cType = buf.short.toInt() and 0xFFFF
            val cHdr = buf.short.toInt() and 0xFFFF
            val cSize = buf.int
            if (cSize < 8 || pos + cSize > work.size) break
            when (cType) {
                RES_STRING_POOL_TYPE -> {
                    stringPoolPos = pos
                    stringPoolHeaderSize = cHdr
                    stringPoolSize = cSize
                    val flags = ByteBuffer.wrap(work, pos + 16, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    isUtf8Pool = (flags and 0x0100) != 0
                    strings = BinaryXmlDecoder.readStringPool(work, pos, cHdr, cSize).toMutableList()
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (cSize - cHdr) / 4
                    resourceMap = IntArray(count)
                    buf.position(pos + cHdr)
                    for (i in 0 until count) resourceMap[i] = buf.int
                }
            }
            pos += cSize
        }

        if (stringPoolPos < 0) return originalBytes

        fun appendPoolString(value: String): Int {
            strings.add(value)
            return strings.lastIndex
        }

        // Walk element chunks and patch attributes in-place
        pos = rootHeaderSize
        while (pos + 8 <= limit) {
            buf.position(pos)
            val cType = buf.short.toInt() and 0xFFFF
            val cHdr = buf.short.toInt() and 0xFFFF
            val cSize = buf.int
            if (cSize < 8 || pos + cSize > work.size) break

            if (cType == RES_XML_START_ELEMENT_TYPE) {
                buf.position(pos + cHdr)
                buf.int // ns
                val nameIdx = buf.int
                val attrStart = buf.short.toInt() and 0xFFFF
                val attrSize = buf.short.toInt() and 0xFFFF
                val attrCount = buf.short.toInt() and 0xFFFF
                val elemName = strings.getOrNull(nameIdx).orEmpty()

                val attrsBase = pos + cHdr + attrStart
                for (i in 0 until attrCount) {
                    val attrPos = attrsBase + i * attrSize
                    if (attrPos + 20 > pos + cSize) break
                    buf.position(attrPos)
                    val aNsIdx = buf.int
                    val aNameIdx = buf.int
                    val aName = strings.getOrNull(aNameIdx).orEmpty()
                    val attrResId = if (aNameIdx in resourceMap.indices) resourceMap[aNameIdx] else 0

                    when (elemName) {
                        "manifest" -> {
                            if (aName == "package" && aNsIdx < 0 && !patch.packageName.isNullOrBlank()) {
                                val newIdx = appendPoolString(patch.packageName)
                                writeStringAttr(work, attrPos, newIdx)
                            } else if ((attrResId == ATTR_VERSION_NAME || aName == "versionName") && !patch.versionName.isNullOrBlank()) {
                                val newIdx = appendPoolString(patch.versionName)
                                writeStringAttr(work, attrPos, newIdx)
                            } else if ((attrResId == ATTR_VERSION_CODE || aName == "versionCode") && patch.versionCode != null) {
                                writeIntAttr(work, attrPos, patch.versionCode.toInt())
                            }
                        }
                        "uses-sdk" -> {
                            if ((attrResId == ATTR_MIN_SDK || aName == "minSdkVersion") && patch.minSdk != null) {
                                writeIntAttr(work, attrPos, patch.minSdk)
                            } else if ((attrResId == ATTR_TARGET_SDK || aName == "targetSdkVersion") && patch.targetSdk != null) {
                                writeIntAttr(work, attrPos, patch.targetSdk)
                            }
                        }
                        "application" -> {
                            if ((attrResId == ATTR_LABEL || aName == "label") && patch.appLabelLiteral != null) {
                                // Only replace inline if currently string or forced literal
                                val currentType = work[attrPos + 15].toInt() and 0xFF
                                if (currentType == 0x03) {
                                    val newIdx = appendPoolString(patch.appLabelLiteral)
                                    writeStringAttr(work, attrPos, newIdx)
                                }
                            } else if ((attrResId == ATTR_DESCRIPTION || aName == "description") && patch.appDescriptionLiteral != null) {
                                val currentType = work[attrPos + 15].toInt() and 0xFF
                                if (currentType == 0x03) {
                                    val newIdx = appendPoolString(patch.appDescriptionLiteral)
                                    writeStringAttr(work, attrPos, newIdx)
                                }
                            }
                        }
                    }
                }
            }
            pos += cSize
        }

        // Rebuild string pool (without styles if none existed, preserving original styles block if present)
        val originalPoolChunk = work.copyOfRange(stringPoolPos, stringPoolPos + stringPoolSize)
        val newPoolChunk = rebuildStringPoolChunk(originalPoolChunk, strings, isUtf8Pool)

        val out = ByteArrayOutputStream(work.size + (newPoolChunk.size - stringPoolSize))
        out.write(work, 0, stringPoolPos)
        out.write(newPoolChunk)
        out.write(work, stringPoolPos + stringPoolSize, work.size - (stringPoolPos + stringPoolSize))
        val result = out.toByteArray()
        ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).putInt(4, result.size)
        return result
    }

    fun patchResourcesArsc(originalBytes: ByteArray, patch: ArscPatchRequest): ByteArray {
        if (patch.updatedStrings.isEmpty() && patch.updatedColors.isEmpty()) return originalBytes
        val work = originalBytes.copyOf()
        val buf = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN)
        if (work.size < 12 || (buf.short.toInt() and 0xFFFF) != RES_TABLE_TYPE) {
            return originalBytes
        }
        val rootHeaderSize = buf.short.toInt() and 0xFFFF
        val rootSize = buf.int

        var globalPoolPos = -1
        var globalPoolSize = 0
        var isUtf8Pool = false
        var globalStrings = mutableListOf<String>()

        var pos = rootHeaderSize
        val limit = minOf(work.size, rootSize)
        while (pos + 8 <= limit) {
            buf.position(pos)
            val cType = buf.short.toInt() and 0xFFFF
            val cHdr = buf.short.toInt() and 0xFFFF
            val cSize = buf.int
            if (cSize < 8 || pos + cSize > work.size) break
            if (cType == RES_STRING_POOL_TYPE && globalPoolPos < 0) {
                globalPoolPos = pos
                globalPoolSize = cSize
                val flags = ByteBuffer.wrap(work, pos + 16, 4).order(ByteOrder.LITTLE_ENDIAN).int
                isUtf8Pool = (flags and 0x0100) != 0
                globalStrings = BinaryXmlDecoder.readStringPool(work, pos, cHdr, cSize).toMutableList()
                break
            }
            pos += cSize
        }

        if (globalPoolPos < 0) return originalBytes

        // Walk ResTable_package chunks to patch string references (appending to global string pool) and color values in-place
        pos = rootHeaderSize
        while (pos + 8 <= limit) {
            buf.position(pos)
            val cType = buf.short.toInt() and 0xFFFF
            val cHdr = buf.short.toInt() and 0xFFFF
            val cSize = buf.int
            if (cSize < 8 || pos + cSize > work.size) break

            if (cType == RES_TABLE_PACKAGE_TYPE) {
                buf.position(pos + 8 + 4 + 256)
                val typeStringsOffset = buf.int
                buf.int
                val keyStringsOffset = buf.int

                val typeStrings = readSubPool(work, pos + typeStringsOffset, pos + cSize)
                val keyStrings = readSubPool(work, pos + keyStringsOffset, pos + cSize)

                var subPos = pos + cHdr
                val pkgEnd = pos + cSize
                while (subPos + 8 <= pkgEnd) {
                    buf.position(subPos)
                    val sType = buf.short.toInt() and 0xFFFF
                    val sHdr = buf.short.toInt() and 0xFFFF
                    val sSize = buf.int
                    if (sSize < 8 || subPos + sSize > pkgEnd) break
                    if (sType == RES_TABLE_TYPE_TYPE) {
                        patchTypeChunkInPlace(
                            work = work,
                            chunkStart = subPos,
                            headerSize = sHdr,
                            chunkSize = sSize,
                            typeStrings = typeStrings,
                            keyStrings = keyStrings,
                            globalStrings = globalStrings,
                            patch = patch
                        )
                    }
                    subPos += sSize
                }
            }
            pos += cSize
        }

        val originalPoolChunk = work.copyOfRange(globalPoolPos, globalPoolPos + globalPoolSize)
        val newPoolChunk = rebuildStringPoolChunk(originalPoolChunk, globalStrings, isUtf8Pool)
        val out = ByteArrayOutputStream(work.size + (newPoolChunk.size - globalPoolSize))
        out.write(work, 0, globalPoolPos)
        out.write(newPoolChunk)
        out.write(work, globalPoolPos + globalPoolSize, work.size - (globalPoolPos + globalPoolSize))
        val result = out.toByteArray()
        ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).putInt(4, result.size)
        return result
    }

    private fun readSubPool(bytes: ByteArray, poolPos: Int, pkgEnd: Int): List<String> {
        if (poolPos <= 0 || poolPos + 8 > pkgEnd) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(poolPos)
        val t = buf.short.toInt() and 0xFFFF
        val h = buf.short.toInt() and 0xFFFF
        val s = buf.int
        return if (t == RES_STRING_POOL_TYPE && poolPos + s <= pkgEnd) {
            BinaryXmlDecoder.readStringPool(bytes, poolPos, h, s)
        } else emptyList()
    }

    private fun patchTypeChunkInPlace(
        work: ByteArray,
        chunkStart: Int,
        headerSize: Int,
        chunkSize: Int,
        typeStrings: List<String>,
        keyStrings: List<String>,
        globalStrings: MutableList<String>,
        patch: ArscPatchRequest
    ) {
        if (chunkStart + 20 > chunkStart + chunkSize) return
        val buf = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val typeId = buf.get().toInt() and 0xFF
        val flags = buf.get().toInt() and 0xFF
        buf.short
        val entryCount = buf.int
        val entriesStart = buf.int

        val typeName = typeStrings.getOrNull(typeId - 1) ?: return
        if (typeName != "string" && typeName != "color") return

        val isSparse = (flags and 0x01) != 0
        val isOffset16 = (flags and 0x02) != 0
        val offsetsBase = chunkStart + headerSize
        val entriesBase = chunkStart + entriesStart
        val chunkEnd = chunkStart + chunkSize

        for (i in 0 until entryCount) {
            val entryOffset = when {
                isSparse -> {
                    val p = offsetsBase + i * 4
                    if (p + 4 > chunkEnd) break
                    buf.position(p + 2)
                    (buf.short.toInt() and 0xFFFF) * 4
                }
                isOffset16 -> {
                    val p = offsetsBase + i * 2
                    if (p + 2 > chunkEnd) break
                    buf.position(p)
                    val raw = buf.short.toInt() and 0xFFFF
                    if (raw == 0xFFFF) continue
                    raw * 4
                }
                else -> {
                    val p = offsetsBase + i * 4
                    if (p + 4 > chunkEnd) break
                    buf.position(p)
                    val raw = buf.int
                    if (raw == -1) continue
                    raw
                }
            }

            val entryPos = entriesBase + entryOffset
            if (entryPos + 8 > chunkEnd) continue
            buf.position(entryPos)
            val entrySize = buf.short.toInt() and 0xFFFF
            val entryFlags = buf.short.toInt() and 0xFFFF
            val keyIdx = buf.int
            val isComplex = (entryFlags and 0x0001) != 0
            val isCompact = (entryFlags and 0x0008) != 0
            if (isComplex || isCompact) continue

            val entryName = keyStrings.getOrNull(keyIdx) ?: continue
            if (entryPos + entrySize + 8 > chunkEnd) continue
            val valPos = entryPos + entrySize
            val valueType = work[valPos + 3].toInt() and 0xFF

            if (typeName == "string" && valueType == 0x03) {
                val updated = patch.updatedStrings[entryName] ?: continue
                globalStrings.add(updated)
                val newIdx = globalStrings.lastIndex
                ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN).putInt(valPos + 4, newIdx)
            } else if (typeName == "color" && valueType in 0x1c..0x1f) {
                val updatedColor = patch.updatedColors[entryName] ?: continue
                ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN).putInt(valPos + 4, updatedColor)
            }
        }
    }

    private fun writeStringAttr(work: ByteArray, attrPos: Int, stringIndex: Int) {
        val buf = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(attrPos + 8, stringIndex) // rawValue
        buf.put(attrPos + 15, 0x03.toByte()) // TYPE_STRING
        buf.putInt(attrPos + 16, stringIndex) // data
    }

    private fun writeIntAttr(work: ByteArray, attrPos: Int, intVal: Int) {
        val buf = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(attrPos + 8, -1) // rawValue = null
        buf.put(attrPos + 15, 0x10.toByte()) // TYPE_INT_DEC
        buf.putInt(attrPos + 16, intVal) // data
    }

    internal fun rebuildStringPoolChunk(
        originalChunk: ByteArray,
        strings: List<String>,
        isUtf8: Boolean
    ): ByteArray {
        val origBuf = ByteBuffer.wrap(originalChunk).order(ByteOrder.LITTLE_ENDIAN)
        origBuf.short // type
        val headerSize = origBuf.short.toInt() and 0xFFFF
        origBuf.int // origSize
        val origStringCount = origBuf.int
        val styleCount = origBuf.int
        val flags = origBuf.int
        origBuf.int // origStringsStart
        val origStylesStart = origBuf.int

        // Preserve any trailing style data verbatim if styleCount > 0
        val stylesBytes = if (styleCount > 0 && origStylesStart > 0 && origStylesStart < originalChunk.size) {
            originalChunk.copyOfRange(origStylesStart, originalChunk.size)
        } else {
            ByteArray(0)
        }

        // Preserve style offsets table if styleCount > 0
        val styleOffsetsBytes = if (styleCount > 0) {
            val start = headerSize + origStringCount * 4
            val end = start + styleCount * 4
            if (end <= originalChunk.size) originalChunk.copyOfRange(start, end) else ByteArray(styleCount * 4)
        } else {
            ByteArray(0)
        }

        val dataStream = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((index, str) in strings.withIndex()) {
            offsets[index] = dataStream.size()
            if (isUtf8) {
                writeLength8(dataStream, str.length)
                val utf8 = str.toByteArray(Charsets.UTF_8)
                writeLength8(dataStream, utf8.size)
                dataStream.write(utf8)
                dataStream.write(0)
            } else {
                writeLength16(dataStream, str.length)
                val utf16 = str.toByteArray(Charsets.UTF_16LE)
                dataStream.write(utf16)
                dataStream.write(0)
                dataStream.write(0)
            }
        }
        // Pad string data to 4-byte boundary
        while (dataStream.size() % 4 != 0) {
            dataStream.write(0)
        }
        val stringData = dataStream.toByteArray()

        val stringsStart = headerSize + strings.size * 4 + styleOffsetsBytes.size
        val newStylesStart = if (stylesBytes.isNotEmpty()) stringsStart + stringData.size else 0
        val totalSize = stringsStart + stringData.size + stylesBytes.size

        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(RES_STRING_POOL_TYPE.toShort())
        out.putShort(headerSize.toShort())
        out.putInt(totalSize)
        out.putInt(strings.size)
        out.putInt(styleCount)
        out.putInt(flags)
        out.putInt(stringsStart)
        out.putInt(newStylesStart)
        if (headerSize > 28) {
            out.put(ByteArray(headerSize - 28))
        }
        for (off in offsets) {
            out.putInt(off)
        }
        if (styleOffsetsBytes.isNotEmpty()) {
            out.put(styleOffsetsBytes)
        }
        out.put(stringData)
        if (stylesBytes.isNotEmpty()) {
            out.put(stylesBytes)
        }
        return out.array()
    }

    private fun writeLength8(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len shr 8) and 0x7F) or 0x80)
            out.write(len and 0xFF)
        } else {
            out.write(len and 0x7F)
        }
    }

    private fun writeLength16(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7FFF) {
            val high = ((len shr 16) and 0x7FFF) or 0x8000
            out.write(high and 0xFF)
            out.write((high shr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write((len shr 8) and 0xFF)
        } else {
            out.write(len and 0xFF)
            out.write((len shr 8) and 0xFF)
        }
    }

    /**
     * Builds a real, minimal, valid binary AndroidManifest.xml and resources.arsc
     * for a brand-new project created inside APK Studio so it can be compiled and installed.
     */
    fun buildMinimalBinaryManifest(
        packageName: String,
        appName: String,
        versionName: String,
        versionCode: Int,
        minSdk: Int,
        targetSdk: Int
    ): ByteArray {
        val strings = listOf(
            "http://schemas.android.com/apk/res/android", // 0
            "android", // 1
            "versionCode", // 2
            "versionName", // 3
            "minSdkVersion", // 4
            "targetSdkVersion", // 5
            "label", // 6
            "name", // 7
            "exported", // 8
            "package", // 9
            "manifest", // 10
            "uses-sdk", // 11
            "application", // 12
            "activity", // 13
            "intent-filter", // 14
            "action", // 15
            "category", // 16
            packageName, // 17
            versionName, // 18
            appName, // 19
            "$packageName.MainActivity", // 20
            "android.intent.action.MAIN", // 21
            "android.intent.category.LAUNCHER" // 22
        )

        val resIds = intArrayOf(
            0, 0,
            ATTR_VERSION_CODE,
            ATTR_VERSION_NAME,
            ATTR_MIN_SDK,
            ATTR_TARGET_SDK,
            ATTR_LABEL,
            ATTR_NAME,
            0x01010010 // exported
        )

        val stringPool = buildFreshStringPool(strings)
        val resMap = buildResourceMapChunk(resIds)

        val body = ByteArrayOutputStream()
        // start namespace android
        body.write(buildNamespaceChunk(RES_XML_START_NAMESPACE_TYPE, 1, 0))
        // <manifest package="..." android:versionCode="..." android:versionName="...">
        body.write(
            buildStartElement(
                nsIdx = -1,
                nameIdx = 10,
                attrs = listOf(
                    XmlAttr(-1, 9, 17, 0x03, 17),
                    XmlAttr(0, 2, -1, 0x10, versionCode),
                    XmlAttr(0, 3, 18, 0x03, 18)
                )
            )
        )
        // <uses-sdk android:minSdkVersion="..." android:targetSdkVersion="..." />
        body.write(
            buildStartElement(
                nsIdx = -1,
                nameIdx = 11,
                attrs = listOf(
                    XmlAttr(0, 4, -1, 0x10, minSdk),
                    XmlAttr(0, 5, -1, 0x10, targetSdk)
                )
            )
        )
        body.write(buildEndElement(-1, 11))
        // <application android:label="...">
        body.write(
            buildStartElement(
                nsIdx = -1,
                nameIdx = 12,
                attrs = listOf(
                    XmlAttr(0, 6, 19, 0x03, 19)
                )
            )
        )
        // <activity android:name="..." android:exported="true">
        body.write(
            buildStartElement(
                nsIdx = -1,
                nameIdx = 13,
                attrs = listOf(
                    XmlAttr(0, 7, 20, 0x03, 20),
                    XmlAttr(0, 8, -1, 0x12, -1)
                )
            )
        )
        // <intent-filter>
        body.write(buildStartElement(-1, 14, emptyList()))
        body.write(buildStartElement(-1, 15, listOf(XmlAttr(0, 7, 21, 0x03, 21))))
        body.write(buildEndElement(-1, 15))
        body.write(buildStartElement(-1, 16, listOf(XmlAttr(0, 7, 22, 0x03, 22))))
        body.write(buildEndElement(-1, 16))
        body.write(buildEndElement(-1, 14))
        body.write(buildEndElement(-1, 13))
        body.write(buildEndElement(-1, 12))
        body.write(buildEndElement(-1, 10))
        body.write(buildNamespaceChunk(RES_XML_END_NAMESPACE_TYPE, 1, 0))

        val bodyBytes = body.toByteArray()
        val totalSize = 8 + stringPool.size + resMap.size + bodyBytes.size
        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(RES_XML_TYPE.toShort())
        out.putShort(8.toShort())
        out.putInt(totalSize)
        out.put(stringPool)
        out.put(resMap)
        out.put(bodyBytes)
        return out.array()
    }

    private data class XmlAttr(
        val nsIdx: Int,
        val nameIdx: Int,
        val rawValueIdx: Int,
        val valueType: Int,
        val data: Int
    )

    private fun buildFreshStringPool(strings: List<String>): ByteArray {
        val header = ByteArray(28)
        ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(RES_STRING_POOL_TYPE.toShort())
            putShort(28.toShort())
            putInt(28)
            putInt(0) // origCount
            putInt(0) // styleCount
            putInt(0x0100) // UTF-8
            putInt(28)
            putInt(0)
        }
        return rebuildStringPoolChunk(header, strings, isUtf8 = true)
    }

    private fun buildResourceMapChunk(resIds: IntArray): ByteArray {
        val size = 8 + resIds.size * 4
        val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_RESOURCE_MAP_TYPE.toShort())
        buf.putShort(8.toShort())
        buf.putInt(size)
        for (id in resIds) buf.putInt(id)
        return buf.array()
    }

    private fun buildNamespaceChunk(type: Int, prefixIdx: Int, uriIdx: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(type.toShort())
        buf.putShort(16.toShort())
        buf.putInt(24)
        buf.putInt(1) // lineNumber
        buf.putInt(-1) // comment
        buf.putInt(prefixIdx)
        buf.putInt(uriIdx)
        return buf.array()
    }

    private fun buildStartElement(nsIdx: Int, nameIdx: Int, attrs: List<XmlAttr>): ByteArray {
        val size = 36 + attrs.size * 20
        val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_START_ELEMENT_TYPE.toShort())
        buf.putShort(16.toShort())
        buf.putInt(size)
        buf.putInt(1) // line
        buf.putInt(-1) // comment
        buf.putInt(nsIdx)
        buf.putInt(nameIdx)
        buf.putShort(20.toShort()) // attrStart
        buf.putShort(20.toShort()) // attrSize
        buf.putShort(attrs.size.toShort())
        buf.putShort(0.toShort())
        buf.putShort(0.toShort())
        buf.putShort(0.toShort())
        for (a in attrs) {
            buf.putInt(a.nsIdx)
            buf.putInt(a.nameIdx)
            buf.putInt(a.rawValueIdx)
            buf.putShort(8.toShort())
            buf.put(0.toByte())
            buf.put(a.valueType.toByte())
            buf.putInt(a.data)
        }
        return buf.array()
    }

    private fun buildEndElement(nsIdx: Int, nameIdx: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_END_ELEMENT_TYPE.toShort())
        buf.putShort(16.toShort())
        buf.putInt(24)
        buf.putInt(1)
        buf.putInt(-1)
        buf.putInt(nsIdx)
        buf.putInt(nameIdx)
        return buf.array()
    }

    fun generateStarterActivitySmali(packageName: String, appName: String): String {
        val internalClass = "L${packageName.replace('.', '/')}/MainActivity;"
        return """
.class public $internalClass
.super Landroid/app/Activity;
.source "MainActivity.java"

# direct methods
.method public constructor <init>()V
    .locals 0

    invoke-direct {p0}, Landroid/app/Activity;-><init>()V

    return-void
.end method


# virtual methods
.method protected onCreate(Landroid/os/Bundle;)V
    .locals 2
    .param p1, "savedInstanceState"    # Landroid/os/Bundle;

    .prologue
    invoke-super {p0, p1}, Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V

    new-instance v0, Landroid/widget/TextView;

    invoke-direct {v0, p0}, Landroid/widget/TextView;-><init>(Landroid/content/Context;)V

    const-string v1, "Built with APK Studio — $appName"

    invoke-virtual {v0, v1}, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V

    const/16 v1, 0x30

    invoke-virtual {v0, v1, v1, v1, v1}, Landroid/widget/TextView;->setPadding(IIII)V

    invoke-virtual {p0, v0}, Landroid/app/Activity;->setContentView(Landroid/view/View;)V

    return-void
.end method
""".trimStart()
    }
}
