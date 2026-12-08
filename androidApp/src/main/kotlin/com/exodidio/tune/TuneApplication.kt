package com.exodidio.tune

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder

/**
 * 全局 Coil3 配置：开启动图解码，网易云的动态歌单封面（动态 WebP/GIF）可以直接循环播放。
 */
class TuneApplication : Application(), SingletonImageLoader.Factory {
    internal lateinit var appContainer: TuneAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        appContainer = TuneAppContainer(this)
        // 封面色跨进程持久化：启动即异步加载，命中后列表/详情首帧直接取色。
        com.exodidio.tune.ui.components.DominantColorCache.initialize(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(AnimatedImageDecoder.Factory())
            }
            .build()
}
