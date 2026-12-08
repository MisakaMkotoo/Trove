package com.exodidio.tune.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.exodidio.tune.R
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.kyant.shapes.Capsule
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

internal const val HeaderActionVisualSizeDp = 40f
internal const val HeaderActionCapsuleGapDp = 4f
internal const val HeaderActionTouchPaddingDp = 4f
internal const val HeaderActionTouchHeightDp = 48f
internal const val HeaderActionTopPaddingDp = 12f
internal const val HeaderActionEndPaddingDp = 24f
private val HeaderActionBlurMaxDp = 7.dp

internal fun headerCapsuleVisualWidthDp(actionCount: Int): Float =
    if (actionCount <= 0) {
        0f
    } else {
        (actionCount * HeaderActionVisualSizeDp) + ((actionCount - 1) * HeaderActionCapsuleGapDp)
    }

internal fun shouldTriggerHeaderShellPulse(
    wasEmpty: Boolean,
    previousCount: Int,
    nextCount: Int,
    previousSignature: String,
    nextSignature: String,
): Boolean =
    !wasEmpty &&
        previousCount > 0 &&
        nextCount > 0 &&
        previousSignature != nextSignature

internal fun headerClusterReservedWidthDp(
    capsuleActionCount: Int,
    hasPrimaryAction: Boolean,
): Float {
    val capsuleSlotWidth = if (capsuleActionCount > 0) {
        headerCapsuleVisualWidthDp(capsuleActionCount) + HeaderActionTouchPaddingDp * 2f
    } else {
        0f
    }
    val primarySlotWidth = if (hasPrimaryAction) {
        HeaderActionVisualSizeDp + HeaderActionTouchPaddingDp * 2f
    } else {
        0f
    }
    return capsuleSlotWidth + primarySlotWidth
}

internal fun headerClusterReservedWidthDp(spec: TuneTopBarActionsSpec): Float {
    val groups = resolveTopBarActionGroups(spec)
    val leadingWidth = if (groups.leading.isNotEmpty()) {
        headerCapsuleVisualWidthDp(groups.leading.size) + HeaderActionTouchPaddingDp * 2f
    } else {
        0f
    }
    val trailingWidth = if (groups.trailing.isNotEmpty()) {
        headerCapsuleVisualWidthDp(groups.trailing.size) + HeaderActionTouchPaddingDp * 2f
    } else {
        0f
    }
    return leadingWidth + trailingWidth
}

internal fun headerCapsuleUsesCircleShape(
    actionCount: Int,
    currentVisualWidthDp: Float,
): Boolean = actionCount <= 1 && currentVisualWidthDp <= HeaderActionVisualSizeDp + 0.5f

internal fun headerCapsuleTouchSlotWidthDp(
    index: Int,
    count: Int,
    fullSlotWidthDp: Float,
): Float = when {
    count <= 1 -> fullSlotWidthDp
    index == 0 || index == count - 1 ->
        HeaderActionTouchPaddingDp + HeaderActionVisualSizeDp + HeaderActionCapsuleGapDp / 2f
    else -> HeaderActionVisualSizeDp + HeaderActionCapsuleGapDp
}

data class TuneHeaderActionItem(
    val id: String,
    val symbol: String,
    val label: String,
    val tint: Color? = null,
    val filled: Boolean = false,
    val menu: TuneHeaderPrimaryMenuSpec? = null,
    val onClick: () -> Unit,
)

data class TuneHeaderPrimaryMenuSpec(
    val key: String,
    val width: Dp,
    val offset: DpOffset = DpOffset.Zero,
    val shape: Shape,
    val cornerRadius: Dp = 28.dp,
    val content: @Composable (dismiss: () -> Unit) -> Unit,
)

data class TuneTopBarActionsSpec(
    val capsuleActions: List<TuneHeaderActionItem> = emptyList(),
    val primaryAction: TuneHeaderActionItem? = null,
    val primaryMenu: TuneHeaderPrimaryMenuSpec? = null,
)

internal data class ResolvedTopBarGroups(
    val leading: List<TuneHeaderActionItem> = emptyList(),
    val trailing: List<TuneHeaderActionItem> = emptyList(),
)

internal fun TuneTopBarActionsSpec.hasNoActions(): Boolean =
    capsuleActions.isEmpty() && primaryAction == null && primaryMenu == null

internal fun resolveTopBarActionGroups(spec: TuneTopBarActionsSpec): ResolvedTopBarGroups {    val primaryWithMenu = spec.primaryAction?.let { primary ->
        if (primary.menu != null || spec.primaryMenu == null) primary else primary.copy(menu = spec.primaryMenu)
    }
    val hasCapsule = spec.capsuleActions.isNotEmpty()
    val hasPrimary = primaryWithMenu != null
    return when {
        hasCapsule && hasPrimary -> ResolvedTopBarGroups(
            leading = spec.capsuleActions,
            trailing = listOf(primaryWithMenu),
        )
        hasPrimary -> ResolvedTopBarGroups(
            leading = emptyList(),
            trailing = listOf(primaryWithMenu),
        )
        hasCapsule -> ResolvedTopBarGroups(
            leading = emptyList(),
            trailing = spec.capsuleActions,
        )
        else -> ResolvedTopBarGroups()
    }
}

data class PageTopBarOverride(
    val title: String? = null,
    val actionsSpec: TuneTopBarActionsSpec? = null,
)

@Stable
internal class PageTopBarHostState {
    private class Entry(
        var ownerToken: Any,
        var signature: Any?,
        override: PageTopBarOverride,
    ) {
        var override by mutableStateOf(override)
    }

    private val entries = mutableStateMapOf<Any, Entry>()

    fun overrideFor(pageKey: Any?): PageTopBarOverride? =
        if (pageKey == null) null else entries[pageKey]?.override

    fun update(
        pageKey: Any,
        signature: Any?,
        ownerToken: Any = pageKey,
        build: () -> PageTopBarOverride,
    ) {
        val existing = entries[pageKey]
        if (existing == null) {
            entries[pageKey] = Entry(ownerToken, signature, build())
        } else if (existing.ownerToken !== ownerToken || existing.signature != signature) {
            existing.ownerToken = ownerToken
            existing.signature = signature
            existing.override = build()
        }
    }

    fun clear(pageKey: Any, ownerToken: Any? = null) {
        if (ownerToken == null) {
            entries.remove(pageKey)
        } else {
            val existing = entries[pageKey]
            if (existing != null && existing.ownerToken === ownerToken) {
                entries.remove(pageKey)
            }
        }
    }
}

internal val LocalPageTopBarHost = staticCompositionLocalOf<PageTopBarHostState?> { null }

@Composable
internal fun ProvidePageTopBar(
    enabled: Boolean = true,
    signature: Any?,
    build: () -> PageTopBarOverride,
) {
    val host = LocalPageTopBarHost.current ?: return
    val pageKey = LocalPageHeaderPageKey.current ?: return
    val ownerToken = remember { Any() }
    DisposableEffect(host, pageKey, ownerToken) {
        onDispose { host.clear(pageKey, ownerToken) }
    }
    SideEffect {
        if (enabled) {
            host.update(pageKey, signature, ownerToken, build)
        } else {
            host.clear(pageKey, ownerToken)
        }
    }
}

internal fun buildBatchPageTopBarOverride(
    title: String,
    allSelected: Boolean,
    selectAllLabel: String,
    doneLabel: String,
    primaryColor: Color,
    onToggleSelectAll: () -> Unit,
    onExit: () -> Unit,
): PageTopBarOverride = PageTopBarOverride(
    title = title,
    actionsSpec = TuneTopBarActionsSpec(
        capsuleActions = listOf(
            TuneHeaderActionItem(
                id = "batch-select-all",
                symbol = MaterialSymbols.SelectAll,
                label = selectAllLabel,
                tint = if (allSelected) primaryColor else null,
                filled = allSelected,
                onClick = onToggleSelectAll,
            ),
            TuneHeaderActionItem(
                id = "batch-done",
                symbol = MaterialSymbols.Check,
                label = doneLabel,
                onClick = onExit,
            ),
        ),
    ),
)

@Composable
internal fun ProvideBatchPageTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onExit: () -> Unit,
) {
    val colors = LocalTuneColors.current
    val latestToggle = rememberUpdatedState(onToggleSelectAll)
    val latestExit = rememberUpdatedState(onExit)
    val title = stringResource(R.string.batch_select_count, selectedCount)
    val selectAllLabel = stringResource(if (allSelected) R.string.batch_select_none else R.string.batch_select_all)
    val doneLabel = stringResource(R.string.batch_select_exit)
    ProvidePageTopBar(
        enabled = true,
        signature = Triple(title, allSelected, colors.primary.value),
    ) {
        buildBatchPageTopBarOverride(
            title = title,
            allSelected = allSelected,
            selectAllLabel = selectAllLabel,
            doneLabel = doneLabel,
            primaryColor = colors.primary,
            onToggleSelectAll = { latestToggle.value() },
            onExit = { latestExit.value() },
        )
    }
}

/**
 * Apple iOS 26–inspired shell scale pulse: slightly inflates the glass container
 * as the inner symbol blurs out, then settles smoothly back to 1.0 as the new
 * symbol sharpens.
 */
@Composable
internal fun rememberHeaderShellPulseScale(
    pulseKey: String,
    reduceMotion: Boolean,
    peakScale: Float = 1.11f,
): Float {
    val scale = remember { Animatable(1f) }
    var lastKey by remember { mutableStateOf(pulseKey) }
    LaunchedEffect(pulseKey, reduceMotion) {
        if (pulseKey == lastKey) return@LaunchedEffect
        lastKey = pulseKey
        if (reduceMotion) {
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        scale.animateTo(
            targetValue = peakScale,
            animationSpec = tween(durationMillis = 115, easing = FastOutSlowInEasing),
        )
        scale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = 0.68f,
                stiffness = 460f,
                visibilityThreshold = 0.001f,
            ),
        )
    }
    return scale.value
}

/**
 * Apple `.symbolEffect(.replace)` / `.blurReplace` icon transition.
 * Strictly blurs ONLY the inner symbol, never the outer Liquid Glass container.
 */
@Composable
internal fun BlurReplaceHeaderSymbol(
    symbol: String,
    tint: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    extraBlurDp: Dp = 0.dp,
    filled: Boolean = false,
) {
    if (reduceMotion) {
        MaterialSymbol(
            symbol = symbol,
            contentDescription = null,
            size = size,
            tint = tint,
            filled = filled,
            modifier = modifier,
        )
        return
    }
    AnimatedContent(
        targetState = symbol,
        modifier = modifier,
        transitionSpec = {
            (
                fadeIn(
                    animationSpec = tween(
                        durationMillis = 230,
                        delayMillis = 55,
                        easing = FastOutSlowInEasing,
                    ),
                ) togetherWith fadeOut(
                    animationSpec = tween(
                        durationMillis = 145,
                        easing = FastOutLinearInEasing,
                    ),
                )
            ).using(SizeTransform(clip = false))
        },
        contentAlignment = Alignment.Center,
        label = "header-symbol-blur-replace",
    ) { targetSymbol ->
        val transitionBlurDp by transition.animateDp(
            transitionSpec = {
                if (targetState == EnterExitState.Visible) {
                    tween(durationMillis = 245, delayMillis = 45, easing = FastOutSlowInEasing)
                } else {
                    tween(durationMillis = 145, easing = FastOutLinearInEasing)
                }
            },
            label = "header-symbol-blur",
        ) { state ->
            when (state) {
                EnterExitState.PreEnter -> HeaderActionBlurMaxDp
                EnterExitState.Visible -> 0.dp
                EnterExitState.PostExit -> HeaderActionBlurMaxDp
            }
        }
        val iconScale by transition.animateFloat(
            transitionSpec = {
                if (targetState == EnterExitState.Visible) {
                    spring(dampingRatio = 0.72f, stiffness = 440f)
                } else {
                    tween(durationMillis = 145, easing = FastOutLinearInEasing)
                }
            },
            label = "header-symbol-scale",
        ) { state ->
            when (state) {
                EnterExitState.PreEnter -> 0.78f
                EnterExitState.Visible -> 1.0f
                EnterExitState.PostExit -> 1.16f
            }
        }
        val totalBlurDp = (transitionBlurDp + extraBlurDp).coerceAtLeast(0.dp)
        MaterialSymbol(
            symbol = targetSymbol,
            contentDescription = null,
            size = size,
            tint = tint,
            filled = filled,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
                .then(
                    if (totalBlurDp > 0.1.dp) {
                        Modifier.blur(
                            radius = totalBlurDp,
                            edgeTreatment = BlurredEdgeTreatment.Unbounded,
                        )
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/**
 * Top-right action bar built from two unified Liquid Glass action groups:
 * - `leading` (auxiliary capsule, e.g. Library root's `[Downloads | CreatePlaylist]`)
 * - `trailing` (right-anchored primary circle or merged capsule, e.g. `[Settings]`,
 *   `[Checklist | MoreVert]`, `[SelectAll | Check]`, `[Add | Import]`).
 *
 * Every page switch and mode transition morphs smoothly in place via elastic width
 * transitions, Apple shell inflate pulses, and per-symbol `.blurReplace` without
 * collapsing non-empty groups to zero.
 */
@Composable
fun TuneTopBarActionCluster(
    spec: TuneTopBarActionsSpec,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    glassTint: Color? = null,
) {
    val groups = remember(spec) { resolveTopBarActionGroups(spec) }
    val activeMenuKeys = remember(groups) {
        buildSet {
            groups.leading.forEach { it.menu?.key?.let(::add) }
            groups.trailing.forEach { it.menu?.key?.let(::add) }
        }
    }
    var expandedMenuKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeMenuKeys) {
        if (expandedMenuKey != null && expandedMenuKey !in activeMenuKeys) {
            expandedMenuKey = null
        }
    }

    Row(
        modifier = modifier.height(HeaderActionTouchHeightDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TuneGlassActionGroup(
            actions = groups.leading,
            anchorRightSlots = false,
            expandedMenuKey = expandedMenuKey,
            onOpenMenu = { key -> expandedMenuKey = key },
            onDismissMenu = { expandedMenuKey = null },
            hazeState = hazeState,
            glassTint = glassTint,
        )
        TuneGlassActionGroup(
            actions = groups.trailing,
            anchorRightSlots = true,
            expandedMenuKey = expandedMenuKey,
            onOpenMenu = { key -> expandedMenuKey = key },
            onDismissMenu = { expandedMenuKey = null },
            hazeState = hazeState,
            glassTint = glassTint,
        )
    }
}

@Composable
private fun TuneGlassActionGroup(
    actions: List<TuneHeaderActionItem>,
    anchorRightSlots: Boolean,
    expandedMenuKey: String?,
    onOpenMenu: (String) -> Unit,
    onDismissMenu: () -> Unit,
    hazeState: HazeState?,
    glassTint: Color? = null,
) {
    val colors = LocalTuneColors.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !reduceMotion
    val useOpticalGlass = isLiquidGlass && tuneGlassBackdrop() != null
    val glassBlurDp = LocalLiquidGlassBlurDp.current.dp
    // liquid glass 下与 morph 面板使用同一层 tint，避免按钮比面板暗。
    val sharedPanelTint = rememberAnimatedGlassTint(colors, animate = !reduceMotion)
    val effectiveGlassTint = if (isLiquidGlass) {
        sharedPanelTint
    } else {
        rememberAnimatedGlassTint(colors, glassTint = glassTint, animate = !reduceMotion)
    }

    var retainedActions by remember { mutableStateOf(actions) }
    var previousActiveCount by remember { mutableIntStateOf(actions.size) }
    val presence = remember { Animatable(if (actions.isNotEmpty()) 1f else 0f) }
    val visualWidthAnim = remember {
        Animatable(
            headerCapsuleVisualWidthDp(actions.size.coerceAtLeast(1)).coerceAtLeast(HeaderActionVisualSizeDp),
        )
    }
    var wasEmptyBeforeUpdate by remember { mutableStateOf(actions.isEmpty()) }
    var pulseKey by remember {
        mutableStateOf(
            if (actions.isEmpty()) "empty" else "${actions.size}:${actions.joinToString(",") { it.symbol }}",
        )
    }
    var lastPulseSize by remember { mutableIntStateOf(actions.size) }

    val actionsSignature = remember(actions) {
        actions.joinToString("|") {
            "${it.id}:${it.symbol}:${it.filled}:${it.tint?.value ?: 0UL}:${it.menu?.key.orEmpty()}"
        }
    }

    LaunchedEffect(actionsSignature, reduceMotion) {
        val wasEmpty = retainedActions.isEmpty()
        wasEmptyBeforeUpdate = wasEmpty
        if (actions.isNotEmpty()) {
            val newPulseKey = "${actions.size}:${actions.joinToString(",") { it.symbol }}"
            if (wasEmpty) {
                pulseKey = newPulseKey
            } else if (shouldTriggerHeaderShellPulse(
                    wasEmpty = false,
                    previousCount = lastPulseSize,
                    nextCount = actions.size,
                    previousSignature = pulseKey,
                    nextSignature = newPulseKey,
                )
            ) {
                pulseKey = newPulseKey
            }
            lastPulseSize = actions.size

            val targetWidth = headerCapsuleVisualWidthDp(actions.size)
            if (wasEmpty) {
                retainedActions = actions
                previousActiveCount = actions.size
                visualWidthAnim.snapTo(targetWidth)
                if (reduceMotion) {
                    presence.snapTo(1f)
                } else {
                    presence.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = 0.74f,
                            stiffness = 410f,
                            visibilityThreshold = 0.001f,
                        ),
                    )
                }
            } else if (actions.size == 1) {
                // 单按钮（如设置/收藏）原地切换时不要走"右侧锚定收缩"的多槽动画：
                // 那会让图标先贴右缘再回中间。直接按目标宽度就位，图标始终居中。
                retainedActions = actions
                previousActiveCount = 1
                visualWidthAnim.snapTo(targetWidth)
                if (presence.value < 0.999f) presence.snapTo(1f)
            } else {
                val previousSize = retainedActions.size
                retainedActions = when {
                    actions.size >= previousSize -> actions
                    anchorRightSlots -> retainedActions.take(previousSize - actions.size) + actions
                    else -> actions + retainedActions.drop(actions.size)
                }
                if (reduceMotion) {
                    visualWidthAnim.snapTo(targetWidth)
                    presence.snapTo(1f)
                    retainedActions = actions
                    previousActiveCount = actions.size
                } else {
                    coroutineScope {
                        if (presence.value < 0.999f) {
                            launch {
                                presence.animateTo(
                                    targetValue = 1f,
                                    animationSpec = spring(
                                        dampingRatio = 0.74f,
                                        stiffness = 410f,
                                        visibilityThreshold = 0.001f,
                                    ),
                                )
                            }
                        }
                        launch {
                            visualWidthAnim.animateTo(
                                targetValue = targetWidth,
                                animationSpec = spring(
                                    dampingRatio = 0.72f,
                                    stiffness = 380f,
                                    visibilityThreshold = 0.25f,
                                ),
                            )
                        }
                    }
                    retainedActions = actions
                    previousActiveCount = actions.size
                }
            }
        } else if (retainedActions.isNotEmpty()) {
            previousActiveCount = 0
            lastPulseSize = 0
            if (reduceMotion) {
                presence.snapTo(0f)
            } else {
                presence.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
                )
            }
            retainedActions = emptyList()
        }
    }

    if (retainedActions.isEmpty() && presence.value <= 0.005f) return

    val pulseEnabled = !wasEmptyBeforeUpdate && actions.isNotEmpty()
    val pulseScale = rememberHeaderShellPulseScale(
        pulseKey = pulseKey,
        reduceMotion = reduceMotion || !pulseEnabled,
        peakScale = if (actions.size <= 1) 1.12f else 1.09f,
    )
    val appliedPulseScale = if (pulseEnabled) pulseScale else 1f

    val currentVisualWidthDp = visualWidthAnim.value.coerceAtLeast(HeaderActionVisualSizeDp)
    val fullSlotWidthDp = currentVisualWidthDp + HeaderActionTouchPaddingDp * 2f
    val animatedSlotWidthDp = (fullSlotWidthDp * presence.value).coerceAtLeast(0f).dp
    val visualShape = if (headerCapsuleUsesCircleShape(retainedActions.size, currentVisualWidthDp)) {
        CircleShape
    } else {
        Capsule()
    }

    val menuHost = LocalAnchoredPopupMenuHost.current
    val slotBoundsMap = remember { mutableStateMapOf<Int, Rect>() }
    val ownerIdsByMenuKey = remember { mutableMapOf<String, Any>() }
    fun ownerIdFor(menuKey: String): Any = ownerIdsByMenuKey.getOrPut(menuKey) { Any() }

    val itemPhysicsList = List(retainedActions.size) { index ->
        val slotKey = if (anchorRightSlots) retainedActions.size - 1 - index else index
        key(slotKey) {
            rememberTuneLiquidButtonPhysics(
                maxDisplacementDp = if (retainedActions.size == 1) 5.dp else 3.dp,
                pressedScale = if (retainedActions.size == 1) (if (isLiquidGlass) 1.15f else 1.06f) else 1.12f,
            )
        }
    }
    val combinedPressProgress = itemPhysicsList.maxOfOrNull { it.pressProgress } ?: 0f
    val clampedPresence = presence.value.coerceIn(0f, 1f)
    val capsulePresenceScale = if (reduceMotion) 1f else 0.74f + 0.26f * clampedPresence
    val emergeOffsetPx = if (reduceMotion) {
        0f
    } else {
        with(density) { (if (anchorRightSlots) 10.dp else 18.dp).toPx() * (1f - clampedPresence) }
    }
    val capsuleExtraBlurDp = if (reduceMotion) 0.dp else HeaderActionBlurMaxDp * (1f - clampedPresence)

    val singleSlotHiddenByMorph = retainedActions.size == 1 &&
        (actions.firstOrNull() ?: retainedActions.firstOrNull())?.menu?.key?.let { key ->
            menuHost?.activeMorphOwnerId === ownerIdFor(key)
        } == true

    // 多按钮胶囊：任一槽位菜单展开/收起时，整颗胶囊隐身，由形变玻璃带着内容缩回。
    val groupMorphActive = retainedActions.size > 1 && run {
        val activeOwner = menuHost?.activeMorphOwnerId ?: return@run false
        retainedActions.any { item -> item.menu?.key?.let { ownerIdFor(it) === activeOwner } == true }
    }

    // 多按钮胶囊：面板本身就是由这块胶囊形变来的，形变期间胶囊整体隐藏（内容随面板玻璃一起走）。
    var capsuleBounds by remember { mutableStateOf<Rect?>(null) }
    val capsuleContainerAlpha = if (singleSlotHiddenByMorph || groupMorphActive) 0f else clampedPresence

    val capsuleLayerBlock: GraphicsLayerScope.() -> Unit = {
        if (retainedActions.size == 1) {
            itemPhysicsList.firstOrNull()?.layerBlock?.invoke(this)
        } else if (combinedPressProgress > 0.001f) {
            // 按压时整颗胶囊也放大（与壳脉冲同量级），内容再叠加模糊。
            val pressScale = 1f + 0.09f * combinedPressProgress
            scaleX *= pressScale
            scaleY *= pressScale
        }
        val totalScale = capsulePresenceScale * appliedPulseScale
        scaleX *= totalScale
        scaleY *= totalScale
        translationX += emergeOffsetPx
        alpha = capsuleContainerAlpha
        transformOrigin = if (clampedPresence < 0.999f) TransformOrigin(1f, 0.5f) else TransformOrigin.Center
    }

    Box(
        modifier = Modifier
            .width(animatedSlotWidthDp)
            .height(HeaderActionTouchHeightDp.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier = Modifier
                .requiredWidth(fullSlotWidthDp.dp)
                .height(HeaderActionTouchHeightDp.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(currentVisualWidthDp.dp)
                    .height(HeaderActionVisualSizeDp.dp)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) capsuleBounds = coords.boundsInRoot()
                    }
                    .tuneLiquidGlassBackground(
                        hazeState = hazeState,
                        colors = colors,
                        shape = visualShape,
                        hazeBlurRadius = 30.dp,
                        glassBlurRadius = glassBlurDp,
                        glassTint = effectiveGlassTint,
                        enableLens = true,
                        lensRadius = 16.dp,
                        refractionHeight = 10.dp,
                        chromaticAberration = isLiquidGlass,
                        pressProgress = if (retainedActions.size == 1) {
                            combinedPressProgress
                        } else {
                            combinedPressProgress * 0.5f
                        },
                        layerBlock = capsuleLayerBlock,
                    )
                    .then(
                        if (!useOpticalGlass) {
                            Modifier.border(
                                0.5.dp,
                                if (capsuleContainerAlpha < 0.01f) Color.Transparent else colors.borderGlass,
                                visualShape,
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(visualShape),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        HeaderActionCapsuleGapDp.dp,
                        if (anchorRightSlots) Alignment.End else Alignment.Start,
                    ),
                ) {
                    retainedActions.forEachIndexed { index, fallbackItem ->
                        val slotKey = if (anchorRightSlots) retainedActions.size - 1 - index else index
                        key(slotKey) {
                            val liveItem = when {
                                actions.isEmpty() -> fallbackItem
                                anchorRightSlots -> actions.getOrNull(actions.size - 1 - slotKey) ?: fallbackItem
                                else -> actions.getOrNull(index) ?: fallbackItem
                            }
                            val isSlotActive = when {
                                actions.isEmpty() -> true
                                anchorRightSlots -> slotKey < actions.size
                                else -> index < actions.size
                            }
                            val slotPresence = remember {
                                Animatable(
                                    if (!wasEmptyBeforeUpdate && slotKey >= previousActiveCount) 0f else 1f,
                                )
                            }
                            LaunchedEffect(isSlotActive, reduceMotion) {
                                if (isSlotActive) {
                                    if (slotPresence.value < 0.999f) {
                                        if (reduceMotion) {
                                            slotPresence.snapTo(1f)
                                        } else {
                                            delay(35.milliseconds)
                                            slotPresence.animateTo(
                                                targetValue = 1f,
                                                animationSpec = spring(
                                                    dampingRatio = 0.74f,
                                                    stiffness = 430f,
                                                    visibilityThreshold = 0.001f,
                                                ),
                                            )
                                        }
                                    }
                                } else {
                                    if (reduceMotion) {
                                        slotPresence.snapTo(0f)
                                    } else {
                                        slotPresence.animateTo(
                                            targetValue = 0f,
                                            animationSpec = tween(durationMillis = 135, easing = FastOutLinearInEasing),
                                        )
                                    }
                                }
                            }

                            val physics = itemPhysicsList[index]
                            val slotMenu = liveItem.menu
                            // 多按钮胶囊时整颗胶囊形变，槽位不再单独隐藏。
                            val slotHiddenByMorph = retainedActions.size == 1 && slotMenu != null &&
                                menuHost?.activeMorphOwnerId === ownerIdFor(slotMenu.key)
                            val slotScale = if (reduceMotion) 1f else 0.76f + 0.24f * slotPresence.value
                            val slotBlurDp = capsuleExtraBlurDp + if (reduceMotion) {
                                0.dp
                            } else {
                                HeaderActionBlurMaxDp * (1f - slotPresence.value).coerceIn(0f, 1f)
                            }
                            // 按压期间模糊跟随按压进度连续变化（与按钮放大同步），松开自然回落。
                            val pressBlurDp = if (reduceMotion) 0.dp else HeaderActionBlurMaxDp * physics.pressProgress
                            val pressIconScale = 1f + 0.16f * physics.pressProgress
                            Box(
                                modifier = Modifier
                                    .requiredSize(HeaderActionVisualSizeDp.dp)
                                    .onGloballyPositioned { coords ->
                                        if (coords.isAttached) {
                                            slotBoundsMap[slotKey] = coords.boundsInRoot()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (retainedActions.size > 1 && !slotHiddenByMorph && physics.pressProgress > 0.005f) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .graphicsLayer(physics.layerBlock)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.14f * physics.pressProgress)),
                                    )
                                }
                                Box(
                                    modifier = Modifier.graphicsLayer {
                                        if (retainedActions.size > 1) {
                                            physics.layerBlock(this)
                                        }
                                        scaleX *= slotScale * pressIconScale
                                        scaleY *= slotScale * pressIconScale
                                        alpha = if (slotHiddenByMorph) {
                                            0f
                                        } else {
                                            slotPresence.value.coerceIn(0f, 1f)
                                        }
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    BlurReplaceHeaderSymbol(
                                        symbol = liveItem.symbol,
                                        tint = liveItem.tint ?: colors.textMain,
                                        reduceMotion = reduceMotion,
                                        size = 24.dp,
                                        // 按下时图标随按钮一起放大变模糊；松开后按 245ms 曲线回落，此时已是新图标。
                                        extraBlurDp = slotBlurDp + pressBlurDp,
                                        filled = liveItem.filled,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (anchorRightSlots) Arrangement.End else Arrangement.Start,
            ) {
                val count = retainedActions.size
                retainedActions.forEachIndexed { index, fallbackItem ->
                    val slotKey = if (anchorRightSlots) count - 1 - index else index
                    key(slotKey) {
                        val liveItem = when {
                            actions.isEmpty() -> fallbackItem
                            anchorRightSlots -> actions.getOrNull(actions.size - 1 - slotKey) ?: fallbackItem
                            else -> actions.getOrNull(index) ?: fallbackItem
                        }
                        val isSlotActive = when {
                            actions.isEmpty() -> false
                            anchorRightSlots -> slotKey < actions.size
                            else -> index < actions.size
                        }
                        val slotMenu = liveItem.menu
                        val slotMenuOwnerId = slotMenu?.key?.let(::ownerIdFor)
                        val slotHiddenByMorph = retainedActions.size == 1 && slotMenuOwnerId != null &&
                            menuHost?.activeMorphOwnerId === slotMenuOwnerId
                        val physics = itemPhysicsList[index]
                        val slotInteractive = isSlotActive &&
                            !slotHiddenByMorph &&
                            (reduceMotion || presence.value >= 0.45f)
                        val touchSlotWidthDp = headerCapsuleTouchSlotWidthDp(
                            index = index,
                            count = count,
                            fullSlotWidthDp = fullSlotWidthDp,
                        ).dp
                        val latestSlotMenu by rememberUpdatedState(slotMenu)
                        val latestSlotItem by rememberUpdatedState(liveItem)
                        val handleSlotTap: () -> Unit = {
                            val currentMenu = latestSlotMenu
                            if (currentMenu != null) {
                                onOpenMenu(currentMenu.key)
                            } else {
                                latestSlotItem.onClick()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(touchSlotWidthDp)
                                .height(HeaderActionTouchHeightDp.dp)
                                .then(
                                    if (slotInteractive) {
                                        Modifier.semantics(mergeDescendants = true) {
                                            role = Role.Button
                                            contentDescription = liveItem.label
                                            onClick(label = liveItem.label) {
                                                handleSlotTap()
                                                true
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .liquidButtonGesture(
                                    physics = physics,
                                    enabled = slotInteractive,
                                    reduceMotion = reduceMotion,
                                    interactionKey = "${liveItem.id}:${slotMenu?.key.orEmpty()}",
                                    onClick = handleSlotTap,
                                ),
                        )
                        if (slotMenu != null && isSlotActive) {
                            val menuAnchorBounds = if (retainedActions.size > 1) {
                                capsuleBounds ?: slotBoundsMap[slotKey]
                            } else {
                                slotBoundsMap[slotKey]
                            }
                            if (retainedActions.size > 1) {
                                HeaderCapsuleMenuMorph(
                                    expanded = expandedMenuKey == slotMenu.key,
                                    menu = slotMenu,
                                    anchorSymbol = liveItem.symbol,
                                    anchorTint = liveItem.tint,
                                    anchorFilled = liveItem.filled,
                                    anchorBounds = menuAnchorBounds,
                                    anchorContent = {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(
                                                HeaderActionCapsuleGapDp.dp,
                                                if (anchorRightSlots) Alignment.End else Alignment.Start,
                                            ),
                                        ) {
                                            retainedActions.forEach { item ->
                                                Box(
                                                    modifier = Modifier.size(HeaderActionVisualSizeDp.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    MaterialSymbol(
                                                        item.symbol,
                                                        null,
                                                        size = 24.dp,
                                                        tint = item.tint ?: colors.textMain,
                                                        filled = item.filled,
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    ownerId = slotMenuOwnerId!!,
                                    hazeState = hazeState,
                                    onDismiss = onDismissMenu,
                                )
                            } else {
                                HeaderButtonMenuMorph(
                                    expanded = expandedMenuKey == slotMenu.key,
                                    menu = slotMenu,
                                    anchorSymbol = liveItem.symbol,
                                    anchorTint = liveItem.tint,
                                    anchorFilled = liveItem.filled,
                                    anchorBounds = menuAnchorBounds,
                                    ownerId = slotMenuOwnerId!!,
                                    hazeState = hazeState,
                                    onDismiss = onDismissMenu,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun backButtonIconSharpenProgress(presence: Float): Float =
    ((presence.coerceIn(0f, 1f) - 0.14f) / 0.86f).coerceIn(0f, 1f)

/**
 * Apple iOS 26–inspired top-left Back button with `0 -> 1` and `1 -> 0`
 * `.materialize` transition: the Liquid Glass circle springs/fades in from a
 * soft condensed state while the inner chevron glyph sharpens out of blur
 * (and reverses smoothly on exit). Blur stays strictly on the inner glyph.
 */
@Composable
fun TuneGlassBackButton(
    visible: Boolean,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    glassTint: Color? = null,
) {
    val label = stringResource(R.string.navigate_back)
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !reduceMotion
    val useOpticalGlass = isLiquidGlass && !solid && tuneGlassBackdrop() != null
    val glassBlurDp = LocalLiquidGlassBlurDp.current.dp
    // 与胶囊/面板统一：liquid glass 下使用同一层 tint，避免返回键偏暗。
    val backSharedTint = rememberAnimatedGlassTint(colors, animate = !reduceMotion)
    val effectiveGlassTint = if (isLiquidGlass) {
        backSharedTint
    } else {
        rememberAnimatedGlassTint(colors, glassTint = glassTint, animate = !reduceMotion)
    }

    val presence = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible, reduceMotion) {
        if (visible) {
            if (presence.value < 0.999f) {
                if (reduceMotion) {
                    presence.snapTo(1f)
                } else {
                    presence.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = 0.76f,
                            stiffness = 420f,
                            visibilityThreshold = 0.001f,
                        ),
                    )
                }
            }
        } else if (presence.value > 0.001f) {
            if (reduceMotion) {
                presence.snapTo(0f)
            } else {
                presence.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 185, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    if (!visible && presence.value <= 0.005f) return

    val physics = rememberTuneLiquidButtonPhysics(
        maxDisplacementDp = 5.dp,
        pressedScale = if (isLiquidGlass) 1.15f else 1.06f,
    )
    val clampedPresence = presence.value.coerceIn(0f, 1f)
    val shellPresenceScale = if (reduceMotion) 1f else 0.76f + 0.24f * clampedPresence
    val iconSharpen = if (reduceMotion) 1f else backButtonIconSharpenProgress(clampedPresence)
    val iconScale = if (reduceMotion) 1f else 0.78f + 0.22f * iconSharpen
    val iconBlurDp = if (reduceMotion) 0.dp else HeaderActionBlurMaxDp * (1f - iconSharpen)
    val iconAlpha = if (reduceMotion) 1f else iconSharpen

    val buttonLayerBlock: GraphicsLayerScope.() -> Unit = {
        physics.layerBlock(this)
        scaleX *= shellPresenceScale
        scaleY *= shellPresenceScale
        alpha = clampedPresence
        transformOrigin = if (clampedPresence < 0.999f) TransformOrigin(0f, 0.5f) else TransformOrigin.Center
    }

    Box(
        modifier = modifier
            .size(HeaderActionTouchHeightDp.dp)
            .then(
                if (visible) {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = label
                        onClick(label = label) {
                            onClick()
                            true
                        }
                    }
                } else {
                    Modifier
                },
            )
            .liquidButtonGesture(
                physics = physics,
                enabled = visible,
                reduceMotion = reduceMotion,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(HeaderActionVisualSizeDp.dp)
                .then(
                    if (!solid) {
                        Modifier.tuneLiquidGlassBackground(
                            hazeState = hazeState,
                            colors = colors,
                            shape = CircleShape,
                            hazeBlurRadius = 30.dp,
                            glassBlurRadius = glassBlurDp,
                            glassTint = effectiveGlassTint,
                            enableLens = true,
                            lensRadius = 16.dp,
                            refractionHeight = 10.dp,
                            chromaticAberration = isLiquidGlass,
                            pressProgress = physics.pressProgress,
                            layerBlock = buttonLayerBlock,
                        )
                    } else {
                        Modifier
                            .graphicsLayer(buttonLayerBlock)
                            .clip(CircleShape)
                            .background(colors.background)
                    },
                )
                .then(
                    if (!useOpticalGlass) {
                        Modifier.border(
                            0.5.dp,
                            if (solid) colors.textMuted.copy(alpha = 0.55f) else colors.borderGlass,
                            CircleShape,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            MaterialSymbol(
                symbol = MaterialSymbols.ChevronLeft,
                contentDescription = null,
                size = 24.dp,
                tint = colors.textMain,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                        alpha = iconAlpha
                    }
                    .then(
                        if (iconBlurDp > 0.1.dp) {
                            Modifier.blur(
                                radius = iconBlurDp,
                                edgeTreatment = BlurredEdgeTreatment.Unbounded,
                            )
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}
