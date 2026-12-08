package com.exodidio.tune.library

import java.time.Instant

actual fun currentEpochMillis(): Long = System.currentTimeMillis()

actual fun parseIsoEpochMillis(iso: String): Long =
    runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
