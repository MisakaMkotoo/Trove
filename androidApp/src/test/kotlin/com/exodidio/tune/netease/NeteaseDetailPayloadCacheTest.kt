package com.exodidio.tune.netease

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class NeteaseDetailPayloadCacheTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `cached detail payload roundtrips`() {
        val payload = NeteasePlaylistPayload(
            id = "123",
            name = "自建歌单",
            coverUrl = "http://example/cover.jpg",
            entries = listOf(
                NeteaseEntryPayload(
                    songId = 42L,
                    title = "歌名",
                    artists = "歌手",
                    album = "专辑",
                    durationMs = 200_000L,
                    coverUrl = "http://example/e.jpg",
                    albumId = 7L,
                    artistIds = listOf(1L, 2L),
                ),
            ),
            description = "desc",
            remoteTrackCount = 1,
        )
        val cached = CachedDetailPayload(fetchedAt = 123L, payload = payload)
        val decoded = json.decodeFromString<CachedDetailPayload>(
            json.encodeToString(CachedDetailPayload.serializer(), cached),
        )
        assertEquals(1, decoded.version)
        assertEquals(payload, decoded.payload)
    }

    @Test
    fun `unknown fields are ignored when decoding`() {
        val legacy = """{"version":1,"fetchedAt":1,"payload":{"id":"9","name":"n",""" +
            """"coverUrl":"u","entries":[],"futureField":true}}"""
        val decoded = json.decodeFromString<CachedDetailPayload>(legacy)
        assertEquals("9", decoded.payload.id)
        assertEquals(1, decoded.version)
    }

    @Test
    fun `owner key separates accounts`() {
        val a = NeteaseDetailPayloadCache.ownerKey("1001")
        val b = NeteaseDetailPayloadCache.ownerKey("1002")
        val guest = NeteaseDetailPayloadCache.ownerKey(null)
        assertEquals(64, a.length)
        assertEquals(true, a != b)
        assertEquals(true, a != guest)
        assertEquals(a, NeteaseDetailPayloadCache.ownerKey("1001"))
    }
}
