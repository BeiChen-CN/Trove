package com.app.market.data.install.network

import java.io.File
import java.security.MessageDigest

/** 校验续传响应是否从指定位置开始。 */
internal fun validResumeContentRange(value: String?, offset: Long, expectedSize: Long): Boolean {
    val match = value?.let { Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE).matchEntire(it.trim()) } ?: return false
    val start = match.groupValues[1].toLongOrNull() ?: return false
    val end = match.groupValues[2].toLongOrNull() ?: return false
    val total = match.groupValues[3].toLongOrNull()
    return start == offset && end >= start && (total == null || end < total) &&
        (expectedSize <= 0 || total == expectedSize)
}

/** 将下载地址和请求头绑定到暂存文件，避免不同来源的内容拼接。 */
internal fun prepareStagingIdentity(target: File, url: String, headers: Map<String, String>, size: Long, hash: String): Boolean {
    val digest = MessageDigest.getInstance("SHA-256")
    fun add(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.UTF_8))
        digest.update(bytes)
    }
    add(url)
    headers.entries.sortedWith(compareBy({ it.key.lowercase() }, { it.key })).forEach { (name, value) -> add(name.lowercase()); add(value) }
    add(size.toString())
    add(hash)
    val identity = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    val file = File(target.parentFile, target.name + ".identity")
    val matches = file.isFile && file.readText() == identity
    if (!matches) {
        check(!target.exists() || target.delete()) { "Failed to discard stale staging file" }
        file.parentFile?.mkdirs()
        file.writeText(identity)
    }
    return matches
}
