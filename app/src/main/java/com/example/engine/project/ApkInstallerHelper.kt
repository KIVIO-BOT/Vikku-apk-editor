package com.example.engine.project

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ApkInstallStatus {
    data object Idle : ApkInstallStatus
    data object Preparing : ApkInstallStatus
    data class AwaitingUserConfirmation(val message: String) : ApkInstallStatus
    data class Installed(val message: String) : ApkInstallStatus
    data class Failed(val message: String) : ApkInstallStatus
    data class PermissionRequired(val message: String) : ApkInstallStatus
}

object ApkInstallerHelper {
    private const val ACTION_INSTALL_COMMIT = "com.example.APK_STUDIO_INSTALL_COMMIT"

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * Installs an APK using Android's PackageInstaller session API and reports only real
     * OS-confirmed installation results via [onStatus].
     */
    fun installApkWithConfirmation(
        context: Context,
        apkFile: File,
        onStatus: (ApkInstallStatus) -> Unit
    ) {
        if (!apkFile.exists()) {
            onStatus(ApkInstallStatus.Failed("Signed APK file does not exist."))
            return
        }
        if (!canInstallPackages(context)) {
            onStatus(
                ApkInstallStatus.PermissionRequired(
                    "Allow 'Install unknown apps' for APK Studio in system settings to install built APKs."
                )
            )
            return
        }

        onStatus(ApkInstallStatus.Preparing)
        val appContext = context.applicationContext

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != ACTION_INSTALL_COMMIT) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirmIntent != null) {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            appContext.startActivity(confirmIntent)
                            onStatus(ApkInstallStatus.AwaitingUserConfirmation("Confirm installation in Android's system prompt."))
                        } else {
                            unregisterSafely(appContext, this)
                            onStatus(ApkInstallStatus.Failed("System installer confirmation intent was missing."))
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        unregisterSafely(appContext, this)
                        onStatus(ApkInstallStatus.Installed("Android confirmed installation succeeded."))
                    }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        unregisterSafely(appContext, this)
                        onStatus(ApkInstallStatus.Failed("Installation was cancelled."))
                    }
                    else -> {
                        unregisterSafely(appContext, this)
                        onStatus(
                            ApkInstallStatus.Failed(
                                msg ?: "Package installation failed (code $status). " +
                                    "If updating an existing app with a different signature, uninstall the original first."
                            )
                        )
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(ACTION_INSTALL_COMMIT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        runCatching {
            val installer = appContext.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setSize(apkFile.length())
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)

            session.openWrite("apk_studio_package", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }

            val callbackIntent = Intent(ACTION_INSTALL_COMMIT).setPackage(appContext.packageName)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(appContext, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
            session.close()
        }.onFailure { err ->
            unregisterSafely(appContext, receiver)
            onStatus(ApkInstallStatus.Failed("Failed to launch package installer: ${err.message}"))
        }
    }

    private fun unregisterSafely(context: Context, receiver: BroadcastReceiver) {
        runCatching { context.unregisterReceiver(receiver) }
    }

    fun shareApk(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share APK").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    suspend fun saveApkToUri(context: Context, apkFile: File, destUri: Uri): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    apkFile.inputStream().use { it.copyTo(out) }
                } ?: throw IllegalStateException("Cannot write to selected destination.")
                apkFile.length()
            }
        }
}
