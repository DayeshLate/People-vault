package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

private val Context.appPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "record_vault_prefs"
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val GITHUB_REPO = stringPreferencesKey("github_repo")
    }

    val themeMode: Flow<ThemeMode> = context.appPreferencesDataStore.data.map { prefs ->
        val raw = prefs[Keys.THEME_MODE]
        ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    val githubRepo: Flow<String> = context.appPreferencesDataStore.data.map { prefs ->
        prefs[Keys.GITHUB_REPO].orEmpty()
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setGithubRepo(repoSlug: String) {
        val cleaned = normalizeRepoSlug(repoSlug)
        context.appPreferencesDataStore.edit { prefs ->
            prefs[Keys.GITHUB_REPO] = cleaned
        }
    }

    companion object {
        private val REPO_REGEX = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")

        fun normalizeRepoSlug(input: String): String {
            val trimmed = input.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .trim('/')
                .removeSuffix(".git")
            return if (REPO_REGEX.matches(trimmed)) trimmed else ""
        }

        fun isValidRepoSlug(input: String): Boolean {
            return normalizeRepoSlug(input).isNotEmpty()
        }
    }
}
