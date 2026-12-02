package com.uzaktanbildirim.mobile

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bridges coroutine cancellation to blocking OkHttp/Cronet and event waits. */
internal suspend fun <T> cancellableNetworkWork(block: (NetworkCancellation) -> T): T = coroutineScope {
    val cancellation = NetworkCancellation()
    val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { cancellation.cancel() }
    }
    try { withContext(Dispatchers.IO) { block(cancellation) } }
    finally { watcher.cancel() }
}
