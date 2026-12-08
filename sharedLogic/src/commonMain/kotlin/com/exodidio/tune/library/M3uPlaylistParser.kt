package com.exodidio.tune.library

import com.exodidio.tune.sync.LibraryTrack

/** Extended M3U header directive. */
private const val ExtM3u = "#EXTM3U"

/** Extended M3U track info directive: #EXTINF:<duration>,<title> */
private const val ExtInf = "#EXTINF:"

/**
 * Parses an M3U (or M3U8) playlist file, returning the list of file paths / URIs
 * it references, in order. Comment/directive lines (starting with `#`) are
 * skipped; blank lines are skipped.
 */
fun parseM3u(content: String): List<String> {
    val paths = mutableListOf<String>()
    for (line in content.lines()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.startsWith("#")) continue
        paths.add(trimmed)
    }
    return paths
}

/**
 * Builds extended M3U content from title/path pairs. Each entry gets an
 * #EXTINF line (when a title is present) followed by its path.
 */
fun m3uContent(entries: List<Pair<String, String>>): String = buildString {
    appendLine(ExtM3u)
    for ((title, path) in entries) {
        if (title.isNotBlank()) {
            appendLine("$ExtInf:-1,$title")
        }
        appendLine(path)
    }
}

/**
 * Matches M3U paths to library track IDs.
 */
fun matchTracks(m3uPaths: List<String>, tracks: List<LibraryTrack>): List<String> {
    val byPath = tracks.associateBy({ it.audioPath.orEmpty() }, { it.id })
    val byFileName =
        tracks.associateBy({ it.audioPath?.substringAfterLast('/')?.substringAfterLast('\\') ?: it.audioPath.orEmpty() }, { it.id })
    val matched = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    for (path in m3uPaths) {
        var id: String? = byPath[path]
        if (id == null) {
            id = byFileName[path.substringAfterLast('/').substringAfterLast('\\')]
        }
        if (id != null && id !in seen) {
            seen.add(id)
            matched.add(id)
        }
    }
    return matched
}
