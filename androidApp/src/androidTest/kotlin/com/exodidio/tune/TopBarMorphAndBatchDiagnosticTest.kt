package com.exodidio.tune

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.exodidio.tune.player.PlaybackItem
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.settings.IconStyle
import com.exodidio.tune.settings.ThemeMode
import com.exodidio.tune.sync.LibraryAlbum
import com.exodidio.tune.sync.LibraryPlaylist
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.screens.AlbumDetailsUiState
import com.exodidio.tune.ui.screens.PlaylistDetailsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TopBarMorphAndBatchDiagnosticTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun str(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun playlistDetails_multiSelectTap_andRowStability_andAlignment() {
        val tracks = (1..6).map { i ->
            LibraryTrack(
                id = "t-$i",
                title = "Diagnostic Track $i",
                artists = "Artist $i",
                album = "Album $i",
                metadataJson = """{"duration":180}""",
            )
        }
        val playlist = LibraryPlaylist(id = "pl-1", name = "Diagnostic Mix", trackIds = tracks.map { it.id })
        var state by mutableStateOf(
            AppUiState(
                selectedDestination = AppDestination.Library,
                selectedPlaylistId = playlist.id,
                themeMode = ThemeMode.Light,
                iconStyle = IconStyle.Apple,
                controlStyle = ControlStyle.LiquidGlass,
                mergeBottomBars = false,
                destinationStacks = rootDestinationStacks() + (
                    AppDestination.Library to listOf(AppStackPage.Root, AppStackPage.PlaylistDetails)
                ),
            ),
        )
        val models = AppDestinationModels(
            library = LibraryDestinationModel(
                details = LibraryDetailActions(
                    playlists = PlaylistDetailsUiState(playlist = playlist, tracks = tracks),
                ),
            ),
        )
        val playing = PlaybackState.Playing(
            PlaybackItem("t-1", "Diagnostic Track 1", "Artist 1", "/tmp/t1.flac"),
            positionMs = 1000L,
            durationMs = 180_000L,
        )

        composeTestRule.setContent {
            App(
                uiState = state,
                destinations = models,
                playback = PlaybackModel(state = playing),
                onIntent = { intent ->
                    if (intent is AppIntent.NavigateBack) {
                        val stack = state.stackFor(state.selectedDestination)
                        state = state.copy(
                            destinationStacks = state.destinationStacks + (
                                state.selectedDestination to stack.dropLast(1)
                            ),
                        )
                    }
                },
            )
        }
        composeTestRule.waitForIdle()

        val backNode = composeTestRule.onNodeWithContentDescription(str(R.string.navigate_back))
        val batchNode = composeTestRule.onNodeWithContentDescription(str(R.string.batch_select_enter))
        val moreNode = composeTestRule.onNodeWithContentDescription(str(R.string.album_row_more_options))

        val backBounds = backNode.fetchSemanticsNode().boundsInRoot
        val batchBounds = batchNode.fetchSemanticsNode().boundsInRoot
        val moreBounds = moreNode.fetchSemanticsNode().boundsInRoot
        Log.i(
            "TuneDiag",
            "BOUNDS back=$backBounds batch=$batchBounds more=$moreBounds",
        )
        assertEquals("Back & batch top should align", backBounds.top, batchBounds.top, 2f)
        assertEquals("Back & more top should align", backBounds.top, moreBounds.top, 2f)

        val beforeTrackBounds = (1..4).map { i ->
            composeTestRule.onNodeWithText("Diagnostic Track $i").fetchSemanticsNode().boundsInRoot
        }
        Log.i("TuneDiag", "BEFORE_TRACKS=$beforeTrackBounds")

        // Real pointer down -> 20ms -> up on Checklist
        batchNode.performTouchInput {
            down(center)
            advanceEventTime(20)
            up()
        }
        composeTestRule.waitForIdle()
        // Wait 600ms real time for animations and cooldowns
        Thread.sleep(600)
        composeTestRule.waitForIdle()

        val doneNodes = composeTestRule.onAllNodesWithContentDescription(str(R.string.batch_select_exit))
            .fetchSemanticsNodes()
        val selectAllNodes = composeTestRule.onAllNodesWithContentDescription(str(R.string.batch_select_all))
            .fetchSemanticsNodes()
        Log.i(
            "TuneDiag",
            "AFTER_BATCH doneCount=${doneNodes.size} selectAllCount=${selectAllNodes.size} " +
                "batchEnterCount=${composeTestRule.onAllNodesWithContentDescription(str(R.string.batch_select_enter)).fetchSemanticsNodes().size}",
        )
        assertTrue("Multi-select must stay open after tap (doneCount=${doneNodes.size})", doneNodes.size == 1)

        val afterTrackBounds = (1..4).map { i ->
            composeTestRule.onNodeWithText("Diagnostic Track $i").fetchSemanticsNode().boundsInRoot
        }
        Log.i("TuneDiag", "AFTER_TRACKS=$afterTrackBounds")
        beforeTrackBounds.zip(afterTrackBounds).forEachIndexed { idx, (before, after) ->
            assertEquals(
                "Track ${idx + 1} top shifted on batch enter: before=$before after=$after",
                before.top,
                after.top,
                1.5f,
            )
            assertEquals(
                "Track ${idx + 1} height shifted on batch enter: before=$before after=$after",
                before.height,
                after.height,
                1.5f,
            )
        }
    }

    @Test
    fun playlistDetails_and_home_morphMenu_staysOpenAndExceedsTopBar() {
        val tracks = (1..4).map { i ->
            LibraryTrack("t-$i", "Track $i", "Artist $i", metadataJson = """{"duration":120}""")
        }
        val playlist = LibraryPlaylist(id = "pl-1", name = "Diagnostic Mix", trackIds = tracks.map { it.id })
        var state by mutableStateOf(
            AppUiState(
                selectedDestination = AppDestination.Home,
                selectedPlaylistId = playlist.id,
                themeMode = ThemeMode.Light,
                iconStyle = IconStyle.Apple,
                controlStyle = ControlStyle.LiquidGlass,
                mergeBottomBars = false,
            ),
        )
        val models = AppDestinationModels(
            library = LibraryDestinationModel(
                details = LibraryDetailActions(
                    playlists = PlaylistDetailsUiState(playlist = playlist, tracks = tracks),
                ),
            ),
        )

        composeTestRule.setContent {
            App(uiState = state, destinations = models, onIntent = {})
        }
        composeTestRule.waitForIdle()

        val settingsNode = composeTestRule.onNodeWithContentDescription(str(R.string.destination_settings))
        val settingsBounds = settingsNode.fetchSemanticsNode().boundsInRoot
        Log.i("TuneDiag", "HOME settingsBounds=$settingsBounds")

        settingsNode.performTouchInput {
            down(center)
            advanceEventTime(20)
            up()
        }
        composeTestRule.waitForIdle()
        Thread.sleep(600)
        composeTestRule.waitForIdle()

        val accountNodes = composeTestRule.onAllNodesWithText(str(R.string.account_title))
            .fetchSemanticsNodes()
        Log.i("TuneDiag", "HOME_MENU accountNodes=${accountNodes.size} bounds=${accountNodes.firstOrNull()?.boundsInRoot}")
        assertEquals("Home settings morph menu should stay open", 1, accountNodes.size)
        assertTrue(
            "Home settings menu second item should exceed anchor bottom: ${accountNodes.first().boundsInRoot} vs $settingsBounds",
            accountNodes.first().boundsInRoot.bottom > settingsBounds.bottom + 20f,
        )

        // Dismiss by tapping outside? Or switch to PlaylistDetails
        state = state.copy(
            selectedDestination = AppDestination.Library,
            destinationStacks = rootDestinationStacks() + (
                AppDestination.Library to listOf(AppStackPage.Root, AppStackPage.PlaylistDetails)
            ),
        )
        composeTestRule.waitForIdle()
        Thread.sleep(400)
        composeTestRule.waitForIdle()

        val moreNode = composeTestRule.onNodeWithContentDescription(str(R.string.album_row_more_options))
        val moreBounds = moreNode.fetchSemanticsNode().boundsInRoot
        Log.i("TuneDiag", "PLAYLIST moreBounds=$moreBounds")

        moreNode.performTouchInput {
            down(center)
            advanceEventTime(20)
            up()
        }
        composeTestRule.waitForIdle()
        Thread.sleep(600)
        composeTestRule.waitForIdle()

        val editNodes = composeTestRule.onAllNodesWithText(str(R.string.playlist_edit))
            .fetchSemanticsNodes()
        Log.i("TuneDiag", "PLAYLIST_MENU editNodes=${editNodes.size} bounds=${editNodes.firstOrNull()?.boundsInRoot}")
        assertEquals("Playlist morph menu should stay open", 1, editNodes.size)
        assertTrue(
            "Playlist menu items should extend well below top bar: ${editNodes.first().boundsInRoot} vs $moreBounds",
            editNodes.first().boundsInRoot.bottom > moreBounds.bottom + 80f,
        )
    }

    @Test
    fun albumDetails_multiSelect_keepsTrackRowHeightsAndPositions() {
        val tracks = (1..5).map { i ->
            LibraryTrack("a-$i", "Album Track $i", "Album Artist", trackNumber = i)
        }
        val album = LibraryAlbum(id = "al-1", title = "Diagnostic Album", artist = "Album Artist", year = 2024)
        val state = AppUiState(
            selectedDestination = AppDestination.Library,
            selectedAlbumId = album.id,
            themeMode = ThemeMode.Dark,
            iconStyle = IconStyle.Material,
            controlStyle = ControlStyle.LiquidGlass,
            mergeBottomBars = false,
            destinationStacks = rootDestinationStacks() + (
                AppDestination.Library to listOf(AppStackPage.Root, AppStackPage.AlbumDetails)
            ),
        )
        val models = AppDestinationModels(
            library = LibraryDestinationModel(
                details = LibraryDetailActions(
                    albums = AlbumDetailsUiState(album = album, tracks = tracks),
                ),
            ),
        )
        composeTestRule.setContent {
            App(uiState = state, destinations = models, onIntent = {})
        }
        composeTestRule.waitForIdle()

        val beforeTrackBounds = (1..4).map { i ->
            composeTestRule.onNodeWithText("Album Track $i").fetchSemanticsNode().boundsInRoot
        }
        Log.i("TuneDiag", "ALBUM BEFORE_TRACKS=$beforeTrackBounds")

        composeTestRule.onNodeWithContentDescription(str(R.string.batch_select_enter)).performClick()
        composeTestRule.waitForIdle()
        Thread.sleep(500)
        composeTestRule.waitForIdle()

        val doneNodes = composeTestRule.onAllNodesWithContentDescription(str(R.string.batch_select_exit))
            .fetchSemanticsNodes()
        assertEquals(1, doneNodes.size)

        val afterTrackBounds = (1..4).map { i ->
            composeTestRule.onNodeWithText("Album Track $i").fetchSemanticsNode().boundsInRoot
        }
        Log.i("TuneDiag", "ALBUM AFTER_TRACKS=$afterTrackBounds")
        beforeTrackBounds.zip(afterTrackBounds).forEachIndexed { idx, (before, after) ->
            assertEquals("Album track ${idx + 1} top shifted", before.top, after.top, 1.5f)
            assertEquals("Album track ${idx + 1} height shifted", before.height, after.height, 1.5f)
        }
    }
}
