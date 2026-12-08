package com.exodidio.tune.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.exodidio.tune.AppDestination
import com.exodidio.tune.AppStackPage
import com.exodidio.tune.StackPageEntry

/** 单个页面条目的 owner：独立 ViewModelStore / Lifecycle。 */
internal class PageEntryOwner : ViewModelStoreOwner, LifecycleOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
    private val lifecycleRegistry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    fun activate() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun deactivate() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun destroy() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
        viewModelStore.clear()
    }
}

/** 页面条目 owner 管理：按页面 key 保留，出栈（不再活跃）时销毁。 */
@Stable
internal class PageEntryOwners {
    private val owners = mutableMapOf<String, PageEntryOwner>()

    fun keyOf(entry: StackPageEntry): String =
        "${entry.destination.name}:${entry.page.name}:${entry.index}"

    fun keyOf(destination: AppDestination, page: AppStackPage, index: Int): String =
        "${destination.name}:${page.name}:$index"

    fun ownerFor(key: String): PageEntryOwner = owners.getOrPut(key) { PageEntryOwner() }

    fun retain(activeKeys: Set<String>) {
        val iterator = owners.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in activeKeys) {
                iterator.remove()
                entry.value.destroy()
            }
        }
    }

    fun destroyAll() {
        owners.values.forEach { it.destroy() }
        owners.clear()
    }
}

internal val LocalPageEntryOwners = staticCompositionLocalOf<PageEntryOwners?> { null }

/** 在在当前组合子树内提供该页面条目的 ViewModel/Lifecycle owner。 */
@Composable
internal fun PageEntryScope(
    owners: PageEntryOwners,
    key: String,
    content: @Composable () -> Unit,
) {
    val owner = owners.ownerFor(key)
    // 必须在覆盖 LocalLifecycleOwner 之前取宿主（Activity/导航宿主）的生命周期。
    val hostLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(owner, hostLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> owner.activate()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> owner.deactivate()
                else -> Unit
            }
        }
        hostLifecycleOwner.lifecycle.addObserver(observer)
        if (hostLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            owner.activate()
        } else {
            owner.deactivate()
        }
        onDispose {
            hostLifecycleOwner.lifecycle.removeObserver(observer)
            owner.deactivate()
        }
    }
    CompositionLocalProvider(
        LocalViewModelStoreOwner provides owner,
        LocalLifecycleOwner provides owner,
        content = content,
    )
}

/** owners 为空（预览/测试）时直接渲染内容。 */
@Composable
internal fun OptionalPageEntryScope(
    owners: PageEntryOwners?,
    key: String?,
    content: @Composable () -> Unit,
) {
    if (owners == null || key == null) {
        content()
        return
    }
    PageEntryScope(owners, key, content)
}
