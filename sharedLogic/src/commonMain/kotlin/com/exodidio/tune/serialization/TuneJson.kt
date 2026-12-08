package com.exodidio.tune.serialization

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * 共享 kotlinx.serialization Json 配置实例，避免各模块重复构造序列化器带来内存与初始化开销。
 */
@OptIn(ExperimentalSerializationApi::class)
object TuneJson {
    /** 忽略未知字段、默认不写 null，适用于通用同步协议与元数据。 */
    val Default: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** 宽松读取，仅忽略未知字段（不强制输出默认值）。 */
    val Lenient: Json = Json {
        ignoreUnknownKeys = true
    }

    /** 持久化快照：忽略未知字段并写出默认值，确保模式演进兼容。 */
    val EncodeDefaults: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 面向第三方歌词接口：忽略未知字段并容忍枚举/默认值空缺。 */
    val CoerceInput: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** 用户可见导出/备份文件：带缩进且写出默认值。 */
    val Pretty: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }
}
