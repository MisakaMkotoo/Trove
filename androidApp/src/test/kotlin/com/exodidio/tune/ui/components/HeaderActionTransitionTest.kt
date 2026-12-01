package com.exodidio.tune.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderActionTransitionTest {
    @Test
    fun capsuleVisualWidthMatchesSingleCircleAndGroupedCapsule() {
        assertEquals(0f, headerCapsuleVisualWidthDp(0), 0.001f)
        assertEquals(40f, headerCapsuleVisualWidthDp(1), 0.001f)
        assertEquals(84f, headerCapsuleVisualWidthDp(2), 0.001f)
        assertEquals(128f, headerCapsuleVisualWidthDp(3), 0.001f)
    }

    @Test
    fun clusterReservedWidthAccountsForCapsuleAndIndependentPrimaryCircle() {
        assertEquals(0f, headerClusterReservedWidthDp(capsuleActionCount = 0, hasPrimaryAction = false), 0.001f)
        assertEquals(48f, headerClusterReservedWidthDp(capsuleActionCount = 0, hasPrimaryAction = true), 0.001f)
        assertEquals(96f, headerClusterReservedWidthDp(capsuleActionCount = 1, hasPrimaryAction = true), 0.001f)
        assertEquals(140f, headerClusterReservedWidthDp(capsuleActionCount = 2, hasPrimaryAction = true), 0.001f)
        assertEquals(92f, headerClusterReservedWidthDp(capsuleActionCount = 2, hasPrimaryAction = false), 0.001f)
    }

    @Test
    fun shellPulseTriggersForAnyNonEmptyTransitionWithChangedSignature() {
        assertTrue(
            shouldTriggerHeaderShellPulse(
                wasEmpty = false,
                previousCount = 1,
                nextCount = 1,
                previousSignature = "1:settings",
                nextSignature = "1:filter_list",
            ),
        )
        assertTrue(
            shouldTriggerHeaderShellPulse(
                wasEmpty = false,
                previousCount = 2,
                nextCount = 2,
                previousSignature = "2:checklist,more_vert",
                nextSignature = "2:select_all,check",
            ),
        )
        assertTrue(
            shouldTriggerHeaderShellPulse(
                wasEmpty = false,
                previousCount = 1,
                nextCount = 2,
                previousSignature = "1:settings",
                nextSignature = "2:checklist,more_vert",
            ),
        )
        assertTrue(
            shouldTriggerHeaderShellPulse(
                wasEmpty = false,
                previousCount = 2,
                nextCount = 1,
                previousSignature = "2:checklist,more_vert",
                nextSignature = "1:settings",
            ),
        )
        assertFalse(
            shouldTriggerHeaderShellPulse(
                wasEmpty = true,
                previousCount = 0,
                nextCount = 1,
                previousSignature = "empty",
                nextSignature = "1:arrow_downward",
            ),
        )
        assertFalse(
            shouldTriggerHeaderShellPulse(
                wasEmpty = false,
                previousCount = 1,
                nextCount = 1,
                previousSignature = "1:filter_list",
                nextSignature = "1:filter_list",
            ),
        )
    }

    @Test
    fun backButtonIconSharpeningDelaysUntilCircleStartsAppearingAndReachesOne() {
        assertEquals(0f, backButtonIconSharpenProgress(0f), 0.001f)
        assertEquals(0f, backButtonIconSharpenProgress(0.14f), 0.001f)
        val mid = backButtonIconSharpenProgress(0.57f)
        assertTrue(mid in 0.45f..0.55f)
        assertEquals(1f, backButtonIconSharpenProgress(1f), 0.001f)
    }

    @Test
    fun pageHeaderScrollControllerTracksAndClearsMetricsPerPageKey() {
        val controller = PageHeaderScrollController()
        val keyA = "page-a"
        val keyB = "page-b"

        assertEquals(HeaderScrollMetrics(), controller.metricsFor(keyA))

        controller.update(keyA, HeaderScrollMetrics(isScrolled = true, isTitleCollapsed = true))
        assertEquals(HeaderScrollMetrics(isScrolled = true, isTitleCollapsed = true), controller.metricsFor(keyA))
        assertEquals(HeaderScrollMetrics(), controller.metricsFor(keyB))

        controller.clear(keyA)
        assertEquals(HeaderScrollMetrics(), controller.metricsFor(keyA))
    }

    @Test
    fun headerGlassWeightIsMonotonicSmoothFromTopToZero() {
        assertEquals(1f, headerGlassWeight(0f), 0.001f)
        assertEquals(0f, headerGlassWeight(1f), 0.001f)
        var previous = headerGlassWeight(0f)
        for (i in 1..20) {
            val f = i / 20f
            val current = headerGlassWeight(f)
            assertTrue("Expected monotonic non-increasing weight at $f", current <= previous + 1e-5f)
            previous = current
        }
        val stops = headerGlassTintStops(androidx.compose.ui.graphics.Color.White, maxAlpha = 0.44f)
        assertEquals(17, stops.size)
        assertEquals(0f, stops.first().first, 0.0001f)
        assertEquals(0.44f, stops.first().second.alpha, 0.001f)
        assertEquals(1f, stops.last().first, 0.0001f)
        assertEquals(0f, stops.last().second.alpha, 0.001f)
    }

    @Test
    fun anchoredMenuMorphGeometryInterpolatesFromAnchorAndClampsTargetBounds() {
        val start = computeAnchoredMenuMorphGeometry(
            anchorLeftPx = 880f,
            anchorTopPx = 120f,
            anchorRightPx = 980f,
            anchorBottomPx = 220f,
            targetWidthPx = 600f,
            targetHeightPx = 500f,
            hostWidthPx = 1080f,
            hostHeightPx = 2400f,
            edgeInsetPx = 32f,
            progress = 0f,
        )
        assertEquals(880f, start.leftPx, 0.001f)
        assertEquals(120f, start.topPx, 0.001f)
        assertEquals(100f, start.widthPx, 0.001f)
        assertEquals(100f, start.heightPx, 0.001f)
        assertFalse(start.renderAbove)

        val expandedBelow = computeAnchoredMenuMorphGeometry(
            anchorLeftPx = 960f,
            anchorTopPx = 120f,
            anchorRightPx = 1070f,
            anchorBottomPx = 220f,
            targetWidthPx = 600f,
            targetHeightPx = 500f,
            hostWidthPx = 1080f,
            hostHeightPx = 2400f,
            edgeInsetPx = 32f,
            progress = 1f,
        )
        // 右边缘应被夹紧在 hostWidthPx - edgeInsetPx = 1048f，左边缘 = 1048 - 600 = 448f
        assertEquals(448f, expandedBelow.leftPx, 0.001f)
        assertEquals(120f, expandedBelow.topPx, 0.001f)
        assertEquals(600f, expandedBelow.widthPx, 0.001f)
        assertEquals(500f, expandedBelow.heightPx, 0.001f)
        assertFalse(expandedBelow.renderAbove)

        val expandedAbove = computeAnchoredMenuMorphGeometry(
            anchorLeftPx = 880f,
            anchorTopPx = 2000f,
            anchorRightPx = 980f,
            anchorBottomPx = 2100f,
            targetWidthPx = 600f,
            targetHeightPx = 500f,
            hostWidthPx = 1080f,
            hostHeightPx = 2400f,
            edgeInsetPx = 32f,
            progress = 1f,
        )
        assertTrue(expandedAbove.renderAbove)
        assertEquals(380f, expandedAbove.leftPx, 0.001f)
        assertEquals(1600f, expandedAbove.topPx, 0.001f)
        assertEquals(600f, expandedAbove.widthPx, 0.001f)
        assertEquals(500f, expandedAbove.heightPx, 0.001f)
    }

    @Test
    fun pageTopBarHostStateDeduplicatesSameSignatureAndIsolatesPageKeys() {
        val host = PageTopBarHostState()
        var buildCalls = 0

        host.update("pageA", signature = "sig-1") {
            buildCalls += 1
            PageTopBarOverride(title = "已选 1 首")
        }
        assertEquals(1, buildCalls)
        assertEquals("已选 1 首", host.overrideFor("pageA")?.title)
        assertEquals(null, host.overrideFor("pageB"))

        // 相同签名不重复重建 override，防止 SideEffect 触发死循环
        host.update("pageA", signature = "sig-1") {
            buildCalls += 1
            PageTopBarOverride(title = "不应触发")
        }
        assertEquals(1, buildCalls)
        assertEquals("已选 1 首", host.overrideFor("pageA")?.title)

        // 签名变化时更新，clear 后彻底清除
        host.update("pageA", signature = "sig-2") {
            buildCalls += 1
            PageTopBarOverride(title = "已选 2 首")
        }
        assertEquals(2, buildCalls)
        assertEquals("已选 2 首", host.overrideFor("pageA")?.title)

        host.clear("pageA")
        assertEquals(null, host.overrideFor("pageA"))
    }

    @Test
    fun pageTopBarHostStateOwnerTokenPreventsStaleDisposeFromClearingNewOverride() {
        val host = PageTopBarHostState()
        val oldToken = Any()
        val newToken = Any()

        host.update("pageA", signature = "normal", ownerToken = oldToken) {
            PageTopBarOverride(title = "普通模式")
        }
        host.update("pageA", signature = "batch", ownerToken = newToken) {
            PageTopBarOverride(title = "已选 0 首")
        }

        // 旧分支的 DisposableEffect.onDispose 晚于新分支挂载时，不能把新覆盖清掉
        host.clear("pageA", ownerToken = oldToken)
        assertEquals("已选 0 首", host.overrideFor("pageA")?.title)

        // 只有当前持有者的 ownerToken 才能清除
        host.clear("pageA", ownerToken = newToken)
        assertEquals(null, host.overrideFor("pageA"))
    }

    @Test
    fun resolveTopBarActionGroupsMapsAllScreenArchetypesAndReservedWidths() {
        val itemA = TuneHeaderActionItem(id = "a", symbol = "a", label = "A", onClick = {})
        val itemB = TuneHeaderActionItem(id = "b", symbol = "b", label = "B", onClick = {})
        val itemC = TuneHeaderActionItem(id = "c", symbol = "c", label = "C", onClick = {})
        val menuSpec = TuneHeaderPrimaryMenuSpec(
            key = "menu",
            width = androidx.compose.ui.unit.Dp(200f),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28),
            content = {},
        )

        val empty = resolveTopBarActionGroups(TuneTopBarActionsSpec())
        assertTrue(empty.leading.isEmpty() && empty.trailing.isEmpty())
        assertEquals(0f, headerClusterReservedWidthDp(TuneTopBarActionsSpec()), 0.001f)

        val homeSpec = TuneTopBarActionsSpec(primaryAction = itemC, primaryMenu = menuSpec)
        val home = resolveTopBarActionGroups(homeSpec)
        assertTrue(home.leading.isEmpty())
        assertEquals(listOf("c"), home.trailing.map { it.id })
        assertEquals("menu", home.trailing.single().menu?.key)
        assertEquals(48f, headerClusterReservedWidthDp(homeSpec), 0.001f)

        val librarySpec = TuneTopBarActionsSpec(
            capsuleActions = listOf(itemA, itemB),
            primaryAction = itemC,
            primaryMenu = menuSpec,
        )
        val library = resolveTopBarActionGroups(librarySpec)
        assertEquals(listOf("a", "b"), library.leading.map { it.id })
        assertEquals(listOf("c"), library.trailing.map { it.id })
        assertEquals(140f, headerClusterReservedWidthDp(librarySpec), 0.001f)

        val mergedPlaylistSpec = TuneTopBarActionsSpec(
            capsuleActions = listOf(itemA, itemB.copy(menu = menuSpec)),
        )
        val mergedPlaylist = resolveTopBarActionGroups(mergedPlaylistSpec)
        assertTrue(mergedPlaylist.leading.isEmpty())
        assertEquals(listOf("a", "b"), mergedPlaylist.trailing.map { it.id })
        assertEquals("menu", mergedPlaylist.trailing.last().menu?.key)
        assertEquals(92f, headerClusterReservedWidthDp(mergedPlaylistSpec), 0.001f)
    }

    @Test
    fun liquidButtonKeyChangeCooldownGuardsNewlyReplacedButtons() {
        // Initial mount (keyActivatedAtMs == 0L) accepts taps immediately with zero latency.
        assertTrue(shouldAcceptLiquidButtonDown(downUptimeMs = 50L, keyActivatedAtMs = 0L))
        // Immediately after a slot swaps action keys (e.g., Checklist -> Check), bounce taps are rejected.
        assertFalse(shouldAcceptLiquidButtonDown(downUptimeMs = 1000L, keyActivatedAtMs = 1000L))
        assertFalse(shouldAcceptLiquidButtonDown(downUptimeMs = 1179L, keyActivatedAtMs = 1000L))
        // Once the cooldown window elapses, fresh taps are accepted cleanly.
        assertTrue(shouldAcceptLiquidButtonDown(downUptimeMs = 1180L, keyActivatedAtMs = 1000L))
        assertTrue(shouldAcceptLiquidButtonDown(downUptimeMs = 1400L, keyActivatedAtMs = 1000L))
    }

    @Test
    fun anchoredMenuMorphGeometrySupportsDualAxisStaggerAndElasticOvershoot() {
        val midStagger = computeAnchoredMenuMorphGeometry(
            anchorLeftPx = 880f,
            anchorTopPx = 120f,
            anchorRightPx = 980f,
            anchorBottomPx = 220f,
            targetWidthPx = 600f,
            targetHeightPx = 500f,
            hostWidthPx = 1080f,
            hostHeightPx = 2400f,
            edgeInsetPx = 32f,
            widthProgress = 0.85f,
            heightProgress = 0.55f,
        )
        // Right edge stays pinned to anchorRightPx (980f) while width leads height.
        assertEquals(980f, midStagger.leftPx + midStagger.widthPx, 0.01f)
        assertEquals(120f, midStagger.topPx, 0.01f)
        assertTrue(midStagger.widthPx > 500f)
        assertTrue(midStagger.heightPx in 300f..350f)

        val overshoot = computeAnchoredMenuMorphGeometry(
            anchorLeftPx = 880f,
            anchorTopPx = 120f,
            anchorRightPx = 980f,
            anchorBottomPx = 220f,
            targetWidthPx = 600f,
            targetHeightPx = 500f,
            hostWidthPx = 1080f,
            hostHeightPx = 2400f,
            edgeInsetPx = 32f,
            widthProgress = 1.045f,
            heightProgress = 1.055f,
        )
        assertEquals(980f, overshoot.leftPx + overshoot.widthPx, 0.01f)
        assertEquals(120f, overshoot.topPx, 0.01f)
        assertTrue(overshoot.widthPx > 600f)
        assertTrue(overshoot.heightPx > 500f)
    }

    @Test
    fun headerTopRightPaddingMatchesDetailHeaderConstants() {
        assertEquals(12f, HeaderActionTopPaddingDp, 0.001f)
        assertEquals(24f, HeaderActionEndPaddingDp, 0.001f)
    }

    @Test
    fun singleActionCapsuleUsesCircleShapeAndSymmetricTouchSlot() {
        assertTrue(headerCapsuleUsesCircleShape(actionCount = 1, currentVisualWidthDp = 40f))
        assertFalse(headerCapsuleUsesCircleShape(actionCount = 2, currentVisualWidthDp = 84f))
        assertFalse(headerCapsuleUsesCircleShape(actionCount = 1, currentVisualWidthDp = 64f))

        assertEquals(48f, headerCapsuleTouchSlotWidthDp(0, 1, 48f), 0.001f)
        assertEquals(46f, headerCapsuleTouchSlotWidthDp(0, 2, 92f), 0.001f)
        assertEquals(46f, headerCapsuleTouchSlotWidthDp(1, 2, 92f), 0.001f)
        assertEquals(46f, headerCapsuleTouchSlotWidthDp(0, 3, 136f), 0.001f)
        assertEquals(44f, headerCapsuleTouchSlotWidthDp(1, 3, 136f), 0.001f)
        assertEquals(46f, headerCapsuleTouchSlotWidthDp(2, 3, 136f), 0.001f)
    }
}
