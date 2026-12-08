package com.exodidio.tune.ui.navigation

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.lyrics.LyricOffsetStore
import com.exodidio.tune.ui.components.LocalReduceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun FullScreenPlayerLyricsPanel(
    trackId: String,
    lyrics: String?,
    loading: Boolean = false,
    isPlaying: Boolean = true,
    translationVisible: Boolean = true,
    onTranslationToggle: () -> Unit = {},
    springStrength: Float = 170f,
    browseIdleReturnMs: Long = BrowseIdleReturnMs,
    /** 高频播放位置：只由歌词内部的行判定/时钟读取，面板本身不随 tick 重组。 */
    position: State<Long>,
    /** 进入时的位置快照（普通 Long，避免组合期读取 position 造成订阅）。 */
    initialPositionMs: Long = 0L,
    pendingSeekPositionMs: Long? = null,
    seekRequestId: Long = 0L,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    /** 底部被遮挡层盖住的高度（px，已乘淡出进度）；用于歌词容器的边缘模糊截止线。 */
    bottomInsetPx: Float = 0f,
    /** 底部播放条的固定高度（px，不含淡出进度），翻译按钮按这个高度固定在其上方。 */
    controlsInsetPx: Float = 0f,
    /** 全屏（控件隐藏）时不显示翻译按钮。 */
    translationButtonVisible: Boolean = true,
    /** 点翻译按钮时重置全屏计时（与其它 UI 区域一致）。 */
    onInteraction: () -> Unit = {},
    /** 点歌词视图空白处：唤出底部控件。 */
    onShowControls: () -> Unit = {},
    /** 向下滑动歌词：进入全屏（隐藏底部控件）。 */
    onHideControls: () -> Unit = {},
    /** 点歌词文字：只跳转并重新计时，不唤出控件。 */
    onSeekInteraction: () -> Unit = {},
    /** 歌词字号档位：0 小、1 标准、2 大。 */
    fontLevel: Int = 1,
    /** 歌词重力彩蛋：唱完的词条掉到底部堆叠，摇晃散开。 */
    lyricsGravityEnabled: Boolean = false,
) {
    val fontScale = lyricFontScale(fontLevel)
    val parsedDocument = remember(lyrics) { parsePlayerLyricsDocument(lyrics) }
    // 开唱前插入一行“三连点歌词”：开唱前的时间三等分，三个点按普通词依次扫亮/上抬。
    val parsedLines = remember(parsedDocument) {
        val first = parsedDocument.firstVocalStartMs
        if (first != null && first >= 1_500L && parsedDocument.lines.isNotEmpty()) {
            val firstSeconds = first / 1_000f
            // 开唱前的制作人员名单不进歌词列表，避免抢走倒计时行的当前行位置。
            val visibleLines = parsedDocument.lines.filter { line ->
                val timestamp = line.timestampSeconds
                timestamp == null || timestamp >= firstSeconds || LyricCreditPattern.find(line.primary) == null
            }
            listOf(buildCountdownLine(first)) + visibleLines
        } else {
            parsedDocument.lines
        }
    }
    val syncedLines = remember(parsedLines) { parsedLines.filter { it.timestampSeconds != null } }
    val hasTranslation = remember(parsedLines) { parsedLines.any { it.secondary != null } }
    val lyricOffsets by LyricOffsetStore.offsets.collectAsStateWithLifecycle()
    val lyricOffsetMs = lyricOffsets[trackId] ?: 0L
    val effectivePendingSeekMs = pendingSeekPositionMs?.let { (it - lyricOffsetMs).coerceAtLeast(0L) }
    // 播放中投最高刷新率（ARR 默认会把无触摸的自动滚动压到 60Hz）；暂停时不需要逐帧扫亮，降到 60。
    val view = LocalView.current
    val maxRefreshRate = remember(view) { view.display?.supportedModes?.maxByOrNull { it.refreshRate }?.refreshRate ?: 120f }
    val targetFrameRate = if (isPlaying) maxRefreshRate else 60f
    Box(
        modifier = modifier
            .clipToBounds()
            .preferredFrameRate(targetFrameRate)
            .pointerInput(Unit) {
                // 只有没被歌词文字消费的点击才会到这里：行间、短句右侧、上下留白。
                detectTapGestures { onShowControls() }
            },
    ) {
        when {
            loading -> LyricsLoadingState(
                Modifier.fillMaxSize().padding(horizontal = LyricsContentHorizontalInset),
            )
            lyrics.isNullOrBlank() -> LyricsEmptyState(
                Modifier.fillMaxSize().padding(horizontal = LyricsContentHorizontalInset),
            )
            syncedLines.isNotEmpty() -> SyncedLyricsList(
                trackId = trackId,
                lines = syncedLines,
                position = position,
                initialPositionMs = initialPositionMs,
                lyricOffsetMs = lyricOffsetMs,
                pendingSeekPositionMs = effectivePendingSeekMs,
                seekRequestId = seekRequestId,
                onSeek = { lineMs -> onSeek((lineMs + lyricOffsetMs).coerceAtLeast(0L)) },
                modifier = Modifier.fillMaxSize(),
                translationVisible = translationVisible,
                isPlaying = isPlaying,
                springStrength = springStrength,
                browseIdleReturnMs = browseIdleReturnMs,
                fullscreen = fullscreen,
                bottomInsetPx = bottomInsetPx,
                onShowControls = onShowControls,
                onHideControls = onHideControls,
                onSeekInteraction = onSeekInteraction,
                fontScale = fontScale,
                lyricsGravityEnabled = lyricsGravityEnabled,
            )
            else -> PlainLyricsList(
                lines = parsedLines,
                modifier = Modifier.fillMaxSize(),
                translationVisible = translationVisible,
                bottomInsetPx = bottomInsetPx,
                fullscreen = fullscreen,
                fontScale = fontScale,
                onShowControls = onShowControls,
                onHideControls = onHideControls,
            )
        }
        val controlsInsetDp = with(LocalDensity.current) { controlsInsetPx.toDp() }
        val buttonExtraBottomDp = with(LocalDensity.current) { 25f.toDp() }
        AnimatedVisibility(
            visible = !loading && !lyrics.isNullOrBlank() && hasTranslation && translationButtonVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = LyricsContentHorizontalInset,
                    bottom = controlsInsetDp + 12.dp + buttonExtraBottomDp,
                ),
        ) {
            TranslationToggle(
                enabled = translationVisible,
                onClick = {
                    onInteraction()
                    onTranslationToggle()
                },
            )
        }
    }
}

@Composable
private fun SyncedLyricsList(
    trackId: String,
    lines: List<PlayerLyricLine>,
    position: State<Long>,
    initialPositionMs: Long,
    lyricOffsetMs: Long,
    pendingSeekPositionMs: Long?,
    seekRequestId: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    translationVisible: Boolean,
    isPlaying: Boolean = true,
    springStrength: Float = 170f,
    browseIdleReturnMs: Long = BrowseIdleReturnMs,
    fullscreen: Boolean = false,
    bottomInsetPx: Float = 0f,
    fontScale: Float = 1f,
    onShowControls: () -> Unit = {},
    onHideControls: () -> Unit = {},
    onSeekInteraction: () -> Unit = {},
    lyricsGravityEnabled: Boolean = false,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var isUserDragging by remember { mutableStateOf(false) }
    // 松手后的惯性滚动任务：再次按下必须先取消，否则衰减动画会和拖动抢写 browseScroll。
    val flingJobState = remember { mutableStateOf<Job?>(null) }
    // 屏幕空间锚点：稳定态由锚点行 Y 决定；换行时用逐行解析弹簧做“后一行追前一行”。
    var anchorIndex by remember(lines) { mutableIntStateOf(0) }
    var anchorScreenY by remember(lines) { mutableFloatStateOf(0f) }
    var browseScroll by remember { mutableFloatStateOf(0f) }
    var scrollMode by remember(lines) { mutableStateOf(LyricsScrollMode.Follow) }
    var followRunId by remember(lines) { mutableIntStateOf(0) }
    var followCompletedRun by remember(lines) { mutableIntStateOf(0) }
    var transitioning by remember(lines) { mutableStateOf(false) }
    var transitionIndex by remember(lines) { mutableIntStateOf(0) }
    var transitionElapsedMs by remember(lines) { mutableFloatStateOf(0f) }
    var transitionStiffness by remember(lines) { mutableFloatStateOf(LyricFollowStiffness) }
    // 过渡以屏幕 Y 为状态：行高变化时目标按实时前缀高度重算，切换翻译不会跳。
    var transitionLaunchScreenY by remember(lines) { mutableStateOf<FloatArray?>(null) }
    // 布局期回填的实测行高与屏幕 Y；只在主线程布局/事件中读写，不参与重组。
    val measuredHeights = remember(lines) { IntArray(lines.size) }
    val placedScreenYs = remember(lines) { FloatArray(lines.size) }
    val edgeRangePx = with(density) { 60.dp.toPx() }
    val maskPaints = remember { VerticalMaskPaints() }
    val rowBottomPaddingPx = with(density) { 10.dp.roundToPx() }
    var hasPositionedInitialLine by remember(lines) { mutableStateOf(false) }
    var previousActiveIndex by remember(lines) { mutableStateOf<Int?>(null) }
    var isBrowsing by remember(lines) { mutableStateOf(false) }
    var selectedLineIndex by remember(lines) { mutableStateOf<Int?>(null) }
    var activeIndexWhenLineSelected by remember(lines) { mutableStateOf<Int?>(null) }
    var selectedLineAnimationComplete by remember(lines) { mutableStateOf(false) }
    var isFollowingSelectedLine by remember(lines) { mutableStateOf(false) }
    var foregroundReturnNonce by remember(lines) { mutableLongStateOf(0L) }
    var consumedForegroundReturnNonce by remember(lines) { mutableLongStateOf(0L) }
    var foregroundReturnSnapUntilMs by remember(lines) { mutableLongStateOf(0L) }
    var forceFollowReturn by remember(lines) { mutableStateOf(false) }
    fun displayedPositionNow(): Long = displayedLyricsPositionMs(
        (position.value - lyricOffsetMs).coerceAtLeast(0L),
        pendingSeekPositionMs,
    )
    fun activeIndexAt(positionMs: Long): Int =
        lines.indexOfLast { (it.timestampSeconds ?: Float.MAX_VALUE) <= positionMs / 1_000f }
    // 首帧用进入时的位置快照，避免组合期读取 position 造成每 tick 订阅。
    val displayedInitialMs = displayedLyricsPositionMs(
        (initialPositionMs - lyricOffsetMs).coerceAtLeast(0L),
        pendingSeekPositionMs,
    )
    var previousPositionMs by remember(trackId) { mutableLongStateOf(displayedInitialMs) }
    var browseIdleVersion by remember(lines) { mutableLongStateOf(0L) }
    // 位置每 200ms 才变一次，这里只在"跨行"时更新索引，避免整张歌词列表随 tick 重组。
    val activeIndexState = remember(lines, trackId) {
        mutableIntStateOf(activeIndexAt(displayedInitialMs))
    }
    LaunchedEffect(lines, trackId) {
        snapshotFlow { activeIndexAt(displayedPositionNow()) }
            .distinctUntilChanged()
            .collect { activeIndexState.intValue = it }
    }
    val activeIndex = activeIndexState.intValue
    val lyricClock = rememberLyricClock(
        positionProvider = ::displayedPositionNow,
        initialPositionMs = displayedInitialMs,
        isPlaying = isPlaying,
        trackKey = trackId,
    )
    val latestActiveIndex by rememberUpdatedState(activeIndex)
    // 译文进度只驱动行高与透明度；锚点动画独立运行，不被切换打断。
    val translationProgress = remember { Animatable(if (translationVisible) 1f else 0f) }
    val reduceMotion = LocalReduceMotion.current
    val primaryBaseStyle = if (fullscreen) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall
    val primaryStyle = remember(primaryBaseStyle, fontScale) { primaryBaseStyle.scaledBy(fontScale) }
    val countdownPrimaryStyle = remember(primaryBaseStyle, fontScale) {
        primaryBaseStyle
            .copy(
                fontSize = primaryBaseStyle.fontSize * KaraokeDotScale,
                lineHeight = primaryBaseStyle.lineHeight * KaraokeDotScale,
            )
            .scaledBy(fontScale)
    }
    val secondaryBaseStyle = MaterialTheme.typography.bodyLarge
    val secondaryStyle = remember(secondaryBaseStyle, fontScale) { secondaryBaseStyle.scaledBy(fontScale) }
    val textMeasurer = rememberTextMeasurer()
    val gravityBridge = rememberLyricsGravityBridgeState(
        trackId = trackId,
        lines = lines,
        lyricsGravityEnabled = lyricsGravityEnabled,
    )
    val rowTextWidthPx = with(density) {
        (viewportWidthPx - LyricsContentHorizontalInset.roundToPx() * 2).coerceAtLeast(0)
    }
    val translationLineHeightsPx = remember(lines, secondaryStyle, rowTextWidthPx) {
        IntArray(lines.size) { index ->
            val text = lines[index].secondary ?: return@IntArray 0
            if (rowTextWidthPx <= 0 || text.isBlank()) 0
            else textMeasurer.measure(
                AnnotatedString(text),
                style = secondaryStyle,
                constraints = Constraints(maxWidth = rowTextWidthPx),
            ).size.height
        }
    }

    /** 当前行顶部的目标屏幕位置：上一行最后一行文字贴在视口顶部；三连点行按点字号计算。 */
    fun focusScreenY(index: Int): Float {
        val previous = lines.getOrNull((index - 1).coerceAtLeast(0))
        val style = if (previous?.isCountdown == true) countdownPrimaryStyle else primaryStyle
        return with(density) { style.lineHeight.toPx() } + rowBottomPaddingPx
    }

    // 顶部留出“正常焦点高度”的空区：第一行/三连点行也能停在播放位，而不是被钳在顶部。
    val topInsetPx = focusScreenY(0).roundToInt()

    fun prefixTop(index: Int): Float {
        var sum = topInsetPx
        val end = index.coerceIn(0, measuredHeights.size)
        for (i in 0 until end) sum += measuredHeights[i]
        return sum.toFloat()
    }

    fun bottomSpacerPx(): Int = (viewportHeightPx - rowBottomPaddingPx).coerceAtLeast(0)

    fun maxScrollPx(): Float {
        val contentHeight = measuredHeights.sum() + topInsetPx + bottomSpacerPx()
        return (contentHeight - viewportHeightPx).coerceAtLeast(0).toFloat()
    }

    fun clampScroll(value: Float): Float = value.coerceIn(0f, maxScrollPx())

    fun followTargetScroll(index: Int): Float = clampedFollowTargetScroll(
        targetTopPx = prefixTop(index),
        focusScreenYPx = focusScreenY(index),
        maxScrollPx = maxScrollPx(),
    )

    fun currentScroll(): Float = when (scrollMode) {
        LyricsScrollMode.Browse -> clampScroll(browseScroll)
        LyricsScrollMode.Follow -> clampScroll(prefixTop(anchorIndex) - anchorScreenY)
    }

    /** 过渡终点的屏幕 Y：按实际可滚动范围钳位，防止最后一帧与 clampScroll 差出瞬变。 */
    fun finalScreenY(index: Int): Float = clampedFollowFinalScreenY(
        rowTopPx = prefixTop(index),
        targetTopPx = prefixTop(transitionIndex),
        focusScreenYPx = focusScreenY(transitionIndex),
        maxScrollPx = maxScrollPx(),
    )

    /** 某一行当前的屏幕 Y：过渡中按逐行弹簧进度插值到实时目标。 */
    fun rowScreenYAt(index: Int): Float {
        if (!transitioning) return prefixTop(index) - currentScroll()
        val launch = transitionLaunchScreenY ?: return prefixTop(index) - currentScroll()
        val start = launch.getOrElse(index) { prefixTop(index) - currentScroll() }
        val distance = (index - transitionIndex).coerceAtLeast(0)
        val progress = springStepResponse(chaseStiffness(transitionStiffness, distance), transitionElapsedMs / 1_000f)
        return start + (finalScreenY(index) - start) * progress
    }

    /** 屏幕 Y 落在哪一行：拖动起手时用这一行当锚点，抓取时画面不跳。 */
    fun rowIndexAtScreenY(y: Float): Int {
        for (index in lines.indices) {
            val top = rowScreenYAt(index)
            if (y < top + measuredHeights.getOrElse(index) { 0 }) return index
        }
        return lines.lastIndex.coerceAtLeast(0)
    }

    fun finishTransition() {
        if (!transitioning) return
        transitioning = false
        val settledIndex = transitionIndex
        val targetScroll = followTargetScroll(settledIndex)
        transitionLaunchScreenY = null
        anchorIndex = settledIndex
        anchorScreenY = prefixTop(settledIndex) - targetScroll
        followCompletedRun = followRunId
    }

    suspend fun awaitMeasuredHeights() {
        while (measuredHeights.all { it == 0 }) withFrameNanos { }
    }

    /**
     * 换行跟随：逐行按“与当前行的距离”取不同刚度，后一行追前一行；
     * 所有行同一时间轴、同一目标，末端精确对齐。返回本次动画的 runId。
     */
    fun startFollow(index: Int, stiffness: Float = Float.NaN, snap: Boolean = false): Int {
        val effectiveStiffness = if (stiffness.isNaN()) springStrength else stiffness
        val clampedIndex = index.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val targetScroll = followTargetScroll(clampedIndex)
        val targetAnchorY = prefixTop(clampedIndex) - targetScroll
        if (snap) {
            scrollMode = LyricsScrollMode.Follow
            transitioning = false
            transitionLaunchScreenY = null
            anchorIndex = clampedIndex
            anchorScreenY = targetAnchorY
            followCompletedRun = followRunId
            followRunId += 1
            followCompletedRun = followRunId
            return followRunId
        }
        if (!transitioning && scrollMode == LyricsScrollMode.Follow && clampedIndex == anchorIndex &&
            abs(anchorScreenY - targetAnchorY) < 0.5f
        ) {
            return followRunId
        }
        // 先按当前状态（可能是浏览模式）快照每行屏幕位置，再切到 Follow 启动过渡，
        // 否则快照会按旧锚点计算，回来后表现为瞬移。
        val launches = FloatArray(lines.size) { i -> rowScreenYAt(i) }
        scrollMode = LyricsScrollMode.Follow
        transitionLaunchScreenY = launches
        transitionIndex = clampedIndex
        transitionElapsedMs = 0f
        transitionStiffness = effectiveStiffness
        transitioning = true
        followCompletedRun = followRunId
        followRunId += 1
        return followRunId
    }

    // 过渡时钟：每帧推进，按可见行实际残余误差收尾，避免固定时间截断导致尾帧瞬移。
    LaunchedEffect(followRunId) {
        if (followRunId == 0 || !transitioning) {
            followCompletedRun = followRunId
            return@LaunchedEffect
        }
        val startedAt = withFrameNanos { it }
        while (transitioning && scrollMode == LyricsScrollMode.Follow) {
            val frame = withFrameNanos { it }
            transitionElapsedMs = ((frame - startedAt) / 1_000_000L).toFloat()
            val sec = transitionElapsedMs / 1_000f
            val anchorProgress = springStepResponse(chaseStiffness(transitionStiffness, 0), sec)
            val launch = transitionLaunchScreenY
            var maxVisibleResidual = 0f
            if (launch != null && viewportHeightPx > 0) {
                val topLimit = -200f
                val bottomLimit = viewportHeightPx + 200f
                for (i in lines.indices) {
                    val finalY = finalScreenY(i)
                    val startY = launch.getOrElse(i) { finalY }
                    if ((startY >= topLimit && startY <= bottomLimit) ||
                        (finalY >= topLimit && finalY <= bottomLimit) ||
                        i == transitionIndex
                    ) {
                        val distance = (i - transitionIndex).coerceAtLeast(0)
                        val progress = springStepResponse(chaseStiffness(transitionStiffness, distance), sec)
                        val residual = abs(finalY - startY) * (1f - progress).coerceAtLeast(0f)
                        if (residual > maxVisibleResidual) maxVisibleResidual = residual
                    }
                }
            }
            if (isLyricsFollowAnimationSettled(
                    elapsedMs = transitionElapsedMs,
                    anchorProgress = anchorProgress,
                    maxVisibleResidualPx = maxVisibleResidual,
                )
            ) {
                break
            }
        }
        if (transitioning) finishTransition() else followCompletedRun = followRunId
    }

    suspend fun awaitFollowSettled(runId: Int) {
        if (followCompletedRun >= runId) return
        snapshotFlow { followCompletedRun }.first { it >= runId }
    }

    fun isRowVisible(index: Int): Boolean {
        if (index !in measuredHeights.indices) return false
        val top = prefixTop(index) - currentScroll()
        return top + measuredHeights[index] > 0f && top < viewportHeightPx
    }
    var wasBackgrounded by remember(lifecycleOwner) { mutableStateOf(false) }
    var pausedAtMs by remember(lifecycleOwner) { mutableLongStateOf(0L) }
    DisposableEffect(lifecycleOwner, lines) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    wasBackgrounded = true
                }
                Lifecycle.Event.ON_PAUSE -> {
                    pausedAtMs = SystemClock.elapsedRealtime()
                }
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    val now = SystemClock.elapsedRealtime()
                    val longPause = pausedAtMs > 0L && now - pausedAtMs > 500L
                    if (wasBackgrounded || (event == Lifecycle.Event.ON_RESUME && longPause)) {
                        wasBackgrounded = false
                        pausedAtMs = 0L
                        isBrowsing = false
                        selectedLineIndex = null
                        activeIndexWhenLineSelected = null
                        selectedLineAnimationComplete = false
                        isFollowingSelectedLine = false
                        forceFollowReturn = false
                        foregroundReturnNonce += 1L
                        foregroundReturnSnapUntilMs = now + 450L
                    } else if (event == Lifecycle.Event.ON_RESUME) {
                        pausedAtMs = 0L
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    suspend fun resetToStart() {
        isBrowsing = false
        selectedLineIndex = null
        activeIndexWhenLineSelected = null
        selectedLineAnimationComplete = false
        forceFollowReturn = false
        foregroundReturnSnapUntilMs = 0L
        hasPositionedInitialLine = false
        previousActiveIndex = null
        browseScroll = 0f
        followRunId += 1
        followCompletedRun = followRunId
        transitioning = false
        transitionLaunchScreenY = null
        scrollMode = LyricsScrollMode.Follow
        anchorIndex = 0
        anchorScreenY = prefixTop(0) - followTargetScroll(0)
        gravityBridge.reset(latestActiveIndex)
    }
    LaunchedEffect(trackId) {
        resetToStart()
    }
    LaunchedEffect(trackId) {
        snapshotFlow { displayedPositionNow() }.collect { positionMs ->
            if (shouldResetLyricsForReplay(previousPositionMs, positionMs)) resetToStart()
            previousPositionMs = positionMs
        }
    }
    LaunchedEffect(isUserDragging, isFollowingSelectedLine) {
        if (shouldEnterLyricsBrowseMode(isUserDragging, isFollowingSelectedLine)) isBrowsing = true
    }

    suspend fun animateToActiveLine(
        activeLineIndex: Int,
        stiffness: Float = Float.NaN,
    ) {
        if (activeLineIndex < 0) return
        awaitMeasuredHeights()
        val runId = startFollow(activeLineIndex, stiffness)
        awaitFollowSettled(runId)
    }

    /** 松手后的惯性滚动；浏览态由滚动模式接管。 */
    suspend fun flingOffset(velocityY: Float) {
        if (abs(velocityY) < 80f) return
        val anim = Animatable(0f)
        var applied = 0f
        finishTransition()
        browseScroll = currentScroll()
        scrollMode = LyricsScrollMode.Browse
        followCompletedRun = followRunId
        coroutineScope {
            val motion = launch {
                anim.animateDecay(
                    initialVelocity = -velocityY,
                    animationSpec = exponentialDecay(frictionMultiplier = 3.2f),
                )
            }
            val follower = launch {
                snapshotFlow { anim.value }.collect { value ->
                    val step = value - applied
                    applied = value
                    val before = browseScroll
                    browseScroll = clampScroll(before + step)
                    if (browseScroll != before + step) motion.cancel()
                }
            }
            motion.join()
            follower.cancel()
        }
    }

    LaunchedEffect(seekRequestId) {
        if (seekRequestId > 0L && activeIndex >= 0) {
            isBrowsing = false
            selectedLineIndex = null
            forceFollowReturn = false
            consumedForegroundReturnNonce = foregroundReturnNonce
            foregroundReturnSnapUntilMs = 0L
            if (lyricsGravityEnabled) {
                gravityBridge.reset(latestActiveIndex)
            }
            animateToActiveLine(activeIndex, LyricSeekStiffness)
            hasPositionedInitialLine = true
            previousActiveIndex = activeIndex
        }
    }

    // 译文开关只改行高与透明度：锚点动画继续跑，当前行轨迹不受影响。
    LaunchedEffect(translationVisible) {
        val target = if (translationVisible) 1f else 0f
        val from = translationProgress.value
        if (from == target) return@LaunchedEffect
        if (isBrowsing) {
            isBrowsing = false
            forceFollowReturn = true
        }
        if (reduceMotion) {
            translationProgress.snapTo(target)
            return@LaunchedEffect
        }
        translationProgress.animateTo(target, tween(durationMillis = 240, easing = FastOutSlowInEasing))
    }

    LaunchedEffect(browseIdleVersion, isBrowsing, isUserDragging, browseIdleReturnMs) {
        if (!isBrowsing || isUserDragging) return@LaunchedEffect
        delay(browseIdleReturnMs.coerceAtLeast(500L))
        if (!isBrowsing || isUserDragging) return@LaunchedEffect
        isBrowsing = false
        forceFollowReturn = true
    }

    LaunchedEffect(selectedLineIndex) {
        val selectedIndex = selectedLineIndex ?: return@LaunchedEffect
        isFollowingSelectedLine = true
        try {
            animateToActiveLine(selectedIndex)
            hasPositionedInitialLine = true
            previousActiveIndex = selectedIndex
            selectedLineAnimationComplete = true
            if (selectedIndex == activeIndexWhenLineSelected) selectedLineIndex = null
        } finally {
            isFollowingSelectedLine = false
        }
    }
    LaunchedEffect(activeIndex, selectedLineIndex, activeIndexWhenLineSelected, selectedLineAnimationComplete) {
        if (shouldResumeLyricsAutoScroll(selectedLineIndex, activeIndex, activeIndexWhenLineSelected, selectedLineAnimationComplete)) {
            selectedLineIndex = null
        }
    }
    LaunchedEffect(
        lines,
        activeIndex,
        isBrowsing,
        selectedLineIndex,
        isFollowingSelectedLine,
        foregroundReturnNonce,
        forceFollowReturn,
    ) {
        if (activeIndex < 0 || isBrowsing || selectedLineIndex != null || isFollowingSelectedLine) return@LaunchedEffect
        awaitMeasuredHeights()
        val nowMs = SystemClock.elapsedRealtime()
        val hasPendingReturn = foregroundReturnNonce > consumedForegroundReturnNonce
        val snapForForeground = shouldSnapLyricsForForegroundReturn(
            hasPendingReturn = hasPendingReturn,
            nowElapsedMs = nowMs,
            snapWindowUntilMs = foregroundReturnSnapUntilMs,
        )
        if (!hasPositionedInitialLine || snapForForeground) {
            startFollow(activeIndex, snap = true)
            hasPositionedInitialLine = true
            consumedForegroundReturnNonce = foregroundReturnNonce
            forceFollowReturn = false
        } else {
            val previousActiveLineInViewport = previousActiveIndex?.let(::isRowVisible) ?: false
            if (forceFollowReturn || shouldFollowLyricsActiveLine(previousActiveLineInViewport, returnedToForeground = false)) {
                forceFollowReturn = false
                animateToActiveLine(activeIndex)
            }
        }
        previousActiveIndex = activeIndex
    }
    LaunchedEffect(lines, fontScale) {
        withFrameNanos { }
        withFrameNanos { }
        if (hasPositionedInitialLine && !isBrowsing && selectedLineIndex == null && activeIndex >= 0 &&
            isRowVisible(activeIndex)
        ) startFollow(activeIndex, snap = true)
    }
    LyricsGravityBridgeEffects(
        state = gravityBridge,
        lines = lines,
        activeIndex = activeIndex,
        lyricsGravityEnabled = lyricsGravityEnabled,
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
        bottomInsetPx = bottomInsetPx,
        placedScreenYs = placedScreenYs,
        focusScreenY = ::focusScreenY,
    )
    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged {
                viewportHeightPx = it.height
                viewportWidthPx = it.width
            }
            .pointerInput(lines) {
                val velocityTracker = VelocityTracker()
                val directionGate = density.lyricsDirectionGate()
                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        isUserDragging = true
                        isBrowsing = true
                        browseIdleVersion += 1
                        flingJobState.value?.cancel()
                        val grabRow = rowIndexAtScreenY(startOffset.y)
                        browseScroll = clampScroll(prefixTop(grabRow) - rowScreenYAt(grabRow))
                        finishTransition()
                        scrollMode = LyricsScrollMode.Browse
                        followCompletedRun = followRunId
                        directionGate.reset()
                        velocityTracker.resetTracking()
                    },
                    onDragEnd = {
                        isUserDragging = false
                        val velocity = velocityTracker.calculateVelocity().y
                        flingJobState.value = scope.launch { flingOffset(velocity) }
                    },
                    onDragCancel = { isUserDragging = false },
                ) { change, dragAmount ->
                    change.consume()
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    when (directionGate.onDrag(change.position.y, dragAmount, change.uptimeMillis)) {
                        1 -> onShowControls()
                        -1 -> onHideControls()
                    }
                    browseScroll = clampScroll(browseScroll - dragAmount)
                }
            },
        contentAlignment = Alignment.TopStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val cutoff = (size.height - bottomInsetPx).coerceIn(0f, size.height)
                    drawLyricsEdgeFade(
                        bottomCutoff = cutoff,
                        edgeRange = edgeRangePx,
                        edgeFadeStops = LyricsEdgeFadeStops,
                        maskPaints = maskPaints,
                    ) {
                        clipRect(top = 0f, bottom = cutoff) { this@drawWithContent.drawContent() }
                    }
                },
        ) {
            Layout(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("synced_lyrics_list"),
                content = {
                    lines.forEachIndexed { index, line ->
                        // 距离 >= LyricTrailMaxRows 的远端行共享相同透明度与弹簧，钳位后换行不再触发全列表重组。
                        val clampedDistance = if (activeIndex >= 0) {
                            minOf(abs(index - activeIndex), LyricTrailMaxRows)
                        } else {
                            Int.MAX_VALUE
                        }
                        SyncedLyricRow(
                            line = line,
                            fullscreen = fullscreen,
                            translationProgress = { translationProgress.value },
                            translationHeightPx = translationLineHeightsPx.getOrElse(index) { 0 },
                            words = line.words,
                            clock = lyricClock,
                            textWidthPx = rowTextWidthPx,
                            distance = clampedDistance,
                            fontScale = fontScale,
                            hiddenAsFallen = lyricsGravityEnabled && activeIndex >= 0 && index < activeIndex,
                            onClick = {
                                if (!line.isCountdown && isLyricRowClickableWithinViewport(
                                        rowTopY = placedScreenYs.getOrElse(index) { 0f },
                                        rowHeightPx = measuredHeights.getOrElse(index) { 0 },
                                        viewportHeightPx = viewportHeightPx,
                                        bottomInsetPx = bottomInsetPx,
                                    )
                                ) {
                                    isBrowsing = false
                                    activeIndexWhenLineSelected = activeIndex
                                    selectedLineAnimationComplete = false
                                    isFollowingSelectedLine = true
                                    selectedLineIndex = index
                                    onSeekInteraction()
                                    onSeek(line.startMs() ?: ((line.timestampSeconds ?: 0f) * 1_000).toLong())
                                }
                            },
                        )
                    }
                },
            ) { measurables, constraints ->
                val insetPx = LyricsContentHorizontalInset.roundToPx()
                val childWidth = (constraints.maxWidth - insetPx * 2).coerceAtLeast(0)
                val heights = IntArray(measurables.size)
                val placeables = measurables.mapIndexed { index, measurable ->
                    measurable.measure(
                        Constraints(maxWidth = childWidth, minHeight = 0, maxHeight = Constraints.Infinity),
                    ).also { heights[index] = it.height }
                }
                heights.copyInto(measuredHeights, 0, 0, minOf(heights.size, measuredHeights.size))
                val bottomSpacer = (constraints.maxHeight - rowBottomPaddingPx).coerceAtLeast(0)
                val maxScroll = (heights.sum() + topInsetPx + bottomSpacer - constraints.maxHeight)
                    .coerceAtLeast(0).toFloat()
                val baseScroll = when (scrollMode) {
                    LyricsScrollMode.Browse -> browseScroll
                    LyricsScrollMode.Follow -> prefixTop(anchorIndex) - anchorScreenY
                }.coerceIn(0f, maxScroll)
                val launchScreenY = transitionLaunchScreenY
                val chaseElapsedSec = transitionElapsedMs / 1_000f
                layout(constraints.maxWidth, constraints.maxHeight) {
                    var top = 0
                    val visibleTop = -200f
                    val visibleBottom = constraints.maxHeight + 200f
                    placeables.forEachIndexed { index, placeable ->
                        val screenY = if (transitioning && launchScreenY != null) {
                            val start = launchScreenY.getOrElse(index) { topInsetPx + top - baseScroll }
                            val distance = (index - transitionIndex).coerceAtLeast(0)
                            val progress = springStepResponse(
                                chaseStiffness(transitionStiffness, distance),
                                chaseElapsedSec,
                            )
                            start + (finalScreenY(index) - start) * progress
                        } else {
                            topInsetPx + top - baseScroll
                        }
                        if (index in placedScreenYs.indices) placedScreenYs[index] = screenY
                        if (screenY + heights[index] >= visibleTop && screenY <= visibleBottom) {
                            val x = insetPx + if (lines[index].alignEnd) (childWidth - placeable.width) else 0
                            placeable.place(x, screenY.roundToInt())
                        }
                        top += heights[index]
                    }
                }
            }
        }
        if (lyricsGravityEnabled) {
            LyricsGravityCanvasOverlay(state = gravityBridge)
        }
    }
}
