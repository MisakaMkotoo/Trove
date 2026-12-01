package com.exodidio.tune.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** 顶栏原地菜单的遮罩状态：遮罩绘制在 content 与 header 之间。 */
@Stable
internal class MenuScrimState {
    var active by mutableStateOf(false)
    var onDismiss: (() -> Unit)? = null

    fun show(onDismiss: () -> Unit) {
        this.onDismiss = onDismiss
        active = true
    }

    fun hide() {
        active = false
        onDismiss = null
    }
}

internal val LocalMenuScrim = staticCompositionLocalOf<MenuScrimState?> { null }

/**
 * App 布局宿主（C6 slot 拆分）：页面内容、顶栏、弹层、底栏、顶层覆盖各占独立 slot，
 * 页面内容的结构变化（转场双树）只发生在 content slot 内。
 */
@Composable
internal fun AppShell(
    content: @Composable BoxScope.() -> Unit,
    header: @Composable BoxScope.() -> Unit,
    overlays: @Composable BoxScope.() -> Unit,
    bottom: @Composable BoxScope.() -> Unit,
    topOverlays: @Composable BoxScope.() -> Unit,
    underHeaderScrim: @Composable BoxScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        content()
        underHeaderScrim()
        header()
        overlays()
        bottom()
        topOverlays()
    }
}
