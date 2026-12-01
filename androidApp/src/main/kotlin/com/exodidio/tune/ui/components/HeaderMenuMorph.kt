package com.exodidio.tune.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

/**
 * 顶栏“按钮 → 面板”形变的专属入口，与通用 [AnchoredPopupMenu] 解耦：
 * 泛型菜单只关心内容；这里集中管理顶栏的锚点尺寸、圆角、锚点图标与收起策略。
 */

/** 单按钮：面板展开/收起时锚点图标跟着形变。 */
@Composable
internal fun HeaderButtonMenuMorph(
    expanded: Boolean,
    menu: TuneHeaderPrimaryMenuSpec,
    anchorSymbol: String,
    anchorTint: Color?,
    anchorFilled: Boolean,
    anchorBounds: Rect?,
    ownerId: Any,
    hazeState: HazeState?,
    onDismiss: () -> Unit,
) {
    HeaderMenuMorphPopup(
        expanded = expanded,
        menu = menu,
        anchorSymbol = anchorSymbol,
        anchorTint = anchorTint,
        anchorFilled = anchorFilled,
        anchorBounds = anchorBounds,
        anchorOnlyOnClose = false,
        ownerId = ownerId,
        hazeState = hazeState,
        onDismiss = onDismiss,
    )
}

/**
 * 多按钮胶囊：整颗胶囊形变成面板；展开时由胶囊自己充当锚点，
 * 面板不画独立图标，收起时再画，便于缩回胶囊。
 * 该形态的收尾元素渐变必须在本组件内处理，不要外溢到通用菜单。
 */
@Composable
internal fun HeaderCapsuleMenuMorph(
    expanded: Boolean,
    menu: TuneHeaderPrimaryMenuSpec,
    anchorSymbol: String,
    anchorTint: Color?,
    anchorFilled: Boolean,
    anchorBounds: Rect?,
    anchorContent: (@Composable () -> Unit)? = null,
    ownerId: Any,
    hazeState: HazeState?,
    onDismiss: () -> Unit,
) {
    HeaderMenuMorphPopup(
        expanded = expanded,
        menu = menu,
        anchorSymbol = anchorSymbol,
        anchorTint = anchorTint,
        anchorFilled = anchorFilled,
        anchorBounds = anchorBounds,
        anchorOnlyOnClose = true,
        anchorContent = anchorContent,
        ownerId = ownerId,
        hazeState = hazeState,
        onDismiss = onDismiss,
    )
}

@Composable
private fun HeaderMenuMorphPopup(
    expanded: Boolean,
    menu: TuneHeaderPrimaryMenuSpec,
    anchorSymbol: String,
    anchorTint: Color?,
    anchorFilled: Boolean,
    anchorBounds: Rect?,
    anchorOnlyOnClose: Boolean,
    ownerId: Any,
    hazeState: HazeState?,
    onDismiss: () -> Unit,
    anchorContent: (@Composable () -> Unit)? = null,
) {
    AnchoredPopupMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        width = menu.width,
        offset = menu.offset,
        hazeState = hazeState,
        shape = menu.shape,
        anchorBoundsInRoot = anchorBounds,
        morphFromAnchor = true,
        anchorCornerRadius = (HeaderActionVisualSizeDp / 2f).dp,
        targetCornerRadius = menu.cornerRadius,
        morphAnchorSymbol = anchorSymbol,
        morphAnchorOnlyOnClose = anchorOnlyOnClose,
        morphAnchorContent = anchorContent,
        morphAnchorTint = anchorTint,
        morphAnchorFilled = anchorFilled,
        menuOwnerId = ownerId,
        anchor = {},
        menu = { menu.content(onDismiss) },
    )
}
