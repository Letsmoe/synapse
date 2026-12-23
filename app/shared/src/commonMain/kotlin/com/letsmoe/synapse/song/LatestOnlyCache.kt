package com.letsmoe.synapse.song

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the value of the most recently requested key only, loading it at most once while it stays
 * the latest. Keys compare by identity. A load that failed is not kept, so asking again retries it.
 * Asking for another key does not cancel a load already running for someone else.
 */
class LatestOnlyCache<Key : Any, Value>(
    parentScope: CoroutineScope,
    private val load: suspend (Key) -> Value,
) {
    /** A supervisor, so a failed load reaches only its callers and not the parent scope. */
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val lock = Mutex()
    private var latestKey: Key? = null
    private var latestLoad: Deferred<Value>? = null

    suspend fun get(key: Key): Value {
        return lock.withLock { loadOf(key) }.await()
    }

    /** Starts loading [key] in the background unless it is already loaded or loading. */
    fun prefetch(key: Key) {
        scope.launch { lock.withLock { loadOf(key) } }
    }

    fun release() {
        scope.cancel()
    }

    private fun loadOf(key: Key): Deferred<Value> {
        val current = latestLoad
        if (current != null && latestKey === key && !current.isCancelled) {
            return current
        }
        val started = scope.async { load(key) }
        latestKey = key
        latestLoad = started
        return started
    }
}
