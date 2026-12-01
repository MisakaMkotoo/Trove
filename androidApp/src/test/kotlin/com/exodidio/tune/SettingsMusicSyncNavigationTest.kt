package com.exodidio.tune

import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.settings.IconStyle
import com.exodidio.tune.settings.ThemeAccentColor
import com.exodidio.tune.settings.ThemeMode
import com.exodidio.tune.settings.PlayerTheme
import com.exodidio.tune.settings.ThemeModeStore
import com.exodidio.tune.ui.navigation.titleRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsMusicSyncNavigationTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `music sync page belongs to the settings destination`() {
        assertEquals(AppDestination.Settings, AppStackPage.SettingsMusicSync.destination)
    }

    @Test
    fun `music sync page resolves to the music sync title`() {
        assertEquals(R.string.music_sync_title, AppStackPage.SettingsMusicSync.titleRes(AppDestination.Settings))
    }

    @Test
    fun `opening the music sync page selects settings and pushes the page`() = runTest {
        val viewModel = MainViewModel(MusicSyncFakeThemeModeStore())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.dispatch(AppIntent.OpenPage(AppStackPage.SettingsMusicSync))
        advanceUntilIdle()

        assertEquals(AppDestination.Settings, viewModel.uiState.value.selectedDestination)
        assertEquals(AppStackPage.SettingsMusicSync, viewModel.uiState.value.currentPage)

        viewModel.dispatch(AppIntent.NavigateBack)
        advanceUntilIdle()

        assertEquals(AppStackPage.Root, viewModel.uiState.value.currentPage)
    }

    @Test
    fun `opening insight from mine keeps mine stack and pops back cleanly`() = runTest {
        val viewModel = MainViewModel(MusicSyncFakeThemeModeStore())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        viewModel.dispatch(AppIntent.SelectDestination(AppDestination.Mine))
        viewModel.dispatch(AppIntent.OpenPageHere(AppStackPage.SettingsInsight))
        advanceUntilIdle()

        assertEquals(AppDestination.Mine, viewModel.uiState.value.selectedDestination)
        assertEquals(AppStackPage.SettingsInsight, viewModel.uiState.value.currentPage)

        viewModel.dispatch(AppIntent.NavigateBack)
        advanceUntilIdle()

        assertEquals(AppDestination.Mine, viewModel.uiState.value.selectedDestination)
        assertEquals(AppStackPage.Root, viewModel.uiState.value.currentPage)
    }

    @Test
    fun `opening ncm import and lyrics from settings pushes onto settings stack`() = runTest {
        val viewModel = MainViewModel(MusicSyncFakeThemeModeStore())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.dispatch(AppIntent.OpenPage(AppStackPage.SettingsNcmImport))
        advanceUntilIdle()
        assertEquals(AppDestination.Settings, viewModel.uiState.value.selectedDestination)
        assertEquals(AppStackPage.SettingsNcmImport, viewModel.uiState.value.currentPage)

        viewModel.dispatch(AppIntent.OpenPage(AppStackPage.SettingsLyrics))
        advanceUntilIdle()
        assertEquals(AppStackPage.SettingsLyrics, viewModel.uiState.value.currentPage)
    }
}

private class MusicSyncFakeThemeModeStore(initialThemeMode: ThemeMode = ThemeMode.System) : ThemeModeStore {
    private val mutableThemeMode = MutableStateFlow(initialThemeMode)
    private val mutableReduceTransparency = MutableStateFlow(false)
    override val themeMode: Flow<ThemeMode> = mutableThemeMode
    override val reduceTransparency: Flow<Boolean> = mutableReduceTransparency
    override val playerTheme: Flow<PlayerTheme> = kotlinx.coroutines.flow.MutableStateFlow(PlayerTheme.Standard)
    override val showVolumeSlider: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val fullscreenArtwork: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val fullscreenLyrics: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val visibleTabs: Flow<List<AppDestination>> = kotlinx.coroutines.flow.MutableStateFlow(AppDestination.entries.toList())
    override val keepScreenOn: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val lyricsFontLevel: Flow<Int> = kotlinx.coroutines.flow.MutableStateFlow(1)
    override val showGenres: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val showComposers: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val rememberTabPage: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(true)
    override val mergeBottomBars: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(true)
    override val iconStyle: Flow<IconStyle> = kotlinx.coroutines.flow.MutableStateFlow(IconStyle.Material)
    override val controlStyle: Flow<ControlStyle> = kotlinx.coroutines.flow.MutableStateFlow(ControlStyle.Frosted)
    override val liquidGlassBlurDp: Flow<Float> = kotlinx.coroutines.flow.MutableStateFlow(com.exodidio.tune.settings.DefaultLiquidGlassBlurDp)
    override val accentColor: Flow<ThemeAccentColor> = kotlinx.coroutines.flow.MutableStateFlow(ThemeAccentColor.Red)
    override val mergeMineAndLibrary: Flow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val featuredCardStyle: Flow<com.exodidio.tune.settings.FeaturedCardStyle> =
        kotlinx.coroutines.flow.MutableStateFlow(com.exodidio.tune.settings.FeaturedCardStyle.Smooth)
    override suspend fun setThemeMode(themeMode: ThemeMode) {
        mutableThemeMode.value = themeMode
    }
    override suspend fun setReduceTransparency(enabled: Boolean) {
        mutableReduceTransparency.value = enabled
    }
    override suspend fun setPlayerTheme(theme: PlayerTheme) {}
    override suspend fun setShowVolumeSlider(enabled: Boolean) {}
    override suspend fun setFullscreenArtwork(enabled: Boolean) {}
    override suspend fun setFullscreenLyrics(enabled: Boolean) {}
    override suspend fun setVisibleTabs(visibleTabs: List<AppDestination>) {}
    override suspend fun setKeepScreenOn(enabled: Boolean) {}
    override suspend fun setLyricsFontLevel(level: Int) {}
    override suspend fun setShowGenres(enabled: Boolean) {}
    override suspend fun setShowComposers(enabled: Boolean) {}
    override suspend fun setRememberTabPage(enabled: Boolean) {}
    override suspend fun setMergeBottomBars(enabled: Boolean) {}
    override suspend fun setIconStyle(style: IconStyle) {}
    override suspend fun setControlStyle(style: ControlStyle) {}
    override suspend fun setLiquidGlassBlurDp(blurDp: Float) {}
    override suspend fun setAccentColor(accentColor: ThemeAccentColor) {}
    override suspend fun setMergeMineAndLibrary(enabled: Boolean) {}
    override suspend fun setFeaturedCardStyle(style: com.exodidio.tune.settings.FeaturedCardStyle) {}
}
