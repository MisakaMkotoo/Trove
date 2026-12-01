package com.exodidio.tune.ui.components

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.exodidio.tune.settings.ThemeMode
import com.exodidio.tune.ui.theme.TuneTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TuneOverscrollComposeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun horizontalLazyRowPullWithOppositeReleaseAlwaysSpringsBackToZero() {
        var rowOverscroll: OverscrollEffect? = null
        composeTestRule.setContent {
            TuneTheme(themeMode = ThemeMode.Light) {
                val overscroll = rememberOverscrollEffect()
                rowOverscroll = overscroll
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .testTag("horizontal_row"),
                    overscrollEffect = overscroll,
                ) {
                    items(10) { idx ->
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .background(if (idx % 2 == 0) Color.Gray else Color.LightGray),
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("horizontal_row").performTouchInput {
            down(center)
            moveBy(Offset(260f, 0f))
            // Small opposite rebound motion right before finger lift.
            moveBy(Offset(-6f, 0f))
            up()
        }
        composeTestRule.waitForIdle()

        val bounce = rowOverscroll as TuneBounceOverscrollEffect
        assertFalse(bounce.isInProgress)
        assertEquals(0f, bounce.horizontalOffsetPx, 0.5f)
    }

    @Test
    fun rootHeaderRemainsAnchoredWhileBodyPullsDownBelowTitle() {
        var verticalOverscroll: OverscrollEffect? = null
        composeTestRule.setContent {
            TuneTheme(themeMode = ThemeMode.Light) {
                val overscroll = rememberOverscrollEffect()
                verticalOverscroll = overscroll
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("root_list"),
                    overscrollEffect = overscroll,
                ) {
                    item(key = "title") {
                        Text(
                            text = "Home",
                            modifier = Modifier
                                .testTag("root_title")
                                .rootHeaderAnchoredDuringTopOverscroll(overscroll)
                                .height(48.dp),
                        )
                    }
                    item(key = "body") {
                        Box(
                            modifier = Modifier
                                .testTag("root_body")
                                .fillMaxWidth()
                                .height(200.dp)
                                .background(Color.LightGray),
                        )
                    }
                }
            }
        }

        val initialTitleTop = composeTestRule.onNodeWithTag("root_title").fetchSemanticsNode().boundsInRoot.top
        val initialBodyTop = composeTestRule.onNodeWithTag("root_body").fetchSemanticsNode().boundsInRoot.top

        composeTestRule.onNodeWithTag("root_list").performTouchInput {
            down(center)
            moveBy(Offset(0f, 240f))
        }
        composeTestRule.waitForIdle()

        val pulledTitleTop = composeTestRule.onNodeWithTag("root_title").fetchSemanticsNode().boundsInRoot.top
        val pulledBodyTop = composeTestRule.onNodeWithTag("root_body").fetchSemanticsNode().boundsInRoot.top

        assertEquals(initialTitleTop, pulledTitleTop, 2f)
        assertTrue(pulledBodyTop > initialBodyTop + 40f)

        composeTestRule.onNodeWithTag("root_list").performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()

        val settledBodyTop = composeTestRule.onNodeWithTag("root_body").fetchSemanticsNode().boundsInRoot.top
        assertEquals(initialBodyTop, settledBodyTop, 2f)
        assertFalse((verticalOverscroll as TuneBounceOverscrollEffect).isInProgress)
    }
}
