package com.tyranor.next.core.cover

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/** Shares a temporary download until every waiter has finished consuming it. */
internal class InFlightCoverDownloads<K : Any>(
    private val scope: CoroutineScope,
    parallelism: Int,
) {
    private class Download {
        lateinit var task: Deferred<File?>
        var file: File? = null
        var waiters = 1
    }

    private val permits = Semaphore(parallelism)
    private val inFlight = mutableMapOf<K, Download>()

    suspend fun load(
        key: K,
        cached: () -> File?,
        fetch: suspend () -> File?,
        consume: (File) -> File?,
    ): File? {
        val download = synchronized(inFlight) {
            cached()?.let { return it }
            inFlight[key]?.also { it.waiters++ } ?: Download().also { entry ->
                entry.task = scope.async(start = CoroutineStart.LAZY) {
                    permits.withPermit {
                        val needed = synchronized(inFlight) {
                            if (entry.waiters > 0) true else {
                                inFlight.remove(key, entry)
                                false
                            }
                        }
                        if (needed) fetch() else null
                    }.also { entry.file = it }
                }
                inFlight[key] = entry
                entry.task.invokeOnCompletion {
                    synchronized(inFlight) { discardIfUnused(key, entry) }
                }
            }
        }
        try {
            download.task.start()
            return download.task.await()?.let { consume(it) }
        } finally {
            synchronized(inFlight) {
                download.waiters--
                discardIfUnused(key, download)
            }
        }
    }

    private fun discardIfUnused(key: K, download: Download) {
        if (download.waiters == 0 && download.task.isCompleted && inFlight.remove(key, download)) {
            download.file?.delete()
        }
    }
}
