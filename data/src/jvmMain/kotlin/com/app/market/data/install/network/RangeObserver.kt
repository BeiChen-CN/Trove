package com.app.market.data.install.network

import com.app.market.domain.model.download.DownloadRange
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 同一下载器并行服务多个任务，分片观察者随当前任务传递，不共享全局回调。 */
internal class RangeObserver(val report: suspend (List<DownloadRange>) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RangeObserver>
}
