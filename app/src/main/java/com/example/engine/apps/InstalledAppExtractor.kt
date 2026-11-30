package com.example.engine.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.example.data.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ExtractedApkFiles(
    val baseApkFile: File,
    val splitApkFiles: List<File>,
    val warnings: List<String>
)

object InstalledAppExtractor {

    suspend fun queryInstalledLaunchableApps(context: Context): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }

            val seenPackages = hashSetOf<String>()
            val results = mutableListOf<InstalledAppInfo>()

            for (ri in resolveInfos) {
                val appInfo = ri.activityInfo?.applicationInfo ?: continue
                val pkg = appInfo.packageName ?: continue
                if (!seenPackages.add(pkg)) continue

                val sourcePath = appInfo.sourceDir ?: continue
                val baseFile = File(sourcePath)
                if (!baseFile.exists() || !baseFile.canRead()) continue

                val splits = appInfo.splitSourceDirs?.filter { path ->
                    val f = File(path)
                    f.exists() && f.canRead()
                }.orEmpty()

                val pkgInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    }
                }.getOrNull()

                val versionName = pkgInfo?.versionName ?: "1.0"
                val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo?.longVersionCode ?: 1L
                } else {
                    @Suppress("DEPRECATION")
                    (pkgInfo?.versionCode?.toLong() ?: 1L)
                }

                val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(pkg)
                val totalBytes = baseFile.length() + splits.sumOf { File(it).length() }
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

                results.add(
                    InstalledAppInfo(
                        appName = label,
                        packageName = pkg,
                        versionName = versionName,
                        versionCode = versionCode,
                        sourceApkPath = sourcePath,
                        splitApkPaths = splits,
                        isSplitApk = splits.isNotEmpty(),
                        isSystemApp = isSystem,
                        totalSizeBytes = totalBytes
                    )
                )
            }

            results.sortedBy { it.appName.lowercase() }
        }

    fun loadAppIconBitmap(context: Context, packageName: String): Bitmap? {
        return runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToBitmap(drawable)
        }.getOrNull()
    }

    suspend fun exportAppApks(
        app: InstalledAppInfo,
        originalDir: File
    ): Result<ExtractedApkFiles> = withContext(Dispatchers.IO) {
        runCatching {
            originalDir.mkdirs()
            val warnings = mutableListOf<String>()

            val sourceBase = File(app.sourceApkPath)
            if (!sourceBase.exists() || !sourceBase.canRead()) {
                throw SecurityException("Cannot read base APK for ${app.packageName}. The system may restrict access to this package.")
            }

            val destBase = File(originalDir, "base.apk")
            sourceBase.inputStream().use { input ->
                destBase.outputStream().use { output -> input.copyTo(output) }
            }

            val exportedSplits = mutableListOf<File>()
            if (app.isSplitApk) {
                val splitsDir = File(originalDir, "splits").apply { mkdirs() }
                for (splitPath in app.splitApkPaths) {
                    val srcSplit = File(splitPath)
                    if (srcSplit.exists() && srcSplit.canRead()) {
                        val destSplit = File(splitsDir, srcSplit.name)
                        srcSplit.inputStream().use { input ->
                            destSplit.outputStream().use { output -> input.copyTo(output) }
                        }
                        exportedSplits.add(destSplit)
                    } else {
                        warnings.add("Split file ${srcSplit.name} could not be read.")
                    }
                }
                warnings.add(
                    "Split APK detected (${exportedSplits.size} split(s) exported alongside base.apk). " +
                        "Split APKs separate resources/ABIs across multiple files and cannot be merged into one universal APK automatically; editing applies to base.apk."
                )
            }

            ExtractedApkFiles(
                baseApkFile = destBase,
                splitApkFiles = exportedSplits,
                warnings = warnings
            )
        }
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 128
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 128
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
