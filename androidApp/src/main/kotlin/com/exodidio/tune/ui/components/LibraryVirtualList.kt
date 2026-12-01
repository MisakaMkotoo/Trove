package com.exodidio.tune.ui.components

import androidx.compose.foundation.background
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.exodidio.tune.ui.theme.LocalTuneColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

internal class PullDownFilterState(
    val visible: Boolean,
    val hideDistancePx: Float,
    val revealDistancePx: Float,
    val isUserDragging: Boolean,
    val scrollConnection: NestedScrollConnection,
)

@Composable
internal fun rememberPullDownFilterState(
    listState: LazyListState,
    filterKey: Any?,
    filterActive: Boolean,
    enabled: Boolean = true,
): PullDownFilterState {
    var filterVisible by rememberSaveable(filterKey) { mutableStateOf(false) }
    var revealDistancePx by remember(filterKey) { mutableFloatStateOf(0f) }
    var hideDistancePx by remember(filterKey) { mutableFloatStateOf(0f) }
    val filterThresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()

    LaunchedEffect(enabled) {
        if (!enabled) {
            filterVisible = false
            revealDistancePx = 0f
            hideDistancePx = 0f
        }
    }
    LaunchedEffect(filterActive) {
        if (filterActive && enabled) {
            filterVisible = true
            hideDistancePx = 0f
        }
    }
    LaunchedEffect(isUserDragging, filterActive) {
        if (!isUserDragging) {
            if (!filterVisible && !filterActive) revealDistancePx = 0f
            if (filterVisible && !filterActive) hideDistancePx = 0f
        }
    }

    val scrollConnection = remember(listState, filterActive, enabled, filterThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !enabled) return Offset.Zero
                if (!filterVisible && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 && available.y > 0f) {
                    revealDistancePx += available.y
                    if (revealDistancePx >= filterThresholdPx) {
                        filterVisible = true
                        hideDistancePx = 0f
                        revealDistancePx = 0f
                    }
                    return Offset(0f, available.y)
                } else if (!filterVisible && revealDistancePx > 0f && available.y < 0f) {
                    val consumedY = maxOf(available.y, -revealDistancePx)
                    revealDistancePx += consumedY
                    return Offset(0f, consumedY)
                } else if (filterVisible && !filterActive && available.y < 0f) {
                    hideDistancePx = (hideDistancePx - available.y).coerceAtMost(filterThresholdPx)
                    if (hideDistancePx >= filterThresholdPx) {
                        filterVisible = false
                    }
                    return Offset(0f, available.y)
                } else if (filterVisible && !filterActive && hideDistancePx > 0f && available.y > 0f) {
                    val consumedY = minOf(available.y, hideDistancePx)
                    hideDistancePx -= consumedY
                    return Offset(0f, consumedY)
                } else if (available.y < 0f) {
                    revealDistancePx = 0f
                }
                return Offset.Zero
            }
        }
    }
    return PullDownFilterState(
        visible = filterVisible,
        hideDistancePx = hideDistancePx,
        revealDistancePx = revealDistancePx,
        isUserDragging = isUserDragging,
        scrollConnection = scrollConnection,
    )
}

/** Shared virtualized, divided list treatment for Library entity pages. */
@Composable
fun <T> LibraryVirtualList(
    items: List<T>,
    isLoaded: Boolean = true,
    key: (T) -> Any,
    contentType: Any,
    listState: LazyListState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listHazeState: HazeState? = null,
    dividerTestTag: String? = null,
    headerTitle: String? = null,
    reportHeaderScroll: Boolean = headerTitle != null,
    filterKey: String? = null,
    filterActive: Boolean = false,
    hasAnyVisibleItems: Boolean = items.isNotEmpty(),
    filterContent: (@Composable (showPlaceholderAndLeadingSymbol: Boolean) -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    alphabeticalIndexKey: ((T) -> String)? = null,
    alphabeticalIndexItemsPerLazyItem: Int = 1,
    emptyContent: @Composable () -> Unit,
    customItemsContent: (LazyListScope.() -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val pullDownFilterState = rememberPullDownFilterState(
        listState = listState,
        filterKey = filterKey,
        filterActive = filterActive,
        enabled = filterContent != null,
    )
    val filterScrollConnection = pullDownFilterState.scrollConnection
    var headerTitleHeightPx by remember { mutableIntStateOf(0) }
    if (reportHeaderScroll) {
        ReportLazyListHeaderScroll(
            listState = listState,
            titleHeightPx = { headerTitleHeightPx },
            hasTitle = headerTitle != null,
        )
    }

    val colors = LocalTuneColors.current
    val alphabeticalIndexEntries = remember(items, alphabeticalIndexKey, headerTitle, filterContent, leadingContent, alphabeticalIndexItemsPerLazyItem) {
        alphabeticalIndexKey?.let { indexKey ->
            alphabeticalIndexEntries(
                values = items.map(indexKey),
                itemOffset = (if (headerTitle == null) 0 else 1) +
                    (if (filterContent == null) 0 else 1) +
                    (if (leadingContent == null) 0 else 1),
                itemsPerLazyItem = alphabeticalIndexItemsPerLazyItem,
            )
        }.orEmpty()
    }
    if (filterContent != null) {
        // Keep the filter in a stable lazy item while its query changes the
        // result set. Replacing the entire list when there are no matches
        // disposes BasicTextField and drops its focus.
        Box(modifier = modifier.fillMaxSize().nestedScroll(filterScrollConnection)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (listHazeState == null) Modifier
                        else Modifier.background(colors.background).hazeSource(listHazeState),
                    ),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = contentPadding,
                ) {
                if (headerTitle != null) {
                    item(key = "library-list-header-title", contentType = "library-list-header-title") {
                        TuneScrollablePageTitle(
                            title = headerTitle,
                            scrollOffsetPx = {
                                if (listState.firstVisibleItemIndex == 0) {
                                    listState.firstVisibleItemScrollOffset.toFloat()
                                } else {
                                    Float.MAX_VALUE
                                }
                            },
                            onHeightPxChanged = { headerTitleHeightPx = it },
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                        )
                    }
                }
                item(key = "library-list-text-filter", contentType = "library-list-text-filter") {
                    LibraryTextFilterSlot(
                        state = pullDownFilterState,
                        content = filterContent,
                    )
                }
                if (!hasAnyVisibleItems && isLoaded) {
                    item(key = "library-list-empty-state", contentType = "library-list-empty-state") {
                        Box(modifier = Modifier.fillMaxWidth().height(320.dp)) { emptyContent() }
                    }
                } else {
                    if (leadingContent != null) {
                        item(contentType = "library-list-leading-content") { leadingContent() }
                    }
                    if (customItemsContent != null) {
                        customItemsContent()
                    } else {
                        itemsIndexed(
                            items = items,
                            key = { _, item -> key(item) },
                            contentType = { _, _ -> contentType },
                        ) { index, item ->
                            itemContent(item)
                            if (index < items.lastIndex) {
                                LibraryListDivider(dividerTestTag, colors)
                            }
                        }
                    }
                }
            }
            }
            AlphabeticalIndex(
                entries = alphabeticalIndexEntries,
                listState = listState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        return
    }

    if (!hasAnyVisibleItems) {
        if (isLoaded) {
            if (headerTitle == null) {
                Box(modifier = modifier.fillMaxSize()) { emptyContent() }
            } else {
                LazyColumn(
                    modifier = modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = contentPadding,
                ) {
                    item(key = "library-list-header-title", contentType = "library-list-header-title") {
                        TuneScrollablePageTitle(
                            title = headerTitle,
                            scrollOffsetPx = {
                                if (listState.firstVisibleItemIndex == 0) {
                                    listState.firstVisibleItemScrollOffset.toFloat()
                                } else {
                                    Float.MAX_VALUE
                                }
                            },
                            onHeightPxChanged = { headerTitleHeightPx = it },
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                        )
                    }
                    item(key = "library-list-empty-state", contentType = "library-list-empty-state") {
                        Box(modifier = Modifier.fillMaxWidth().height(320.dp)) { emptyContent() }
                    }
                }
            }
        }
        return
    }

    Box(modifier = modifier.fillMaxSize().nestedScroll(filterScrollConnection)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (listHazeState == null) Modifier
                    else Modifier.background(colors.background).hazeSource(listHazeState),
                ),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = contentPadding,
            ) {
            if (headerTitle != null) {
                item(key = "library-list-header-title", contentType = "library-list-header-title") {
                    TuneScrollablePageTitle(
                        title = headerTitle,
                        scrollOffsetPx = {
                            if (listState.firstVisibleItemIndex == 0) {
                                listState.firstVisibleItemScrollOffset.toFloat()
                            } else {
                                Float.MAX_VALUE
                            }
                        },
                        onHeightPxChanged = { headerTitleHeightPx = it },
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                    )
                }
            }
            if (leadingContent != null) {
                item(contentType = "library-list-leading-content") { leadingContent() }
            }
            if (customItemsContent != null) {
                customItemsContent()
            } else {
                itemsIndexed(
                    items = items,
                    key = { _, item -> key(item) },
                    contentType = { _, _ -> contentType },
                ) { index, item ->
                    itemContent(item)
                    if (index < items.lastIndex) {
                        LibraryListDivider(dividerTestTag, colors)
                    }
                }
            }
        }
        }
        AlphabeticalIndex(
            entries = alphabeticalIndexEntries,
            listState = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun LibraryListDivider(
    testTag: String?,
    colors: com.exodidio.tune.ui.theme.TuneColors,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(1.dp)
            .background(colors.borderGlass)
            .then(if (testTag == null) Modifier else Modifier.testTag(testTag)),
    )
}

@Composable
internal fun LibraryTextFilterSlot(
    state: PullDownFilterState,
    content: @Composable (showPlaceholderAndLeadingSymbol: Boolean) -> Unit,
) {
    LibraryTextFilterSlot(
        visible = state.visible,
        dismissalProgressPx = state.hideDistancePx,
        previewHeightPx = state.revealDistancePx,
        isUserDragging = state.isUserDragging,
        content = content,
    )
}

@Composable
internal fun LibraryTextFilterSlot(
    visible: Boolean,
    dismissalProgressPx: Float = 0f,
    previewHeightPx: Float = 0f,
    isUserDragging: Boolean = false,
    content: @Composable (showPlaceholderAndLeadingSymbol: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val previewHeight = with(density) { previewHeightPx.coerceIn(0f, LibraryTextFilterHeight.toPx()).toDp() }
    val dismissalProgress = with(density) { dismissalProgressPx.coerceIn(0f, LibraryTextFilterHeight.toPx()).toDp() }
    val targetHeight = libraryTextFilterSlotTargetHeight(
        visible = visible,
        dismissalProgress = dismissalProgress,
        previewHeight = previewHeight,
    )
    val displayedHeight by animateDpAsState(
        targetValue = targetHeight,
        animationSpec = if (
            libraryTextFilterSlotUsesDragSnap(
                isUserDragging = isUserDragging,
                visible = visible,
                dismissalProgressPx = dismissalProgressPx,
                previewHeightPx = previewHeightPx,
            )
        ) snap() else tween(180),
        label = "library-text-filter-height",
    )
    val isFullyOpen = visible && dismissalProgressPx == 0f && displayedHeight == LibraryTextFilterHeight
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(displayedHeight)
            .clipToBounds(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            content(isFullyOpen)
        }
    }
}

private val LibraryTextFilterHeight = 62.dp

internal fun libraryTextFilterSlotTargetHeight(
    visible: Boolean,
    dismissalProgress: Dp,
    previewHeight: Dp,
): Dp = when {
    visible -> (LibraryTextFilterHeight - dismissalProgress).coerceAtLeast(0.dp)
    // A closed filter must occupy no space. Retaining a clipped tail of the
    // text field exposes its bottom edge as a stray divider.
    else -> previewHeight
}

internal fun libraryTextFilterSlotUsesDragSnap(
    isUserDragging: Boolean,
    visible: Boolean,
    dismissalProgressPx: Float,
    previewHeightPx: Float,
): Boolean = isUserDragging && (
    previewHeightPx > 0f || (visible && dismissalProgressPx > 0f)
)
