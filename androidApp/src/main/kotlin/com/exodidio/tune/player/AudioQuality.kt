package com.exodidio.tune.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** 由 MainActivity 写入当前设置；解析播流地址时据此决定请求档位与回退链。 */
internal object AudioQualityRuntime {
    @Volatile
    var mode: AudioQualityMode = AudioQualityMode.Auto

    /** 返回当前网络环境下应按顺序尝试的音质 level 列表。 */
    fun streamLevels(context: Context): List<String> =
        mode.streamLevels(isWifi(context))

    /** 是否优先请求无损及以上档位；取不到时会按统一回退链降级。 */
    fun preferLossless(context: Context): Boolean =
        mode.resolveLevel(isWifi(context)).isLosslessOrAbove

    private fun isWifi(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
