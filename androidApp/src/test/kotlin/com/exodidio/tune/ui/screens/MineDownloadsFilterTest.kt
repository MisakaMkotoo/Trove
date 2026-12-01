package com.exodidio.tune.ui.screens

import com.exodidio.tune.sync.LibraryTrack
import org.junit.Assert.assertEquals
import org.junit.Test

class MineDownloadsFilterTest {
    @Test
    fun filterDownloadedTracksMatchesTitleArtistAndAlbum() {
        val tracks = listOf(
            LibraryTrack("t1", "晴天", "周杰伦", "叶惠美"),
            LibraryTrack("t2", "Nightglow", "Tanya Chua", "Honkai"),
            LibraryTrack("t3", "夜曲", "周杰伦", "十一月的萧邦"),
        )

        assertEquals(listOf("t1", "t2", "t3"), filterDownloadedTracks(tracks, "").map { it.id })
        assertEquals(listOf("t1", "t3"), filterDownloadedTracks(tracks, "周杰伦").map { it.id })
        assertEquals(listOf("t2"), filterDownloadedTracks(tracks, "honkai").map { it.id })
        assertEquals(listOf("t2"), filterDownloadedTracks(tracks, "NIGHTGLOW").map { it.id })
        assertEquals(emptyList<String>(), filterDownloadedTracks(tracks, "不存在").map { it.id })
    }
}
