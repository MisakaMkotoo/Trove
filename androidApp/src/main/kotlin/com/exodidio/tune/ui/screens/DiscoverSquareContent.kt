package com.exodidio.tune.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.R
import com.exodidio.tune.netease.DiscoverPlaylist
import com.exodidio.tune.netease.DiscoverSquareTab
import com.exodidio.tune.netease.MineAlbum
import com.exodidio.tune.netease.NeteaseArtistAlbumItem
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.netease.NeteaseTopArtistItem
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.ui.components.AnchoredPopupMenu
import com.exodidio.tune.ui.components.DiscCard
import com.exodidio.tune.ui.components.LocalControlStyle
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.Selection
import com.exodidio.tune.ui.components.SelectionOption
import com.exodidio.tune.ui.components.TuneRemoteImage
import com.exodidio.tune.ui.components.TuneScrollablePageTitle
import com.exodidio.tune.ui.components.TuneSegmentedTabBar
import com.exodidio.tune.ui.components.pressScale
import com.exodidio.tune.ui.navigation.zoomSharedContainer
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneRadii

/** “全部歌单”是默认态，不在选择面板里列出。 */
private const val ALL_CATEGORY_NAME = "全部歌单"

private val AlbumAreaFilters = listOf(    "ALL" to R.string.discover_square_area_all,
    "ZH" to R.string.discover_square_area_zh,
    "EA" to R.string.discover_square_area_ea,
    "KR" to R.string.discover_square_area_kr,
    "JP" to R.string.discover_square_area_jp,
)

/** 发现广场：歌单广场 / 精品歌单 / 排行榜 / 新碟上架 / 热门歌手。 */
@Composable
internal fun DiscoverSquareContent(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    listState: LazyListState = rememberLazyListState(),
    titleRes: Int = R.string.discover_square_title,
    onOpenPlaylist: (DiscoverPlaylist) -> Unit = {},
    onOpenAlbum: (albumId: Long, name: String, coverUrl: String) -> Unit = { _, _, _ -> },
    onOpenArtist: (artistId: Long, name: String, coverUrl: String) -> Unit = { _, _, _ -> },
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val state by NeteaseRepository.discoverSquare.collectAsStateWithLifecycle()
    val loggedIn by NeteaseRepository.loggedIn.collectAsStateWithLifecycle()
    var contextPlaylistId by remember { mutableStateOf<String?>(null) }
    var contextAlbumId by remember { mutableStateOf<String?>(null) }
    var titleHeightPx by remember { mutableIntStateOf(0) }
    ReportLazyListHeaderScroll(
        listState = listState,
        titleHeightPx = { titleHeightPx },
        hasTitle = true,
    )

    LaunchedEffect(Unit) {
        NeteaseRepository.selectSquareTab(state.activeTab)
    }
    LaunchedEffect(loggedIn) {
        if (loggedIn) NeteaseRepository.loadMine()
    }

    val nearEnd by remember(listState, state.activeTab) {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && last >= total - 4
        }
    }
    LaunchedEffect(
        nearEnd,
        state.activeTab,
        state.playlistsHasMore,
        state.playlistsLoadingMore,
        state.highQualityHasMore,
        state.highQualityLoadingMore,
        state.newAlbumsHasMore,
        state.newAlbumsLoadingMore,
        state.topArtistsHasMore,
        state.topArtistsLoadingMore,
    ) {
        if (!nearEnd) return@LaunchedEffect
        when (state.activeTab) {
            DiscoverSquareTab.Playlists -> if (state.playlistsHasMore && !state.playlistsLoadingMore) {
                NeteaseRepository.loadMoreSquareTopPlaylists()
            }
            DiscoverSquareTab.HighQuality -> if (state.highQualityHasMore && !state.highQualityLoadingMore) {
                NeteaseRepository.loadMoreSquareHighQualityPlaylists()
            }
            DiscoverSquareTab.NewAlbums -> if (state.newAlbumsHasMore && !state.newAlbumsLoadingMore) {
                NeteaseRepository.loadMoreSquareNewAlbums()
            }
            DiscoverSquareTab.TopArtists -> if (state.topArtistsHasMore && !state.topArtistsLoadingMore) {
                NeteaseRepository.loadMoreSquareTopArtists()
            }
            DiscoverSquareTab.Rankings -> Unit
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding(),
        ),
    ) {
        item("square_title") {
            TuneScrollablePageTitle(
                title = stringResource(titleRes),
                scrollOffsetPx = {
                    if (listState.firstVisibleItemIndex == 0) {
                        listState.firstVisibleItemScrollOffset.toFloat()
                    } else {
                        Float.MAX_VALUE
                    }
                },
                onHeightPxChanged = { titleHeightPx = it },
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }

        item("square_tabs") {
            val tabs = listOf(
                DiscoverSquareTab.Playlists to R.string.discover_square_tab_playlists,
                DiscoverSquareTab.HighQuality to R.string.discover_square_tab_high_quality,
                DiscoverSquareTab.Rankings to R.string.discover_square_tab_rankings,
                DiscoverSquareTab.NewAlbums to R.string.discover_square_tab_new_albums,
                DiscoverSquareTab.TopArtists to R.string.discover_square_tab_top_artists,
            )
            val tabLabels = tabs.map { stringResource(it.second) }
            val selectedTabIndex = tabs.indexOfFirst { it.first == state.activeTab }.coerceAtLeast(0)
            TuneSegmentedTabBar(
                tabs = tabLabels,
                selectedIndex = selectedTabIndex,
                onSelect = { index ->
                    tabs.getOrNull(index)?.let { (tab, _) -> NeteaseRepository.selectSquareTab(tab) }
                },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }

        item("square_categories") {
            AnimatedVisibility(
                visible = (state.activeTab == DiscoverSquareTab.Playlists || state.activeTab == DiscoverSquareTab.HighQuality) &&
                    state.categories.isNotEmpty(),
                enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(180)) + expandVertically(tween(200, easing = FastOutSlowInEasing)),
                exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(140)) + shrinkVertically(tween(180, easing = FastOutSlowInEasing)),
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    val grouped = remember(state.categories) {
                        state.categories.groupBy { it.category }.toSortedMap().map { (group, items) ->
                            categoryGroupTitleRes(group) to items.map {
                                Triple(it.name, it.name, categoryIconFor(it.name, group))
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SquareCategoryPicker(
                            groups = grouped.map { (titleRes, items) ->
                                (titleRes?.let { stringResource(it) } ?: "") to items
                            },
                            selectedValue = state.selectedCategory,
                            onSelect = { NeteaseRepository.selectSquareCategory(it) },
                            hideValues = setOf(ALL_CATEGORY_NAME),
                        )
                        if (state.selectedCategory != ALL_CATEGORY_NAME) {
                            SquareCategoryClearButton(
                                onClick = { NeteaseRepository.selectSquareCategory(ALL_CATEGORY_NAME) },
                            )
                        }
                    }
                }
            }
        }

        item("square_album_areas") {
            AnimatedVisibility(
                visible = state.activeTab == DiscoverSquareTab.NewAlbums,
                enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(180)) + expandVertically(tween(200, easing = FastOutSlowInEasing)),
                exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(140)) + shrinkVertically(tween(180, easing = FastOutSlowInEasing)),
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    SquareCategoryPicker(
                        groups = listOf(
                            "" to AlbumAreaFilters.map { (area, labelRes) ->
                                val label = stringResource(labelRes)
                                Triple(area, label, albumAreaIconFor(area))
                            },
                        ),
                        selectedValue = state.newAlbumsArea,
                        onSelect = { NeteaseRepository.selectNewAlbumsArea(it) },
                    )
                }
            }
        }

        when (state.activeTab) {
            DiscoverSquareTab.Playlists -> {
                playlistSquareBody(
                    items = state.playlists,
                    loading = state.playlistsLoading,
                    loadingMore = state.playlistsLoadingMore,
                    hasMore = state.playlistsHasMore,
                    error = state.playlistsError,
                    contextPlaylistId = contextPlaylistId,
                    onContextPlaylistChange = { contextPlaylistId = it },
                    onOpenPlaylist = onOpenPlaylist,
                    onLoadMore = { NeteaseRepository.loadMoreSquareTopPlaylists() },
                )
            }
            DiscoverSquareTab.HighQuality -> {
                playlistSquareBody(
                    items = state.highQuality,
                    loading = state.highQualityLoading,
                    loadingMore = state.highQualityLoadingMore,
                    hasMore = state.highQualityHasMore,
                    error = state.highQualityError,
                    contextPlaylistId = contextPlaylistId,
                    onContextPlaylistChange = { contextPlaylistId = it },
                    onOpenPlaylist = onOpenPlaylist,
                    onLoadMore = { NeteaseRepository.loadMoreSquareHighQualityPlaylists() },
                )
            }
            DiscoverSquareTab.Rankings -> {
                playlistSquareBody(
                    items = state.rankings,
                    loading = state.rankingsLoading,
                    loadingMore = false,
                    hasMore = false,
                    error = state.rankingsError,
                    contextPlaylistId = contextPlaylistId,
                    onContextPlaylistChange = { contextPlaylistId = it },
                    onOpenPlaylist = onOpenPlaylist,
                    onLoadMore = {},
                )
            }
            DiscoverSquareTab.NewAlbums -> {
                when {
                    state.newAlbumsLoading && state.newAlbums.isEmpty() -> item("albums_loading") {
                        SquareLoadingIndicator()
                    }
                    state.newAlbums.isEmpty() -> item("albums_empty") {
                        SquareEmptyHint(state.newAlbumsError ?: stringResource(R.string.discover_square_empty))
                    }
                    else -> {
                        val rows = state.newAlbums.chunked(2)
                        items(rows, key = { row -> row.joinToString("_") { it.id } }) { row ->
                            val itemAnim = if (reduceMotion) Modifier else Modifier.animateItem(
                                fadeInSpec = tween(200, easing = FastOutSlowInEasing),
                                placementSpec = null,
                                fadeOutSpec = null,
                            )
                            SquareTwoColumnRow(
                                first = row[0],
                                second = row.getOrNull(1),
                                modifier = itemAnim,
                            ) { album ->
                                val mineAlbum = MineAlbum(
                                    id = album.id,
                                    name = album.name,
                                    artistName = album.artistName,
                                    coverUrl = album.coverUrl,
                                    trackCount = album.trackCount,
                                    subTimeMs = 0L,
                                )
                                MineAlbumCardContextMenu(
                                    album = mineAlbum,
                                    expanded = contextAlbumId == album.id,
                                    onDismiss = { if (contextAlbumId == album.id) contextAlbumId = null },
                                    onOpen = {
                                        album.id.toLongOrNull()?.let { id ->
                                            onOpenAlbum(id, album.name, album.coverUrl)
                                        }
                                    },
                                ) {
                                    AlbumSquareCard(
                                        album = album,
                                        onClick = {
                                            album.id.toLongOrNull()?.let { id ->
                                                onOpenAlbum(id, album.name, album.coverUrl)
                                            }
                                        },
                                        onLongClick = { contextAlbumId = album.id },
                                    )
                                }
                            }
                        }
                        if (state.newAlbumsLoadingMore) {
                            item("albums_loading_more") { SquareLoadingMoreFooter() }
                        } else if (state.newAlbumsHasMore) {
                            item("albums_load_more") {
                                SquareLoadMoreButton { NeteaseRepository.loadMoreSquareNewAlbums() }
                            }
                        }
                    }
                }
            }
            DiscoverSquareTab.TopArtists -> {
                when {
                    state.topArtistsLoading && state.topArtists.isEmpty() -> item("artists_loading") {
                        SquareLoadingIndicator()
                    }
                    state.topArtists.isEmpty() -> item("artists_empty") {
                        SquareEmptyHint(state.topArtistsError ?: stringResource(R.string.discover_square_empty))
                    }
                    else -> {
                        items(state.topArtists, key = { it.id }) { artist ->
                            val itemAnim = if (reduceMotion) Modifier else Modifier.animateItem(
                                fadeInSpec = tween(200, easing = FastOutSlowInEasing),
                                placementSpec = null,
                                fadeOutSpec = null,
                            )
                            TopArtistRow(
                                rank = state.topArtists.indexOf(artist) + 1,
                                artist = artist,
                                modifier = itemAnim,
                                onClick = {
                                    artist.id.toLongOrNull()?.let { id ->
                                        onOpenArtist(id, artist.name, artist.coverUrl)
                                    }
                                },
                            )
                            HorizontalDivider(
                                color = colors.borderGlass,
                                modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                            )
                        }
                        if (state.topArtistsLoadingMore) {
                            item("artists_loading_more") { SquareLoadingMoreFooter() }
                        } else if (state.topArtistsHasMore) {
                            item("artists_load_more") {
                                SquareLoadMoreButton { NeteaseRepository.loadMoreSquareTopArtists() }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.playlistSquareBody(
    items: List<DiscoverPlaylist>,
    loading: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    contextPlaylistId: String?,
    onContextPlaylistChange: (String?) -> Unit,
    onOpenPlaylist: (DiscoverPlaylist) -> Unit,
    onLoadMore: () -> Unit,
) {
    when {
        loading && items.isEmpty() -> item("sq_loading") { SquareLoadingIndicator() }
        items.isEmpty() -> item("sq_empty") {
            SquareEmptyHint(error ?: stringResource(R.string.discover_square_empty))
        }
        else -> {
            val rows = items.chunked(2)
            items(rows, key = { row -> row.joinToString("_") { it.id } }) { row ->
                val reduceMotion = LocalReduceMotion.current
                val itemAnim = if (reduceMotion) Modifier else Modifier.animateItem(
                    fadeInSpec = tween(200, easing = FastOutSlowInEasing),
                    placementSpec = null,
                    fadeOutSpec = null,
                )
                SquareTwoColumnRow(
                    first = row[0],
                    second = row.getOrNull(1),
                    modifier = itemAnim,
                ) { playlist ->
                    val subtitle = playlist.subtitle.ifBlank {
                        if (playlist.trackCount > 0) stringResource(R.string.netease_track_count, playlist.trackCount)
                        else stringResource(R.string.netease_playlists_title)
                    }
                    NeteasePlaylistCardContextMenu(
                        playlist = playlist,
                        expanded = contextPlaylistId == playlist.id,
                        onDismiss = { if (contextPlaylistId == playlist.id) onContextPlaylistChange(null) },
                    ) {
                        DiscCard(
                            title = playlist.name,
                            subtitle = subtitle,
                            artworkPath = playlist.coverPath,
                            artworkUrl = playlist.coverUrl,
                            fallbackSymbol = MaterialSymbols.QueueMusic,
                            // 与详情页封面同为比例圆角，缩放交接时形状完全一致。
                            artworkShape = RoundedCornerShape(percent = TuneRadii.ArtworkCornerPercent),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenPlaylist(playlist) },
                            onLongClick = { onContextPlaylistChange(playlist.id) },
                            zoomKey = "playlist-cover:${playlist.id}",
                        )
                    }
                }
            }
            if (loadingMore) {
                item("sq_loading_more") { SquareLoadingMoreFooter() }
            } else if (hasMore) {
                item("sq_load_more") { SquareLoadMoreButton(onLoadMore) }
            }
        }
    }
}

@Composable
private fun <T> SquareTwoColumnRow(
    first: T,
    second: T?,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.weight(1f)) { content(first) }
        if (second != null) {
            Box(Modifier.weight(1f)) { content(second) }
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AlbumSquareCard(
    album: NeteaseArtistAlbumItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val subtitle = album.artistName.ifBlank {
        if (album.trackCount > 0) stringResource(R.string.netease_track_count, album.trackCount)
        else stringResource(R.string.album_details_title)
    }
    DiscCard(
        title = album.name,
        subtitle = subtitle,
        artworkUrl = album.coverUrl,
        fallbackSymbol = MaterialSymbols.Album,
        artworkShape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
        zoomKey = "playlist-cover:album:${album.id}",
    )
}

@Composable
private fun TopArtistRow(
    rank: Int,
    artist: NeteaseTopArtistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressTint by animateColorAsState(
        targetValue = if (pressed && !reduceMotion) colors.textMain.copy(alpha = 0.05f) else Color.Transparent,
        animationSpec = if (reduceMotion) snap() else tween(140, easing = FastOutSlowInEasing),
        label = "top-artist-press-tint",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(pressTint)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$rank",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = if (rank <= 3) colors.primary else colors.textMuted,
            modifier = Modifier.padding(end = 12.dp),
        )
        TuneRemoteImage(
            url = artist.coverUrl,
            sizePx = 300,
            modifier = Modifier
                .size(48.dp)
                .zoomSharedContainer("artist-cover:${artist.id}", clipShape = CircleShape)
                .clip(CircleShape)
                .background(colors.glassElevated)
                .border(0.5.dp, colors.borderGlass, CircleShape),
            fallback = {
                MaterialSymbol(symbol = MaterialSymbols.Person, contentDescription = null, size = 24.dp, tint = colors.textMuted)
            },
        )
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
                color = colors.textMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artist.musicSize > 0 || artist.albumSize > 0) {
                Text(
                    text = stringResource(R.string.netease_artist_counts, artist.musicSize, artist.albumSize),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun SquareFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !reduceMotion
    val interactionSource = remember { MutableInteractionSource() }
    val colorSpec = if (reduceMotion) snap<Color>() else tween(180, easing = FastOutSlowInEasing)
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.primary.copy(alpha = 0.16f) else colors.glassElevated,
        animationSpec = colorSpec,
        label = "square-chip-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.primary.copy(alpha = 0.45f) else colors.borderGlass,
        animationSpec = colorSpec,
        label = "square-chip-border",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.textMain,
        animationSpec = colorSpec,
        label = "square-chip-text",
    )
    val shape = if (isLiquidGlass) CircleShape else RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .pressScale(interactionSource, pressedScale = 0.95f)
            .clip(shape)
            .background(bgColor)
            .border(0.5.dp, borderColor, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SquareLoadingIndicator() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
    }
}

@Composable
private fun SquareEmptyHint(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = LocalTuneColors.current.textMuted,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
    )
}

@Composable
private fun SquareLoadingMoreFooter() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun SquareLoadMoreButton(onClick: () -> Unit) {
    val colors = LocalTuneColors.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(shape)
            .background(colors.glassElevated)
            .border(0.5.dp, colors.borderGlass, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.discover_square_load_more),
            style = MaterialTheme.typography.labelLarge,
            color = colors.primary,
        )
    }
}

/** 网易云分类分组：0 语种 / 1 风格 / 2 场景 / 3 情感 / 4 主题。 */
private fun categoryGroupTitleRes(group: Int): Int? = when (group) {
    0 -> R.string.discover_square_group_language
    1 -> R.string.discover_square_group_style
    2 -> R.string.discover_square_group_scene
    3 -> R.string.discover_square_group_emotion
    4 -> R.string.discover_square_group_theme
    else -> null
}

/** 分类名 → 语义化图标；长尾分类按分组兜底。 */
private fun categoryIconFor(name: String, group: Int): String = when (name) {
    "华语", "日语", "韩语", "粤语" -> MaterialSymbols.Translate
    "欧美" -> MaterialSymbols.Public
    "流行", "Bossa Nova", "拉丁", "吉他", "器乐" -> MaterialSymbols.MusicNote
    "摇滚", "金属", "朋克", "兴奋" -> MaterialSymbols.Bolt
    "民谣" -> MaterialSymbols.Forest
    "乡村" -> MaterialSymbols.Agriculture
    "电子", "后摇" -> MaterialSymbols.GraphicEq
    "舞曲" -> MaterialSymbols.Subwoofer
    "说唱", "KTV", "翻唱" -> MaterialSymbols.Mic
    "轻音乐", "New Age", "治愈" -> MaterialSymbols.Spa
    "爵士", "蓝调", "钢琴" -> MaterialSymbols.Piano
    "古典" -> MaterialSymbols.HistoryEdu
    "R&B/Soul", "浪漫" -> MaterialSymbols.Favorite
    "民族", "世界音乐" -> MaterialSymbols.Public
    "综艺" -> MaterialSymbols.People
    "英伦" -> MaterialSymbols.Flag
    "古风" -> MaterialSymbols.StylusFountainPen
    "清晨" -> MaterialSymbols.WbSunny
    "夜晚" -> MaterialSymbols.DarkMode
    "学习" -> MaterialSymbols.MenuBook
    "工作" -> MaterialSymbols.Work
    "午休" -> MaterialSymbols.Bedtime
    "下午茶" -> MaterialSymbols.LocalCafe
    "地铁" -> MaterialSymbols.Train
    "驾车" -> MaterialSymbols.DirectionsCar
    "运动" -> MaterialSymbols.DirectionsRun
    "旅行" -> MaterialSymbols.Flight
    "散步" -> MaterialSymbols.DirectionsWalk
    "酒吧" -> MaterialSymbols.LocalBar
    "怀旧" -> MaterialSymbols.History
    "清新" -> MaterialSymbols.Eco
    "伤感" -> MaterialSymbols.HeartMinus
    "放松" -> MaterialSymbols.SelfImprovement
    "孤独" -> MaterialSymbols.Person
    "感动" -> MaterialSymbols.FavoriteBorder
    "快乐" -> MaterialSymbols.SentimentSatisfied
    "安静" -> MaterialSymbols.Nightlight
    "思念" -> MaterialSymbols.Chat
    "影视原声" -> MaterialSymbols.Movie
    "ACG" -> MaterialSymbols.Animation
    "儿童" -> MaterialSymbols.ChildCare
    "校园" -> MaterialSymbols.School
    "游戏" -> MaterialSymbols.SportsEsports
    "70后", "80后", "90后", "00后" -> MaterialSymbols.Schedule
    "网络歌曲" -> MaterialSymbols.Wifi
    "经典" -> MaterialSymbols.Star
    "榜单" -> MaterialSymbols.BarChart
    else -> when (group) {
        0 -> MaterialSymbols.Translate
        1 -> MaterialSymbols.MusicNote
        2 -> MaterialSymbols.Schedule
        3 -> MaterialSymbols.Favorite
        else -> MaterialSymbols.Label
    }
}

private fun albumAreaIconFor(area: String): String = when (area) {
    "ZH" -> MaterialSymbols.Translate
    "EA" -> MaterialSymbols.Public
    "KR", "JP" -> MaterialSymbols.Flag
    else -> MaterialSymbols.Public
}

/** 清除当前分类，回到默认的“全部歌单”。 */
@Composable
private fun SquareCategoryClearButton(onClick: () -> Unit) {
    val colors = LocalTuneColors.current
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(colors.glassElevated)
            .border(0.5.dp, colors.borderGlass, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialSymbol(MaterialSymbols.Close, null, size = 14.dp, tint = colors.textMuted)
        Text(
            text = stringResource(R.string.discover_square_category_clear),
            modifier = Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMain,
        )
    }
}

/**
 * 分类菜单选择器：入口是胶囊按钮（图标 + 当前值 + 箭头），
 * 菜单内按分组展示、四列一行的单选格，当前项高亮。
 */
@Composable
private fun SquareCategoryPicker(
    groups: List<Pair<String, List<Triple<String, String, String>>>>,
    selectedValue: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideValues: Set<String> = emptySet(),
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = LocalTuneColors.current
    val selectedLabel = groups.asSequence()
        .flatMap { it.second }
        .firstOrNull { it.first == selectedValue }?.second
        ?: selectedValue
    val pillShape = RoundedCornerShape(999.dp)
    var anchorBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    AnchoredPopupMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        modifier = modifier,
        width = 328.dp,
        offset = DpOffset(x = (-8).dp, y = 8.dp),
        shape = RoundedCornerShape(24.dp),
        anchorBoundsInRoot = if (expanded) anchorBounds else null,
        morphFromAnchor = true,
        morphBall = false,
        anchor = {
            androidx.compose.runtime.CompositionLocalProvider(
                com.exodidio.tune.ui.components.LocalIconStyle provides
                    com.exodidio.tune.settings.IconStyle.Material,
            ) {
                Row(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(colors.glassElevated)
                        .border(0.5.dp, colors.borderGlass, pillShape)
                        .onGloballyPositioned { coords ->
                            if (coords.isAttached) anchorBounds = coords.boundsInRoot()
                        }
                        .clickable { expanded = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MaterialSymbol(MaterialSymbols.GridView, null, size = 16.dp, tint = colors.textMuted)
                Text(
                    text = selectedLabel,
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMain,
                )
                MaterialSymbol(
                    MaterialSymbols.UnfoldMore,
                    null,
                    size = 16.dp,
                    tint = colors.textMuted,
                    modifier = Modifier.padding(start = 4.dp),
                )
                }
            }
        },
        menu = {
            // 惰性布局：每次开面板只测量视口内的分组行，避免一次性 measure 全部分类。
            LazyColumn(
                modifier = Modifier.heightIn(max = 420.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                groups.forEach { (title, allItems) ->
                    val items = allItems.filterNot { it.first in hideValues }
                    if (items.isEmpty()) return@forEach
                    if (title.isNotBlank()) {
                        item(key = "cat_header_$title") {
                            Text(
                                text = title,
                                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textMuted,
                            )
                        }
                    }
                    items.chunked(4).forEachIndexed { rowIndex, rowItems ->
                        item(key = "cat_row_${title}_$rowIndex") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowItems.forEach { (value, label, icon) ->
                                    val selected = value == selectedValue
                                    val cellShape = RoundedCornerShape(10.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 38.dp)
                                            .clip(cellShape)
                                            .background(
                                                if (selected) colors.primary.copy(alpha = 0.16f) else Color.Transparent,
                                            )
                                            .selectable(
                                                selected = selected,
                                                role = Role.RadioButton,
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    expanded = false
                                                    onSelect(value)
                                                },
                                            )
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        // 分类图标统一用 Material 风格，不跟随系统的 Apple 图标切换。
                                        androidx.compose.runtime.CompositionLocalProvider(
                                            com.exodidio.tune.ui.components.LocalIconStyle provides
                                                com.exodidio.tune.settings.IconStyle.Material,
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                MaterialSymbol(
                                                    icon,
                                                    null,
                                                    size = 15.dp,
                                                    tint = if (selected) colors.primary else colors.textMuted,
                                                )
                                                // 只有超长文本滚动，图标保持固定。
                                                Text(
                                                    text = label,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .padding(start = 4.dp)
                                                        .basicMarquee(
                                                            initialDelayMillis = 600,
                                                            repeatDelayMillis = 800,
                                                        ),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = if (selected) colors.primary else colors.textMain,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Clip,
                                                )
                                            }
                                        }
                                    }
                                }
                                repeat((4 - rowItems.size).coerceAtLeast(0)) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
