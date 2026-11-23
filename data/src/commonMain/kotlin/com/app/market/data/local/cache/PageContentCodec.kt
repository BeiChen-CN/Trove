package com.app.market.data.local.cache

import com.app.market.data.platform.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun pageContentKey(kind: String, vararg parts: String?): String {
    val identity = Json.encodeToString(parts.toList())
    val digest = sha256(identity.encodeToByteArray())
    val hex = "0123456789abcdef"
    return buildString {
        append(kind)
        append("-v1-")
        digest.forEach { byte ->
            append(hex[(byte.toInt() and 0xff) ushr 4])
            append(hex[byte.toInt() and 0x0f])
        }
    }
}

internal suspend inline fun <reified T> PageContentStore.readPage(key: String): T? = bestEffortPageCache {
    read(key)?.let { Json.decodeFromString<T>(it) }
}

internal suspend inline fun <reified T> PageContentStore.writePage(key: String, value: T) {
    bestEffortPageCache { write(key, Json.encodeToString(value)) }
}

internal suspend inline fun <T> bestEffortPageCache(block: () -> T): T? {
    currentCoroutineContext().ensureActive()
    return try {
        block().also { currentCoroutineContext().ensureActive() }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
}
