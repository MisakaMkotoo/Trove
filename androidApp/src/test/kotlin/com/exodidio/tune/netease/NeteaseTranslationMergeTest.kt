package com.exodidio.tune.netease

import org.junit.Assert.assertEquals
import org.junit.Test

class NeteaseTranslationMergeTest {
    @Test
    fun mergesEquivalentTimestampsWrittenWithDifferentPrecision() {
        val merged = mergeNeteaseTranslation(
            lrc = "[00:12.3]A\n[00:12.30]B\n",
            tlyric = "[00:12.30]译A\n[00:12.3]译B\n",
        )
        assertEquals(listOf("[00:12.3]A / 译A", "[00:12.30]B / 译B"), merged.lines())
    }

    @Test
    fun keepsSiblingTranslationLinesWhenSourceIsNotSorted() {
        val merged = mergeNeteaseTranslation(
            lrc = "[00:20.00]Second\n[00:10.00]First\n",
            tlyric = "[00:10.00]第一\n[00:20.00]第二\n",
        )
        assertEquals(listOf("[00:20.00]Second / 第二", "[00:10.00]First / 第一"), merged.lines())
    }

    @Test
    fun convertsYrcWordsToLrcTextInsteadOfTimestamps() {
        val lrc = yrcToLrc("[1230,1000](1230,400,0)你(1630,600,0)好")
        assertEquals("[00:01.230]你好", lrc)
    }
}

private fun String.lines(): List<String> = trim().split('\n')
