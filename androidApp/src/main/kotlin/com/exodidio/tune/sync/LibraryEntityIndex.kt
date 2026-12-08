package com.exodidio.tune.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal data class DerivedLibraryEntities(
    val artists: List<LibraryArtist>,
    val albums: List<LibraryAlbum>,
    val genres: List<LibraryGenre>,
    val composers: List<LibraryComposer>,
)

/** 从曲目元数据单次解析派生艺术家、专辑、流派与作曲家索引。 */
internal object LibraryEntityIndex {
    fun rebuild(
        tracks: List<LibraryTrack>,
        artworkPaths: Map<String, String>,
    ): DerivedLibraryEntities {
        val artistsSeen = mutableMapOf<String, LibraryArtist>()
        val albumsSeen = mutableMapOf<String, LibraryAlbum>()
        val composersSeen = mutableMapOf<String, LibraryComposer>()
        val genresSeen = mutableMapOf<String, LibraryGenre>()
        val genreCounts = mutableMapOf<String, Int>()
        for (track in tracks) {
            val root = runCatching {
                LibrarySyncProtocol.json.parseToJsonElement(track.metadataJson) as? JsonObject
            }.getOrNull() ?: continue
            (root["artists"] as? JsonArray)?.forEach { entry ->
                val obj = entry as? JsonObject ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                val explicitSortName = obj["sort_name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["normalization_key"]?.jsonPrimitive?.contentOrNull
                val explicitCreatedAt = obj["created_at"]?.jsonPrimitive?.contentOrNull
                val artworkKey = obj["artwork_key"]?.jsonPrimitive?.contentOrNull
                    ?: obj["artwork_key_local"]?.jsonPrimitive?.contentOrNull
                val artworkPath = resolveEntityArtwork(artworkKey, id, artworkPaths, track.artworkPath)
                val existing = artistsSeen[id]
                artistsSeen[id] = LibraryArtist(
                    id = id,
                    name = name,
                    sortName = explicitSortName ?: existing?.sortName ?: name,
                    createdAt = explicitCreatedAt ?: existing?.createdAt ?: track.createdAt,
                    artworkPath = artworkPath ?: existing?.artworkPath,
                )
            }
            (root["album"] as? JsonObject)?.let { albumObj ->
                val albumId = albumObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                val title = albumObj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (albumId != null && title.isNotBlank()) {
                    val sortTitle = albumObj["sort_title"]?.jsonPrimitive?.contentOrNull ?: title
                    val year = albumObj["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                    val copyright = albumObj["copyright"]?.jsonPrimitive?.contentOrNull ?: ""
                    val createdAt = albumObj["created_at"]?.jsonPrimitive?.contentOrNull ?: track.createdAt
                    val artworkKey = albumObj["artwork_key"]?.jsonPrimitive?.contentOrNull
                    val artworkPath = resolveEntityArtwork(artworkKey, albumId, artworkPaths, track.artworkPath)
                    var artist = ""
                    var sortArtist = ""
                    var explicitSortArtist = false
                    val albumArtists = root["album_artists"] as? JsonArray
                    if (!albumArtists.isNullOrEmpty()) {
                        val first = albumArtists.firstOrNull { it is JsonObject } as? JsonObject
                        artist = first?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val explicitSortName = first?.get("sort_name")?.jsonPrimitive?.contentOrNull
                        sortArtist = explicitSortName ?: artist
                        explicitSortArtist = explicitSortName != null
                    }
                    if (artist.isBlank()) {
                        val firstTrackArtist = (root["artists"] as? JsonArray)?.firstOrNull { it is JsonObject } as? JsonObject
                        artist = firstTrackArtist?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val explicitSortName = firstTrackArtist?.get("sort_name")?.jsonPrimitive?.contentOrNull
                        sortArtist = explicitSortName ?: artist
                        explicitSortArtist = explicitSortName != null
                    }
                    val existing = albumsSeen[albumId]
                    albumsSeen[albumId] = LibraryAlbum(
                        id = albumId,
                        title = existing?.title?.takeIf { it.isNotBlank() } ?: title,
                        sortTitle = existing?.sortTitle?.takeIf { it.isNotBlank() } ?: sortTitle,
                        sortArtist = if (explicitSortArtist) sortArtist else existing?.sortArtist ?: sortArtist,
                        artist = existing?.artist?.takeIf { it.isNotBlank() } ?: artist,
                        artworkPath = artworkPath ?: existing?.artworkPath,
                        createdAt = existing?.createdAt?.takeIf { it.isNotBlank() } ?: createdAt,
                        year = existing?.year?.takeIf { it > 0 } ?: year,
                        copyright = existing?.copyright?.takeIf { it.isNotBlank() } ?: copyright,
                    )
                }
            }
            (root["composers"] as? JsonArray)?.forEach { entry ->
                val obj = entry as? JsonObject ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                val explicitSortName = obj["sort_name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["normalization_key"]?.jsonPrimitive?.contentOrNull
                val explicitCreatedAt = obj["created_at"]?.jsonPrimitive?.contentOrNull
                val artworkKey = obj["artwork_key"]?.jsonPrimitive?.contentOrNull
                val artworkPath = resolveEntityArtwork(artworkKey, id, artworkPaths, track.artworkPath)
                val existing = composersSeen[id]
                composersSeen[id] = LibraryComposer(
                    id = id,
                    name = name,
                    sortName = explicitSortName ?: existing?.sortName ?: name,
                    createdAt = explicitCreatedAt ?: existing?.createdAt ?: track.createdAt,
                    artworkPath = artworkPath ?: existing?.artworkPath,
                )
            }
            val trackGenreIds = mutableSetOf<String>()
            (root["genres"] as? JsonArray)?.forEach { entry ->
                val obj = entry as? JsonObject ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                trackGenreIds.add(id)
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@forEach
                val explicitSortName = obj["sort_name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["normalization_key"]?.jsonPrimitive?.contentOrNull
                val explicitCreatedAt = obj["created_at"]?.jsonPrimitive?.contentOrNull
                val existing = genresSeen[id]
                genresSeen[id] = LibraryGenre(
                    id = id,
                    name = name,
                    sortName = explicitSortName ?: existing?.sortName ?: name,
                    createdAt = explicitCreatedAt ?: existing?.createdAt ?: track.createdAt,
                )
            }
            trackGenreIds.forEach { gid -> genreCounts[gid] = (genreCounts[gid] ?: 0) + 1 }
        }
        return DerivedLibraryEntities(
            artists = artistsSeen.values.toList(),
            albums = albumsSeen.values.toList(),
            genres = genresSeen.values.map { genre -> genre.copy(trackCount = genreCounts[genre.id] ?: 0) },
            composers = composersSeen.values.toList(),
        )
    }

    private fun resolveEntityArtwork(
        artworkKey: String?,
        entityId: String,
        artworkPaths: Map<String, String>,
        fallbackTrackArtwork: String?,
    ): String? {
        if (artworkKey != null) {
            val direct = artworkPaths[artworkKey]
                ?: artworkPaths["artwork:$entityId"]
                ?: artworkPaths[artworkKey.removePrefix("artwork:")]
            if (direct != null) return direct
        }
        return fallbackTrackArtwork
    }

    fun favoriteJson(metadataJson: String, favorite: Boolean): String {
        val root = runCatching {
            LibrarySyncProtocol.json.parseToJsonElement(metadataJson) as? JsonObject
        }.getOrNull() ?: return metadataJson
        return JsonObject(root + ("is_favorite" to JsonPrimitive(favorite))).toString()
    }
}
