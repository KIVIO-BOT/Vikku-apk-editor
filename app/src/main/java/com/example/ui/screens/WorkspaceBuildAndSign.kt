package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.ProjectEntity
import com.example.data.local.SigningKeyEntity
import com.example.data.model.BuildProgress
import com.example.data.model.SignatureVerificationResult
import com.example.engine.project.ApkInstallStatus
import com.example.engine.project.ApkInstallerHelper
import com.example.ui.components.CreateSigningKeyDialog
import com.example.ui.components.StatusBadge
import com.example.ui.components.StudioCard
import com.example.ui.components.formatFileSize
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningBg
import java.io.File

@Composable
fun BuildAndSignTabContent(
    project: ProjectEntity,
    buildProgress: BuildProgress?,
    signingKeys: List<SigningKeyEntity>,
    isSigning: Boolean,
    verificationResult: SignatureVerificationResult?,
    installStatus: ApkInstallStatus,
    onBuildApk: () -> Unit,
    onCancelBuild: () -> Unit,
    onCreateKey: (
        displayName: String,
        alias: String,
        storePass: String,
        keyPass: String,
        cn: String,
        org: String,
        years: Int,
        remember: Boolean,
        setDefault: Boolean
    ) -> Unit,
    onSignApk: (SigningKeyEntity, storePass: String?, keyPass: String?) -> Unit,
    onInstallApk: () -> Unit,
    onShareApk: () -> Unit,
    onSaveApkUri: (Uri) -> Unit
) {
    val context = LocalContext.current
    var selectedKeyId by remember(signingKeys) {
        mutableStateOf(signingKeys.firstOrNull { it.isDefault }?.id ?: signingKeys.firstOrNull()?.id)
    }
    var showCreateKey by remember { mutableStateOf(false) }
    var promptPasswordForKey by remember { mutableStateOf<SigningKeyEntity?>(null) }
    var showOutputFolderDialog by remember { mutableStateOf(false) }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri -> uri?.let(onSaveApkUri) }

    val builtFile = project.lastBuiltApkPath?.let { File(it) }?.takeIf { it.exists() }
    val signedFile = project.lastSignedApkPath?.let { File(it) }?.takeIf { it.exists() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Rebuild APK Section
        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("1. Rebuild APK", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Validates manifest, compiles modified Smali & binary resources, and runs 4/4096-byte zipalign.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusBadge(statusName = project.status)
                    }

                    val isBuilding = buildProgress != null && !buildProgress.isComplete && buildProgress.errorMessage == null
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onBuildApk,
                            enabled = !isBuilding,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("build_apk_button")
                        ) {
                            Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (isBuilding) "Building..." else "Build APK")
                        }
                        if (isBuilding) {
                            OutlinedButton(onClick = onCancelBuild) { Text("Cancel") }
                        }
                    }

                    if (buildProgress != null) {
                        LinearProgressIndicator(
                            progress = { (buildProgress.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Text(
                            text = "${buildProgress.stage} — ${buildProgress.detail} (${buildProgress.percent}%)",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (buildProgress.errorMessage != null) StatusError else MaterialTheme.colorScheme.primary
                        )

                        if (buildProgress.errorMessage != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(StatusErrorBg)
                                    .padding(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = StatusError, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(buildProgress.errorMessage, style = MaterialTheme.typography.bodySmall, color = StatusError)
                                }
                            }
                        }

                        if (buildProgress.warnings.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(StatusWarningBg)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                buildProgress.warnings.forEach { w ->
                                    Text("Warning: $w", style = MaterialTheme.typography.bodySmall, color = StatusWarning)
                                }
                            }
                        }

                        if (buildProgress.logs.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.background)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = buildProgress.logs.takeLast(8).joinToString("\n"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (builtFile != null) {
                        Text(
                            text = "Aligned unsigned APK ready: ${builtFile.name} (${formatFileSize(builtFile.length())})",
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusSuccess
                        )
                    }
                }
            }
        }

        // 2. APK Signing Section
        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("2. Sign APK (v1 / v2 / v3)", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(
                            onClick = { showCreateKey = true },
                            modifier = Modifier.testTag("workspace_create_key_button")
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New Key")
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(StatusWarningBg)
                            .padding(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Signing with a different certificate than the original app prevents Android from installing it as an in-place update. Uninstall the original app first if needed.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    if (signingKeys.isEmpty()) {
                        Text(
                            "No signing keys found. Tap 'New Key' to generate an RSA-2048 signing certificate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        signingKeys.forEach { key ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedKeyId == key.id,
                                    onClick = { selectedKeyId = key.id }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(key.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Alias: ${key.alias} · ${key.keystoreType}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        val chosenKey = signingKeys.firstOrNull { it.id == selectedKeyId } ?: signingKeys.first()
                        Button(
                            onClick = {
                                if (chosenKey.hasStoredCredentials) {
                                    onSignApk(chosenKey, null, null)
                                } else {
                                    promptPasswordForKey = chosenKey
                                }
                            },
                            enabled = builtFile != null && !isSigning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sign_apk_button")
                        ) {
                            if (isSigning) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Signing & Verifying...")
                            } else {
                                Icon(Icons.Outlined.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (builtFile != null) "Sign APK with ${chosenKey.displayName}" else "Build APK First to Sign")
                            }
                        }
                    }
                }
            }
        }

        // 3. Final APK Output Card
        if (signedFile != null) {
            item {
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = StatusSuccess)
                            Spacer(Modifier.width(8.dp))
                            Text("Final Signed APK Output", style = MaterialTheme.typography.titleLarge)
                        }

                        Text(
                            text = "Filename: ${signedFile.name}\n" +
                                "File Size: ${formatFileSize(signedFile.length())}\n" +
                                "Build Status: ${project.status}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        verificationResult?.let { sig ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(if (sig.isVerified) StatusSuccessBg else StatusErrorBg)
                                    .padding(10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = if (sig.isVerified) {
                                            "Signature Verified (v1=${sig.v1Verified}, v2=${sig.v2Verified}, v3=${sig.v3Verified})"
                                        } else {
                                            "Signature Verification Failed"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (sig.isVerified) StatusSuccess else StatusError
                                    )
                                    Text(
                                        text = "SHA-256: ${sig.sha256Fingerprint}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        when (installStatus) {
                            ApkInstallStatus.Idle -> Unit
                            ApkInstallStatus.Preparing -> Text("Preparing Android PackageInstaller session...", style = MaterialTheme.typography.bodySmall, color = StatusInfo)
                            is ApkInstallStatus.AwaitingUserConfirmation -> Text(installStatus.message, style = MaterialTheme.typography.bodySmall, color = StatusWarning)
                            is ApkInstallStatus.Installed -> Text(installStatus.message, style = MaterialTheme.typography.bodySmall, color = StatusSuccess)
                            is ApkInstallStatus.Failed -> Text(installStatus.message, style = MaterialTheme.typography.bodySmall, color = StatusError)
                            is ApkInstallStatus.PermissionRequired -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(installStatus.message, style = MaterialTheme.typography.bodySmall, color = StatusWarning)
                                    OutlinedButton(onClick = { ApkInstallerHelper.openInstallPermissionSettings(context) }) {
                                        Text("Open Install Permission Settings")
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onInstallApk,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("install_apk_button")
                            ) {
                                Icon(Icons.Outlined.InstallMobile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Install APK")
                            }
                            OutlinedButton(
                                onClick = onShareApk,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("share_apk_button")
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share APK")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { saveApkLauncher.launch(signedFile.name) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_apk_button")
                            ) {
                                Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save APK")
                            }
                            OutlinedButton(
                                onClick = { showOutputFolderDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Output Folder")
                            }
                        }

                        OutlinedButton(
                            onClick = onBuildApk,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Build Again")
                        }
                    }
                }
            }
        }
    }

    if (showCreateKey) {
        CreateSigningKeyDialog(
            onDismiss = { showCreateKey = false },
            onCreate = { dName, alias, sPass, kPass, cn, org, yrs, rem, def ->
                onCreateKey(dName, alias, sPass, kPass, cn, org, yrs, rem, def)
                showCreateKey = false
            }
        )
    }

    promptPasswordForKey?.let { key ->
        var storePass by remember { mutableStateOf("") }
        var keyPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { promptPasswordForKey = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Unlock '${key.displayName}'") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = storePass,
                        onValueChange = { storePass = it },
                        label = { Text("Keystore Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = keyPass,
                        onValueChange = { keyPass = it },
                        label = { Text("Key Password (optional if same)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSignApk(key, storePass, keyPass.ifEmpty { storePass })
                    promptPasswordForKey = null
                }) { Text("Sign APK") }
            },
            dismissButton = {
                TextButton(onClick = { promptPasswordForKey = null }) { Text("Cancel") }
            }
        )
    }

    if (showOutputFolderDialog && signedFile != null) {
        val buildFiles = signedFile.parentFile?.listFiles().orEmpty()
        AlertDialog(
            onDismissRequest = { showOutputFolderDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Output Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        signedFile.parent ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    buildFiles.forEach { f ->
                        Text("• ${f.name} (${formatFileSize(f.length())})", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showOutputFolderDialog = false }) { Text("Close") }
            }
        )
    }
}
