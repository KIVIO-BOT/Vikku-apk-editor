package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "apk_studio_prefs")

data class UserPreferences(
    val themePreference: ThemePreference = ThemePreference.DARK,
    val editorFontSizeSp: Int = 13,
    val editorWordWrap: Boolean = false,
    val autoSaveEditor: Boolean = true,
    val autoBackupBeforeBuild: Boolean = true,
    val decodeSmaliOnImport: Boolean = true
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val THEME = stringPreferencesKey("theme_preference")
        val EDITOR_FONT_SIZE = intPreferencesKey("editor_font_size")
        val EDITOR_WORD_WRAP = booleanPreferencesKey("editor_word_wrap")
        val AUTO_SAVE_EDITOR = booleanPreferencesKey("auto_save_editor")
        val AUTO_BACKUP_BEFORE_BUILD = booleanPreferencesKey("auto_backup_before_build")
        val DECODE_SMALI_ON_IMPORT = booleanPreferencesKey("decode_smali_on_import")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val themeName = prefs[Keys.THEME] ?: ThemePreference.DARK.name
        val theme = runCatching { ThemePreference.valueOf(themeName) }.getOrDefault(ThemePreference.DARK)
        UserPreferences(
            themePreference = theme,
            editorFontSizeSp = (prefs[Keys.EDITOR_FONT_SIZE] ?: 13).coerceIn(10, 22),
            editorWordWrap = prefs[Keys.EDITOR_WORD_WRAP] ?: false,
            autoSaveEditor = prefs[Keys.AUTO_SAVE_EDITOR] ?: true,
            autoBackupBeforeBuild = prefs[Keys.AUTO_BACKUP_BEFORE_BUILD] ?: true,
            decodeSmaliOnImport = prefs[Keys.DECODE_SMALI_ON_IMPORT] ?: true
        )
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setEditorFontSize(sizeSp: Int) {
        context.dataStore.edit { it[Keys.EDITOR_FONT_SIZE] = sizeSp.coerceIn(10, 22) }
    }

    suspend fun setEditorWordWrap(enabled: Boolean) {
        context.dataStore.edit { it[Keys.EDITOR_WORD_WRAP] = enabled }
    }

    suspend fun setAutoSaveEditor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SAVE_EDITOR] = enabled }
    }

    suspend fun setAutoBackupBeforeBuild(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_BACKUP_BEFORE_BUILD] = enabled }
    }

    suspend fun setDecodeSmaliOnImport(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DECODE_SMALI_ON_IMPORT] = enabled }
    }
}
