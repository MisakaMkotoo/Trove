package com.exodidio.tune.sync

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * 原子落盘：写入带随机 UUID 的同目录临时文件并调用 `fd.sync()` 刷盘，
 * 再通过 `Files.move(..., ATOMIC_MOVE)` 覆盖目标文件，避免并发写冲突或掉电截断。
 */
internal fun File.writeTextAtomically(text: String) {
    val target = absoluteFile
    val dir = target.parentFile ?: error("文件没有父目录：$target")
    if (!dir.isDirectory && !dir.mkdirs()) error("无法创建目录：$dir")
    val temp = File(dir, ".${target.name}.${UUID.randomUUID()}.tmp")
    try {
        FileOutputStream(temp).use { fos ->
            fos.write(text.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Throwable) {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}
