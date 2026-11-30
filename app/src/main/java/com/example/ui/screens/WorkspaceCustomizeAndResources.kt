package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CustomizationState
import com.example.data.model.ResourceCategory
import com.example.data.model.ResourceFileItem
import com.example.ui.components.StudioCard
import com.example.ui.components.formatFileSize
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CustomizeTabContent(
    state: CustomizationState,
    iconPreview: Bitmap?,
    onUpdateState: ((CustomizationState) -> CustomizationState) -> Unit,
    onPickNewIcon: (Uri) -> Unit,
    onSaveChanges: () -> Unit,
    onOpenManifestInEditor: () -> Unit,
    onOpenStringsInEditor: () -> Unit
) {
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onPickNewIcon) }

    var stringFilter by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Live App Identity Preview Card
        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (iconPreview != null) {
                        Image(
                            bitmap = iconPreview.asImageBitmap(),
                            contentDescription = "App icon preview",
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Android, contentDescription = "Icon preview", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.appName.ifBlank { "Untitled App" },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.packageName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "v${state.versionName} (${state.versionCode}) · SDK ${state.minSdk}–${state.targetSdk}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("change_app_icon_button")
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Change Icon")
                    }
                    Button(
                        onClick = onSaveChanges,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_customization_button")
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.hasUnsavedChanges) "Save Changes" else "Saved")
                    }
                }
            }
        }

        // Core Metadata Fields
        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("App Identity & Manifest Metadata", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = state.appName,
                        onValueChange = { v -> onUpdateState { it.copy(appName = v) } },
                        label = { Text("Application Name (app_name)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customize_app_name_input")
                    )
                    OutlinedTextField(
                        value = state.packageName,
                        onValueChange = { v -> onUpdateState { it.copy(packageName = v) } },
                        label = { Text("Package Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customize_package_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.versionName,
                            onValueChange = { v -> onUpdateState { it.copy(versionName = v) } },
                            label = { Text("Version Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = state.versionCode,
                            onValueChange = { v -> onUpdateState { it.copy(versionCode = v.filter { ch -> ch.isDigit() }) } },
                            label = { Text("Version Code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.minSdk,
                            onValueChange = { v -> onUpdateState { it.copy(minSdk = v.filter { ch -> ch.isDigit() }) } },
                            label = { Text("Min SDK") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = state.targetSdk,
                            onValueChange = { v -> onUpdateState { it.copy(targetSdk = v.filter { ch -> ch.isDigit() }) } },
                            label = { Text("Target SDK") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenManifestInEditor,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Edit Manifest XML")
                        }
                        OutlinedButton(
                            onClick = onOpenStringsInEditor,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Edit strings.xml")
                        }
                    }
                }
            }
        }

        // Editable Colors Section
        if (state.colors.isNotEmpty()) {
            item {
                Text("Theme & Resource Colors (${state.colors.size})", style = MaterialTheme.typography.titleMedium)
            }
            items(state.colors.take(25), key = { it.name }) { colorEntry ->
                val swatchColor = remember(colorEntry.hexValue) {
                    runCatching {
                        val clean = colorEntry.hexValue.removePrefix("#")
                        val argb = when (clean.length) {
                            6 -> (0xFF000000L or clean.toLong(16)).toInt()
                            8 -> clean.toLong(16).toInt()
                            else -> 0xFF888888.toInt()
                        }
                        Color(argb)
                    }.getOrDefault(Color.Gray)
                }

                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(swatchColor)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                        )
                        OutlinedTextField(
                            value = colorEntry.hexValue,
                            onValueChange = { newHex ->
                                onUpdateState { cur ->
                                    cur.copy(
                                        colors = cur.colors.map {
                                            if (it.name == colorEntry.name) it.copy(hexValue = newHex) else it
                                        }
                                    )
                                }
                            },
                            label = { Text(colorEntry.name) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Editable Strings Section
        if (state.strings.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("String Resources (${state.strings.size})", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = stringFilter,
                        onValueChange = { stringFilter = it },
                        placeholder = { Text("Filter strings by key or value...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            val visibleStrings = state.strings.filter {
                stringFilter.isBlank() ||
                    it.name.contains(stringFilter, ignoreCase = true) ||
                    it.value.contains(stringFilter, ignoreCase = true)
            }.take(40)

            items(visibleStrings, key = { it.name }) { entry ->
                OutlinedTextField(
                    value = entry.value,
                    onValueChange = { newVal ->
                        onUpdateState { cur ->
                            val updatedAppName = if (entry.name == "app_name") newVal else cur.appName
                            cur.copy(
                                appName = updatedAppName,
                                strings = cur.strings.map {
                                    if (it.name == entry.name) it.copy(value = newVal) else it
                                }
                            )
                        }
                    },
                    label = { Text(entry.name) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun ResourcesTabContent(
    resources: List<ResourceFileItem>,
    onOpenTextResource: (ResourceFileItem) -> Unit,
    onReplaceResourceUri: (ResourceFileItem, Uri) -> Unit,
    onRenameResource: (ResourceFileItem, String) -> Unit,
    onCheckReferences: suspend (ResourceFileItem) -> List<String>,
    onDeleteResource: (ResourceFileItem) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf(ResourceCategory.ALL) }
    var search by remember { mutableStateOf("") }
    var pendingReplaceTarget by remember { mutableStateOf<ResourceFileItem?>(null) }
    var previewImageItem by remember { mutableStateOf<ResourceFileItem?>(null) }
    var renameItem by remember { mutableStateOf<ResourceFileItem?>(null) }
    var deleteCheckState by remember { mutableStateOf<Pair<ResourceFileItem, List<String>>?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val target = pendingReplaceTarget
        if (uri != null && target != null) {
            onReplaceResourceUri(target, uri)
        }
        pendingReplaceTarget = null
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingReplaceTarget
        if (uri != null && target != null) {
            onReplaceResourceUri(target, uri)
        }
        pendingReplaceTarget = null
    }

    val filtered = remember(resources, selectedCategory, search) {
        resources.filter { item ->
            val catOk = selectedCategory == ResourceCategory.ALL || item.category == selectedCategory
            val qOk = search.isBlank() || item.relativePath.contains(search, ignoreCase = true)
            catOk && qOk
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search resources (images, layouts, values, assets)...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ResourceCategory.entries) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category.label) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No resources match the selected filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.absolutePath }) { item ->
                    ResourceRowCard(
                        item = item,
                        onClick = {
                            when {
                                item.isImage -> previewImageItem = item
                                item.isEditableText -> onOpenTextResource(item)
                            }
                        },
                        onReplace = {
                            pendingReplaceTarget = item
                            if (item.isImage) {
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            } else {
                                filePicker.launch(arrayOf("*/*"))
                            }
                        },
                        onRename = { renameItem = item },
                        onDelete = {
                            scope.launch {
                                val refs = onCheckReferences(item)
                                deleteCheckState = item to refs
                            }
                        }
                    )
                }
            }
        }
    }

    previewImageItem?.let { item ->
        val bmp = remember(item.absolutePath) { BitmapFactory.decodeFile(item.absolutePath) }
        AlertDialog(
            onDismissRequest = { previewImageItem = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(item.name) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = item.name,
                            modifier = Modifier
                                .size(140.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        )
                        Text(
                            "${bmp.width} × ${bmp.height} px · ${formatFileSize(item.sizeBytes)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text("Could not decode image preview.", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        item.relativePath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = { previewImageItem = null }) { Text("Close") }
            }
        )
    }

    renameItem?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameItem = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Rename Resource") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Filename") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameResource(target, newName)
                    renameItem = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameItem = null }) { Text("Cancel") }
            }
        )
    }

    deleteCheckState?.let { (target, refs) ->
        AlertDialog(
            onDismissRequest = { deleteCheckState = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Delete ${target.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Are you sure you want to delete '${target.relativePath}'?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (refs.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(StatusWarningBg)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Referenced by ${refs.size} file(s)", style = MaterialTheme.typography.labelLarge, color = StatusWarning)
                            }
                            refs.take(5).forEach { r ->
                                Text("• $r", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteResource(target)
                        deleteCheckState = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCheckState = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ResourceRowCard(
    item: ResourceFileItem,
    onClick: () -> Unit,
    onReplace: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = item.absolutePath, key2 = item.lastModified) {
        value = if (item.isImage) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(item.absolutePath, opts)
                }.getOrNull()
            }
        } else null
    }

    StudioCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = item.name,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isEditableText) Icons.Outlined.Code else Icons.Outlined.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${item.category.label} · ${formatFileSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onReplace) {
                Icon(Icons.Outlined.SwapHoriz, contentDescription = "Replace resource", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onRename) {
                Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Rename resource", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete resource", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
