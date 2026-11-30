package com.example.engine.apk

import com.android.tools.smali.baksmali.Baksmali
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.example.data.model.DecompileProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

object ApkDecompiler {

    suspend fun decompileApk(
        apkFile: File,
        decodedDir: File,
        decodeSmali: Boolean = true,
        onProgress: (DecompileProgress) -> Unit
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val warnings = mutableListOf<String>()
            if (!apkFile.exists()) {
                throw IllegalStateException("Original APK file not found at ${apkFile.name}")
            }

            if (decodedDir.exists()) {
                decodedDir.deleteRecursively()
            }
            decodedDir.mkdirs()

            val resOutDir = File(decodedDir, "resources")
            val assetsOutDir = File(decodedDir, "assets")
            val libOutDir = File(decodedDir, "lib")
            val smaliRootDir = File(decodedDir, "smali")
            resOutDir.mkdirs()
            assetsOutDir.mkdirs()

            onProgress(DecompileProgress("Validating archive", "Opening ${apkFile.name}...", 5))

            ZipFile(apkFile).use { zip ->
                val allEntries = zip.entries().asSequence().toList()
                val totalEntries = allEntries.size.coerceAtLeast(1)

                // 1. Parse resources.arsc first for symbol resolution
                onProgress(DecompileProgress("Parsing resource table", "Reading resources.arsc...", 12))
                val arscEntry = zip.getEntry("resources.arsc")
                val arscTable = if (arscEntry != null) {
                    runCatching {
                        zip.getInputStream(arscEntry).use { ArscParser.parse(it.readBytes()) }
                    }.onFailure {
                        warnings.add("resources.arsc could not be fully parsed: ${it.message}")
                    }.getOrNull()
                } else {
                    warnings.add("No resources.arsc present in APK.")
                    null
                }

                // Write extracted values XML from resources.arsc
                if (arscTable != null) {
                    val valuesDir = File(resOutDir, "res/values").apply { mkdirs() }
                    File(valuesDir, "strings.xml").writeText(arscTable.generateStringsXml())
                    File(valuesDir, "colors.xml").writeText(arscTable.generateColorsXml())
                    File(valuesDir, "public.xml").writeText(arscTable.generatePublicXml())
                }

                // 2. Decode AndroidManifest.xml
                coroutineContext.ensureActive()
                onProgress(DecompileProgress("Decoding AndroidManifest.xml", "Translating binary AXML...", 20))
                val manifestEntry = zip.getEntry("AndroidManifest.xml")
                    ?: throw IllegalStateException("APK is missing AndroidManifest.xml")
                val manifestBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
                val decodedManifest = runCatching {
                    BinaryXmlDecoder.decodeToXml(manifestBytes, arscTable)
                }.getOrElse { err ->
                    throw IllegalStateException("Failed to decode AndroidManifest.xml: ${err.message}", err)
                }
                File(decodedDir, "AndroidManifest.xml").writeText(decodedManifest)

                // 3. Extract resources, assets, and native libs, decoding binary XMLs
                val dexEntries = mutableListOf<String>()
                for ((index, entry) in allEntries.withIndex()) {
                    coroutineContext.ensureActive()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/")) {
                        warnings.add("Skipped unsafe ZIP entry: $name")
                        continue
                    }
                    if (name == "AndroidManifest.xml" || name == "resources.arsc" || name.startsWith("META-INF/")) {
                        continue
                    }
                    if (name.startsWith("classes") && name.endsWith(".dex")) {
                        dexEntries.add(name)
                        continue
                    }

                    val pct = 22 + ((index.toFloat() / totalEntries) * 40).toInt()
                    if (index % 15 == 0) {
                        onProgress(
                            DecompileProgress(
                                "Extracting resources & assets",
                                name,
                                pct,
                                warnings.toList()
                            )
                        )
                    }

                    val targetFile = when {
                        name.startsWith("res/") -> File(resOutDir, name)
                        name.startsWith("assets/") -> File(decodedDir, name)
                        name.startsWith("lib/") -> File(libOutDir, name.removePrefix("lib/"))
                        else -> File(decodedDir, "other/$name")
                    }

                    // Ensure canonical path stays inside decodedDir
                    if (!targetFile.canonicalPath.startsWith(decodedDir.canonicalPath)) {
                        warnings.add("Skipped path outside project root: $name")
                        continue
                    }
                    targetFile.parentFile?.mkdirs()

                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (name.startsWith("res/") && name.endsWith(".xml", ignoreCase = true) && BinaryXmlDecoder.isBinaryXml(bytes)) {
                        val decodedXml = runCatching {
                            BinaryXmlDecoder.decodeToXml(bytes, arscTable)
                        }.getOrElse {
                            warnings.add("Could not decode binary XML $name; kept raw bytes.")
                            null
                        }
                        if (decodedXml != null) {
                            targetFile.writeText(decodedXml)
                        } else {
                            targetFile.writeBytes(bytes)
                        }
                    } else {
                        targetFile.writeBytes(bytes)
                    }
                }

                // 4. Disassemble DEX files into Smali using real Baksmali
                if (decodeSmali && dexEntries.isNotEmpty()) {
                    val tempDexDir = File(decodedDir, ".dex_tmp").apply { mkdirs() }
                    try {
                        for ((dexIdx, dexName) in dexEntries.sorted().withIndex()) {
                            coroutineContext.ensureActive()
                            val basePct = 65 + ((dexIdx.toFloat() / dexEntries.size) * 30).toInt()
                            onProgress(
                                DecompileProgress(
                                    "Disassembling bytecode",
                                    "Running Baksmali on $dexName...",
                                    basePct,
                                    warnings.toList()
                                )
                            )
                            val tempDexFile = File(tempDexDir, dexName)
                            zip.getInputStream(zip.getEntry(dexName)).use { input ->
                                tempDexFile.outputStream().use { output -> input.copyTo(output) }
                            }

                            val outFolderName = if (dexName == "classes.dex") {
                                "smali"
                            } else {
                                "smali_${dexName.removeSuffix(".dex")}"
                            }
                            val targetSmaliDir = File(decodedDir, outFolderName).apply { mkdirs() }

                            runCatching {
                                val dexFile = DexFileFactory.loadDexFile(tempDexFile, Opcodes.getDefault())
                                val options = BaksmaliOptions().apply {
                                    apiLevel = dexFile.opcodes.api
                                    deodex = false
                                    parameterRegisters = true
                                    localsDirective = true
                                }
                                val success = Baksmali.disassembleDexFile(
                                    dexFile,
                                    targetSmaliDir,
                                    Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                                    options
                                )
                                if (!success) {
                                    warnings.add("Baksmali reported warnings while disassembling $dexName.")
                                }
                            }.onFailure { err ->
                                warnings.add("Could not disassemble $dexName: ${err.message}. Original DEX remains intact for resource-only builds.")
                            }
                        }
                    } finally {
                        tempDexDir.deleteRecursively()
                    }
                } else if (!decodeSmali && dexEntries.isNotEmpty()) {
                    smaliRootDir.mkdirs()
                    warnings.add("Smali disassembly skipped per user settings (${dexEntries.size} DEX file(s) preserved).")
                }
            }

            onProgress(
                DecompileProgress(
                    stage = "Decompilation complete",
                    detail = "Workspace ready",
                    percent = 100,
                    warnings = warnings.toList(),
                    isComplete = true
                )
            )
            warnings
        }
    }
}
