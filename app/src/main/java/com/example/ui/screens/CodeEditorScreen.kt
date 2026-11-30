package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.CodeSyntaxVisualTransformation
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.viewmodel.EditorDocumentState
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeEditorScreen(
    document: EditorDocumentState,
    fontSizeSp: Int,
    wordWrap: Boolean,
    autoSaveEnabled: Boolean,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRenameFile: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler {
        if (document.isDirty && autoSaveEnabled) {
            onSave()
        }
        onBack()
    }

    var textFieldValue by remember(document.file.absolutePath) {
        mutableStateOf(TextFieldValue(document.content, TextRange(0)))
    }

    // Keep TextFieldValue synced when undo/redo updates document.content externally
    LaunchedEffect(document.content) {
        if (document.content != textFieldValue.text) {
            val safeCursor = textFieldValue.selection.start.coerceIn(0, document.content.length)
            textFieldValue = TextFieldValue(document.content, TextRange(safeCursor))
        }
    }

    // Debounced auto-save
    LaunchedEffect(document.content, autoSaveEnabled) {
        if (autoSaveEnabled && document.isDirty) {
            delay(1200)
            onSave()
        }
    }

    var showFindBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var currentMatchOffset by remember { mutableIntStateOf(0) }
    var showRenameDialog by remember { mutableStateOf(false) }

    val lineCount = remember(textFieldValue.text) {
        textFieldValue.text.count { it == '\n' } + 1
    }

    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()

    val visualTransformation = remember(document.fileType, document.isTooLargeForHighlighting) {
        CodeSyntaxVisualTransformation(document.fileType, enabled = !document.isTooLargeForHighlighting)
    }

    val quickSymbols = remember {
        listOf("<", ">", "/", "=", "\"", "{", "}", "(", ")", ";", "    ")
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = document.file.name + if (document.isDirty) " •" else "",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = MaterialTheme.shapes.extraSmall,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = document.fileType.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = document.relativePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (document.isDirty && autoSaveEnabled) onSave()
                            onBack()
                        },
                        modifier = Modifier.testTag("editor_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close editor")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onUndo,
                        enabled = document.undoStack.isNotEmpty(),
                        modifier = Modifier.testTag("editor_undo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo")
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = document.redoStack.isNotEmpty(),
                        modifier = Modifier.testTag("editor_redo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo")
                    }
                    IconButton(
                        onClick = { showFindBar = !showFindBar },
                        modifier = Modifier.testTag("editor_find_button")
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = "Find and replace")
                    }
                    IconButton(
                        onClick = { showRenameDialog = true },
                        modifier = Modifier.testTag("editor_rename_button")
                    ) {
                        Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Rename file")
                    }
                    IconButton(
                        onClick = onSave,
                        modifier = Modifier.testTag("editor_save_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Save,
                            contentDescription = "Save file",
                            tint = if (document.isDirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp,
                modifier = Modifier.imePadding()
            ) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(quickSymbols) { sym ->
                        OutlinedButton(
                            onClick = {
                                val sel = textFieldValue.selection
                                val newText = textFieldValue.text.replaceRange(sel.min, sel.max, sym)
                                val cursor = sel.min + sym.length
                                textFieldValue = TextFieldValue(newText, TextRange(cursor))
                                onContentChange(newText)
                            },
                            modifier = Modifier.height(36.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = if (sym == "    ") "TAB" else sym,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showFindBar) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it; currentMatchOffset = 0 },
                                placeholder = { Text("Find...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                if (searchQuery.isNotEmpty()) {
                                    val text = textFieldValue.text
                                    var found = text.indexOf(searchQuery, currentMatchOffset, ignoreCase = true)
                                    if (found < 0) found = text.indexOf(searchQuery, 0, ignoreCase = true)
                                    if (found >= 0) {
                                        currentMatchOffset = found + searchQuery.length
                                        textFieldValue = textFieldValue.copy(
                                            selection = TextRange(found, found + searchQuery.length)
                                        )
                                    }
                                }
                            }) {
                                Text("Next")
                            }
                            IconButton(onClick = { showFindBar = false }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Close search")
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = replaceQuery,
                                onValueChange = { replaceQuery = it },
                                placeholder = { Text("Replace with...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(onClick = {
                                if (searchQuery.isNotEmpty()) {
                                    val sel = textFieldValue.selection
                                    val selected = textFieldValue.text.substring(sel.min, sel.max)
                                    if (selected.equals(searchQuery, ignoreCase = true)) {
                                        val updated = textFieldValue.text.replaceRange(sel.min, sel.max, replaceQuery)
                                        textFieldValue = TextFieldValue(updated, TextRange(sel.min + replaceQuery.length))
                                        onContentChange(updated)
                                    }
                                }
                            }) {
                                Text("Replace")
                            }
                            OutlinedButton(onClick = {
                                if (searchQuery.isNotEmpty()) {
                                    val updated = textFieldValue.text.replace(searchQuery, replaceQuery, ignoreCase = true)
                                    textFieldValue = TextFieldValue(updated, TextRange(0))
                                    onContentChange(updated)
                                }
                            }) {
                                Icon(Icons.Outlined.FindReplace, contentDescription = "Replace all", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("All")
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }

            if (document.isTooLargeForHighlighting) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Large file mode: syntax highlighting paused for smooth scrolling.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val codeStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * 1.45f).sp,
                color = MaterialTheme.colorScheme.onBackground
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(verticalScroll)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                // Line number gutter
                Column(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.End
                ) {
                    val lineNumbersText = remember(lineCount) {
                        (1..lineCount).joinToString("\n")
                    }
                    Text(
                        text = lineNumbersText,
                        style = codeStyle.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            textAlign = TextAlign.End
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (wordWrap) Modifier else Modifier.horizontalScroll(horizontalScroll))
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    BasicTextField(
                        value = textFieldValue,
                        onValueChange = { incoming ->
                            val updatedValue = applyAutoIndentIfNewlineInserted(textFieldValue, incoming)
                            textFieldValue = updatedValue
                            onContentChange(updatedValue.text)
                        },
                        textStyle = codeStyle,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        visualTransformation = visualTransformation,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("code_editor_input")
                    )
                }
            }
        }
    }

    if (showRenameDialog) {
        var newName by remember(document.file.name) { mutableStateOf(document.file.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Rename File") },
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
                    onRenameFile(newName)
                    showRenameDialog = false
                }) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private fun applyAutoIndentIfNewlineInserted(
    previous: TextFieldValue,
    incoming: TextFieldValue
): TextFieldValue {
    if (incoming.text.length != previous.text.length + 1) return incoming
    val cursor = incoming.selection.start
    if (cursor <= 0 || cursor > incoming.text.length) return incoming
    if (incoming.text[cursor - 1] != '\n') return incoming

    val prevLineStart = incoming.text.lastIndexOf('\n', cursor - 2) + 1
    val prevLine = incoming.text.substring(prevLineStart, cursor - 1)
    val baseIndent = prevLine.takeWhile { it == ' ' || it == '\t' }
    val trimmed = prevLine.trimEnd()
    val extraIndent = if (trimmed.endsWith("{") || (trimmed.startsWith("<") && !trimmed.startsWith("</") && !trimmed.endsWith("/>") && !trimmed.startsWith("<?"))) {
        "  "
    } else ""
    val insertIndent = baseIndent + extraIndent
    if (insertIndent.isEmpty()) return incoming

    val finalText = incoming.text.substring(0, cursor) + insertIndent + incoming.text.substring(cursor)
    return TextFieldValue(finalText, TextRange(cursor + insertIndent.length))
}
