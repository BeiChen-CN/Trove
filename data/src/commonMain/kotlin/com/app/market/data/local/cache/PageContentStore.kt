package com.app.market.data.local.cache

/** 页面缓存只保存展示所需的数据，读取失败时视为未命中。 */
internal interface PageContentStore {
    suspend fun read(key: String): String?
    suspend fun write(key: String, content: String)
    suspend fun remove(key: String)
}

internal object NoPageContentStore : PageContentStore {
    override suspend fun read(key: String): String? = null
    override suspend fun write(key: String, content: String) = Unit
    override suspend fun remove(key: String) = Unit
}
