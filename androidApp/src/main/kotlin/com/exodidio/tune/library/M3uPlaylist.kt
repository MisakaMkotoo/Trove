package com.exodidio.tune.library

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter

/** Reads text content from a content URI on the IO dispatcher. */
suspend fun readTextFromUri(contentResolver: ContentResolver, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        contentResolver.openInputStream(uri)?.use { stream ->
            stream.bufferedReader().readText()
        } ?: null
    }

/** Writes text content to a content URI on the IO dispatcher. Returns true on success. */
suspend fun writeTextToUri(contentResolver: ContentResolver, uri: Uri, text: String): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openOutputStream(uri)?.use { stream ->
                OutputStreamWriter(stream).use { writer -> writer.write(text) }
            }
            true
        }.getOrNull() == true
    }
