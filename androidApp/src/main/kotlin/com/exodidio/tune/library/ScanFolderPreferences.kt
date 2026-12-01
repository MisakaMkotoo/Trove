package com.exodidio.tune.library

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val Context.scanFolderDataStore by preferencesDataStore(name = "scan_folders")
private val ScanFoldersKey = stringSetPreferencesKey("scan_folders")
private val ScanFolderSingleKey = stringPreferencesKey("scan_folder_single")

internal fun resolveScanFolders(multi: Set<String>?, single: String?): Set<String> {
    if (multi != null) {
        return multi.asSequence().map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }
    val legacy = single?.trim()?.takeIf { it.isNotBlank() }
    return if (legacy != null) setOf(legacy) else emptySet()
}

internal fun addScanFolderToSet(multi: Set<String>?, single: String?, folder: String): Set<String> {
    val value = folder.trim().takeIf { it.isNotBlank() } ?: return resolveScanFolders(multi, single)
    return resolveScanFolders(multi, single) + value
}

internal fun removeScanFolderFromSet(multi: Set<String>?, single: String?, folder: String): Set<String> =
    resolveScanFolders(multi, single) - folder.trim()

/**
 * Persisted scan folder whitelist (Part B). Stores the raw `OpenDocumentTree`
 * tree URI strings (or file paths when already resolved); see
 * [scanFilePrefixes] for the URI -> filesystem mapping used at scan time.
 * Empty set means "scan everything" (current behavior).
 */
internal class ScanFolderPreferences(private val context: Context) {
    val folders: Flow<Set<String>> = context.scanFolderDataStore.data.map { preferences ->
        resolveScanFolders(preferences[ScanFoldersKey], preferences[ScanFolderSingleKey])
    }

    suspend fun setFolders(folders: Set<String>) {
        val cleaned = folders.asSequence().map { it.trim() }.filter { it.isNotBlank() }.toSet()
        context.scanFolderDataStore.edit { preferences ->
            if (cleaned.isEmpty()) {
                preferences.remove(ScanFoldersKey)
            } else {
                preferences[ScanFoldersKey] = cleaned
            }
            preferences.remove(ScanFolderSingleKey)
        }
    }

    suspend fun addFolder(folder: String) {
        val value = folder.trim().takeIf { it.isNotBlank() } ?: return
        context.scanFolderDataStore.edit { preferences ->
            preferences[ScanFoldersKey] = addScanFolderToSet(
                preferences[ScanFoldersKey],
                preferences[ScanFolderSingleKey],
                value,
            )
            preferences.remove(ScanFolderSingleKey)
        }
    }

    suspend fun removeFolder(folder: String) {
        context.scanFolderDataStore.edit { preferences ->
            val next = removeScanFolderFromSet(
                preferences[ScanFoldersKey],
                preferences[ScanFolderSingleKey],
                folder,
            )
            if (next.isEmpty()) {
                preferences.remove(ScanFoldersKey)
            } else {
                preferences[ScanFoldersKey] = next
            }
            preferences.remove(ScanFolderSingleKey)
        }
    }

    suspend fun clearFolders() {
        context.scanFolderDataStore.edit { preferences ->
            preferences.remove(ScanFoldersKey)
            preferences.remove(ScanFolderSingleKey)
        }
    }

    /**
     * Legacy single-folder accessor kept for compatibility; reads the first entry
     * if set. Clearing removes both single and multi keys so "scan all" always works.
     */
    val folder: Flow<String?> = folders.map { it.firstOrNull() }

    suspend fun setFolder(folder: String?) {
        val value = folder?.trim().takeIf { !it.isNullOrBlank() }
        if (value == null) {
            clearFolders()
        } else {
            context.scanFolderDataStore.edit { preferences ->
                preferences[ScanFolderSingleKey] = value
                preferences[ScanFoldersKey] = setOf(value)
            }
        }
    }

    suspend fun clearFolder() = clearFolders()
}
