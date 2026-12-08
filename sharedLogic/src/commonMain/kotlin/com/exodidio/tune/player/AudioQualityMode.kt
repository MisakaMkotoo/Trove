package com.exodidio.tune.player

/**
 * 网易云音频档位的唯一事实来源：下载与在线流播共用同一套档位、编码类型与降级序列。
 */
enum class NeteaseAudioLevel(
    val apiLevel: String,
    val encodeType: String,
    val immerseType: String? = null,
) {
    Standard("standard", "mp3"),
    High("exhigh", "mp3"),
    Lossless("lossless", "flac"),
    HiResolution("hires", "flac"),
    HighDefinitionSurround("jyeffect", "flac"),
    ImmersiveSurround("sky", "flac", immerseType = "c51"),
    UltraClearMaster("jymaster", "flac"),
    ;

    val isLosslessOrAbove: Boolean
        get() = encodeType == "flac"

    val fallbackLevels: List<NeteaseAudioLevel>
        get() = when (this) {
            Standard -> listOf(Standard)
            High -> listOf(High, Standard)
            Lossless -> listOf(Lossless, High, Standard)
            HiResolution -> listOf(HiResolution, Lossless, High, Standard)
            HighDefinitionSurround -> listOf(HighDefinitionSurround, Lossless, High, Standard)
            ImmersiveSurround -> listOf(
                ImmersiveSurround,
                HighDefinitionSurround,
                Lossless,
                High,
                Standard,
            )
            UltraClearMaster -> listOf(UltraClearMaster, HiResolution, Lossless, High, Standard)
        }

    companion object {
        fun fromApiLevel(level: String?): NeteaseAudioLevel =
            entries.firstOrNull { it.apiLevel.equals(level, ignoreCase = true) } ?: Standard

        fun encodeTypeFor(level: String): String = when (level.lowercase()) {
            "standard", "higher", "exhigh" -> "mp3"
            else -> "flac"
        }

        fun immerseTypeFor(level: String): String? =
            if (level.equals(ImmersiveSurround.apiLevel, ignoreCase = true)) {
                ImmersiveSurround.immerseType
            } else {
                null
            }
    }
}

/**
 * 在线流媒体音质设置：
 * - `Auto`：Wi-Fi 下优先无损，蜂窝网络下优先极高 MP3（`exhigh`）；
 * - 其余 7 档与下载音质 [NeteaseAudioLevel] 一一对应，并按一致序列降级。
 */
enum class AudioQualityMode(
    val storageValue: String,
    val fixedLevel: NeteaseAudioLevel?,
) {
    Auto("auto", null),
    Standard("standard", NeteaseAudioLevel.Standard),
    Mp3Only("mp3", NeteaseAudioLevel.High),
    LosslessOnly("lossless", NeteaseAudioLevel.Lossless),
    HiResolution("hires", NeteaseAudioLevel.HiResolution),
    HighDefinitionSurround("jyeffect", NeteaseAudioLevel.HighDefinitionSurround),
    ImmersiveSurround("sky", NeteaseAudioLevel.ImmersiveSurround),
    UltraClearMaster("jymaster", NeteaseAudioLevel.UltraClearMaster),
    ;

    fun resolveLevel(isWifi: Boolean): NeteaseAudioLevel =
        fixedLevel ?: if (isWifi) NeteaseAudioLevel.Lossless else NeteaseAudioLevel.High

    fun streamLevels(isWifi: Boolean): List<String> =
        resolveLevel(isWifi).fallbackLevels.map { it.apiLevel }

    companion object {
        fun fromStorage(value: String?): AudioQualityMode = when (value?.lowercase()) {
            "exhigh" -> Mp3Only
            else -> entries.firstOrNull { it.storageValue.equals(value, ignoreCase = true) } ?: Auto
        }
    }
}
