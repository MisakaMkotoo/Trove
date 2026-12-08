package com.exodidio.tune.lyrics.autosync

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSyncUnitMergeTest {
    @Test
    fun mergesConsecutiveUnitsSharingTokenId() {
        val units = listOf(
            AutoSyncUnit("こ", 100, 200, groupId = 0),
            AutoSyncUnit("の", 200, 350, groupId = 0),
            AutoSyncUnit("歌", 400, 600, groupId = 1),
        )
        val merged = mergeAutoSyncUnitsByGroup(units)
        assertEquals(listOf("この", "歌"), merged.map { it.text })
        assertEquals(100L, merged[0].startMs)
        assertEquals(350L, merged[0].endMs)
        assertEquals(400L, merged[1].startMs)
    }

    @Test
    fun keepsUnitsWithoutTokenIdAndAcrossDifferentTokens() {
        val units = listOf(
            AutoSyncUnit("a", 0, 100),
            AutoSyncUnit("b", 100, 200, groupId = null),
            AutoSyncUnit("c", 200, 300, groupId = 2),
            AutoSyncUnit("d", 300, 400, groupId = 3),
        )
        val merged = mergeAutoSyncUnitsByGroup(units)
        assertEquals(listOf("a", "b", "c", "d"), merged.map { it.text })
    }

    @Test
    fun doesNotRejoinNonContiguousGroups() {
        val units = listOf(
            AutoSyncUnit("甲", 0, 100, groupId = 0),
            AutoSyncUnit("乙", 100, 200, groupId = 1),
            AutoSyncUnit("丙", 200, 300, groupId = 0),
        )
        val merged = mergeAutoSyncUnitsByGroup(units)
        assertEquals(listOf("甲", "乙", "丙"), merged.map { it.text })
    }
}
