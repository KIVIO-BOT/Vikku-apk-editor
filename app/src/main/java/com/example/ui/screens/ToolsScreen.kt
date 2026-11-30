package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.SigningKeyEntity
import com.example.data.model.ApkMetadata
import com.example.data.model.SignatureVerificationResult
import com.example.ui.components.CreateSigningKeyDialog
import com.example.ui.components.StudioCard
import com.example.ui.components.formatFileSize
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess

@Composable
fun ToolsScreen(
    signingKeys: List<SigningKeyEntity>,
    inspectionResult: Pair<ApkMetadata, SignatureVerificationResult?>?,
    onInspectApkUri: (Uri) -> Unit,
    onClearInspection: () -> Unit,
    onImportProjectZipUri: (Uri) -> Unit,
    onCreateSigningKey: (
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
    onImportSigningKey: (
        uri: Uri,
        displayName: String,
        alias: String?,
        storePass: String,
        keyPass: String,
        remember: Boolean,
        setDefault: Boolean
    ) -> Unit,
    onSetDefaultKey: (String) -> Unit,
    onDeleteKey: (SigningKeyEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateKeyDialog by remember { mutableStateOf(false) }
    var pendingImportKeyUri by remember { mutableStateOf<Uri?>(null) }

    val inspectApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onInspectApkUri) }

    val importProjectZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onImportProjectZipUri) }

    val importKeystoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> pendingImportKeyUri = uri }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Developer Tools", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Standalone APK inspection, signature verification, keystore management, and project archives.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("APK Inspector & Signature Verifier", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Verify v1/v2/v3 signatures, inspect manifest SDK levels, native ABIs, and certificate fingerprints.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { inspectApkLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tool_verify_apk_button")
                    ) {
                        Text("Select APK to Inspect & Verify")
                    }
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Import Project Archive (.zip)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Restore an exported APK Studio project ZIP with full structure validation.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { importProjectZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tool_import_project_zip_button")
                    ) {
                        Text("Import APK Studio Project ZIP")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Signing Keys", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { importKeystoreLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.testTag("tool_import_key_button")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import")
                    }
                    Button(
                        onClick = { showCreateKeyDialog = true },
                        modifier = Modifier.testTag("tool_create_key_button")
                    ) {
                        Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Key")
                    }
                }
            }
        }

        if (signingKeys.isEmpty()) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No signing keys configured yet. Create a new RSA-2048 signing key or import an existing PKCS12/BKS/JKS keystore to sign rebuilt APKs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(signingKeys, key = { it.id }) { key ->
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = key.displayName + if (key.isDefault) " (Default)" else "",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Alias: ${key.alias} · ${key.keystoreType} · ${key.organization}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "SHA-256: ${key.sha256Fingerprint.take(29)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onSetDefaultKey(key.id) }) {
                            Icon(
                                imageVector = if (key.isDefault) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                                contentDescription = "Set default key",
                                tint = if (key.isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onDeleteKey(key) }) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete signing key",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateKeyDialog) {
        CreateSigningKeyDialog(
            onDismiss = { showCreateKeyDialog = false },
            onCreate = { dName, alias, sPass, kPass, cn, org, yrs, rem, def ->
                onCreateSigningKey(dName, alias, sPass, kPass, cn, org, yrs, rem, def)
                showCreateKeyDialog = false
            }
        )
    }

    pendingImportKeyUri?.let { uri ->
        ImportKeystoreDialog(
            onDismiss = { pendingImportKeyUri = null },
            onImport = { dName, alias, sPass, kPass, rem, def ->
                onImportSigningKey(uri, dName, alias.takeIf { it.isNotBlank() }, sPass, kPass, rem, def)
                pendingImportKeyUri = null
            }
        )
    }

    inspectionResult?.let { (meta, sig) ->
        AlertDialog(
            onDismissRequest = onClearInspection,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("APK Inspection Result") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${meta.appLabel} (${meta.packageName})", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "File: ${meta.fileName} (${formatFileSize(meta.fileSizeBytes)})\n" +
                            "Version: ${meta.versionName} (${meta.versionCode})\n" +
                            "SDK: Min ${meta.minSdk} · Target ${meta.targetSdk}\n" +
                            "DEX files: ${meta.dexCount} · ABIs: ${meta.nativeAbis.ifEmpty { listOf("Universal/None") }.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (sig != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircleOutline,
                                contentDescription = null,
                                tint = if (sig.isVerified) StatusSuccess else StatusError,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (sig.isVerified) "Signature Valid (v1=${sig.v1Verified}, v2=${sig.v2Verified}, v3=${sig.v3Verified})" else "Signature Invalid or Unsigned",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (sig.isVerified) StatusSuccess else StatusError
                            )
                        }
                        Text(
                            text = "Signer: ${sig.signerSubject}\nSHA-256: ${sig.sha256Fingerprint}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = onClearInspection) { Text("Close") }
            }
        )
    }
}

@Composable
private fun ImportKeystoreDialog(
    onDismiss: () -> Unit,
    onImport: (
        displayName: String,
        alias: String,
        storePass: String,
        keyPass: String,
        remember: Boolean,
        setDefault: Boolean
    ) -> Unit
) {
    var displayName by remember { mutableStateOf("Imported Key") }
    var alias by remember { mutableStateOf("") }
    var storePass by remember { mutableStateOf("") }
    var keyPass by remember { mutableStateOf("") }
    var rememberPass by remember { mutableStateOf(true) }
    var setDefault by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Import Keystore") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Supports PKCS12 (.p12/.pfx), BKS (.bks), and JKS (.jks) keystores.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Alias (optional if single key)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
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
                    label = { Text("Key Password (leave blank if same)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberPass, onCheckedChange = { rememberPass = it })
                    Text("Encrypt & save password locally", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = setDefault, onCheckedChange = { setDefault = it })
                    Text("Set as default key", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onImport(
                        displayName.ifBlank { "Imported Key" },
                        alias.trim(),
                        storePass,
                        keyPass.ifEmpty { storePass },
                        rememberPass,
                        setDefault
                    )
                }
            ) {
                Text("Import Keystore")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
