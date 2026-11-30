package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.UserPreferences
import com.example.ui.components.StudioCard
import com.example.ui.theme.ThemePreference
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    projectsPathDisplay: String,
    onThemeChange: (ThemePreference) -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onWordWrapChange: (Boolean) -> Unit,
    onAutoSaveChange: (Boolean) -> Unit,
    onAutoBackupChange: (Boolean) -> Unit,
    onDecodeSmaliChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Appearance, editor ergonomics, and build safety.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Theme Mode", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePreference.entries.forEach { mode ->
                            FilterChip(
                                selected = preferences.themePreference == mode,
                                onClick = { onThemeChange(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("theme_chip_${mode.name}")
                            )
                        }
                    }
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Code Editor", style = MaterialTheme.typography.titleMedium)
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Editor Font Size", style = MaterialTheme.typography.bodyMedium)
                            Text("${preferences.editorFontSizeSp} sp", style = MaterialTheme.typography.labelMedium)
                        }
                        Slider(
                            value = preferences.editorFontSizeSp.toFloat(),
                            onValueChange = { onFontSizeChange(it.roundToInt()) },
                            valueRange = 10f..22f,
                            steps = 11
                        )
                    }
                    SettingToggleRow(
                        title = "Word Wrap",
                        subtitle = "Wrap long XML or Smali lines inside editor viewport",
                        checked = preferences.editorWordWrap,
                        onCheckedChange = onWordWrapChange
                    )
                    SettingToggleRow(
                        title = "Auto-Save Editor Changes",
                        subtitle = "Automatically persist edits to disk after typing pauses",
                        checked = preferences.autoSaveEditor,
                        onCheckedChange = onAutoSaveChange
                    )
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Build & Decompilation", style = MaterialTheme.typography.titleMedium)
                    SettingToggleRow(
                        title = "Auto-Backup Before Build",
                        subtitle = "Snapshot decoded/ and edits/ into backups/ before rebuilding APK",
                        checked = preferences.autoBackupBeforeBuild,
                        onCheckedChange = onAutoBackupChange
                    )
                    SettingToggleRow(
                        title = "Disassemble DEX to Smali on Import",
                        subtitle = "Run Baksmali during APK import (disable for faster resource-only editing)",
                        checked = preferences.decodeSmaliOnImport,
                        onCheckedChange = onDecodeSmaliChange
                    )
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Toolchain & Capabilities", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "• On-Device Engine: Pure-Kotlin AXML/ARSC binary decoder & patcher, Baksmali/Smali 3.0.9 DEX assembler, 4/4096-byte zipalign, and Android apksig 8.7.3 (v1/v2/v3 signing & verification).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• Supported On-Device Builds: Manifest metadata (package, versionName, versionCode, SDK levels, label), strings, colors, multi-density app icons, drawables/assets, and Smali bytecode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• AAPT2 Note: Structural layout XML recompilation or adding brand-new Android resource IDs requires a desktop/external AAPT2 compiler and cannot be compiled natively without an external AAPT2 binary.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Workspace: $projectsPathDisplay",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
