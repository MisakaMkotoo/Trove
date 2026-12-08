package com.exodidio.tune.netease

import java.time.ZoneId
import java.time.ZonedDateTime
import com.exodidio.tune.sync.LibraryTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFeedCacheTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `fetched after today 6am is fresh`() {
        assertTrue(HomeFeedCache.isFresh(fetchedAt = at(2026, 11, 30, 7), now = at(2026, 11, 30, 22)))
    }

    @Test
    fun `fetched before today 6am is stale same day`() {
        assertFalse(HomeFeedCache.isFresh(fetchedAt = at(2026, 11, 30, 5), now = at(2026, 11, 30, 7)))
    }

    @Test
    fun `yesterday evening is still fresh before todays 6am boundary`() {
        // 01:00 时"今天"的日界还停在昨天 06:00，昨晚 22:00 拉的缓存仍算新鲜。
        assertTrue(HomeFeedCache.isFresh(fetchedAt = at(2026, 11, 29, 22), now = at(2026, 11, 30, 1)))
    }

    @Test
    fun `invalid timestamps are stale`() {
        assertFalse(HomeFeedCache.isFresh(fetchedAt = 0L, now = at(2026, 11, 30, 12)))
        assertFalse(HomeFeedCache.isFresh(fetchedAt = at(2026, 11, 30, 13), now = at(2026, 11, 30, 12)))
    }

    @Test
    fun `owner key separates accounts and guests`() {
        val guest = HomeFeedCache.ownerKey(null)
        val guestBlank = HomeFeedCache.ownerKey("")
        val a = HomeFeedCache.ownerKey("1001")
        val b = HomeFeedCache.ownerKey("1002")
        assertEquals(guest, guestBlank)
        assertTrue(guest != a)
        assertTrue(a != b)
        assertEquals(64, a.length)
        // 同一账号稳定不变（cookie 轮换不再生成新 key）。
        assertEquals(a, HomeFeedCache.ownerKey("1001"))
        assertTrue(a != NeteaseCacheIdentity.legacyOwnerKey("MUSIC_U=aaa"))
    }

    @Test
    fun `artist detail cache roundtrips and keeps freshness rule`() {
        val state = NeteaseArtistDetailState(
            artistId = "2116",
            name = "陈奕迅",
            songs = listOf(LibraryTrack(id = "netease:1", title = "十年")),
            albums = listOf(NeteaseArtistAlbumItem(id = "10", name = "U87")),
            songsTotal = 1,
        )
        val cached = CachedArtistDetail(fetchedAt = at(2026, 11, 30, 7), state = state)
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val reencoded = json.encodeToString(CachedArtistDetail.serializer(), cached)
        val decoded = json.decodeFromString(CachedArtistDetail.serializer(), reencoded)
        assertEquals(state.artistId, decoded.state.artistId)
        assertEquals(1, decoded.state.songs.size)
        assertEquals("U87", decoded.state.albums.first().name)
        assertTrue(NeteaseArtistCache.isFresh(decoded, now = at(2026, 11, 30, 22)))
        assertFalse(NeteaseArtistCache.isFresh(decoded, now = at(2026, 12, 1, 7)))
    }
}
