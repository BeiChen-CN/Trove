package com.app.market.data.install.network

import com.app.market.domain.model.download.DownloadMeta
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.utils.io.readFully
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** 只读文件头，覆盖下载重定向和真实文件长度，不在测试中下载整包。 */
internal suspend fun HttpClient.assertApkRange(meta: DownloadMeta) {
    getPackage(meta.parts.single().url, {
        meta.requestHeaders.forEach { (name, value) -> header(name, value) }
        header(HttpHeaders.Range, "bytes=0-3")
    }) { response ->
        assertEquals(URLProtocol.HTTPS, response.request.url.protocol)
        assertEquals(HttpStatusCode.PartialContent, response.status)
        assertEquals("bytes 0-3/${meta.size}", response.headers[HttpHeaders.ContentRange])
        val prefix = ByteArray(4)
        response.bodyAsChannel().readFully(prefix)
        assertContentEquals(byteArrayOf(0x50, 0x4b, 3, 4), prefix)
    }
}
