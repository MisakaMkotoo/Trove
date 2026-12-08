package com.exodidio.tune.netease

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NeteaseTrackParserTest {
    @Test
    fun parsesTrackMergesTranslationAndConvertsYrc() {
        val trackJson = buildJsonObject {
            put("id", 186016L)
            put("name", "晴天")
            put("dt", 269000L)
            put("ar", buildJsonArray {
                add(buildJsonObject { put("id", 6452L); put("name", "周杰伦") })
            })
            put("al", buildJsonObject { put("id", 18905L); put("name", "叶惠美"); put("picUrl", "https://example.com/a.jpg") })
        }
        val parsed = parseNeteaseTrack(trackJson, "")!!
        assertEquals(186016L, parsed.songId)
        assertEquals("晴天", parsed.title)
        assertEquals("周杰伦", parsed.artists)

        val merged = mergeNeteaseTranslation("[00:12.3]A\n", "[00:12.30]译A\n").trim()
        assertEquals("[00:12.3]A / 译A", merged)

        assertEquals("[00:01.230]你好", yrcToLrc("[1230,1000](1230,400,0)你(1630,600,0)好"))
        assertTrue(isNeteaseTrialSource(buildJsonObject { put("freeTrialInfo", buildJsonObject { put("start", 0) }) }))
    }
}
