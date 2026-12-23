package com.letsmoe.synapse.song

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private class Key(val name: String)

class LatestOnlyCacheTest {
    @Test
    fun theSameKeyLoadsOnce() = runTest {
        val loads = ArrayList<String>()
        val cache = LatestOnlyCache<Key, String>(backgroundScope) { key -> loads.add(key.name); "decoded ${key.name}" }
        val song = Key("song")

        cache.prefetch(song)
        val first = cache.get(song)
        val second = cache.get(song)

        assertEquals("decoded song", first)
        assertEquals("decoded song", second)
        assertEquals(listOf("song"), loads)
    }

    @Test
    fun onlyTheLatestKeyIsKept() = runTest {
        val loads = ArrayList<String>()
        val cache = LatestOnlyCache<Key, String>(backgroundScope) { key -> loads.add(key.name); key.name }
        val first = Key("first")
        val second = Key("second")

        cache.get(first)
        cache.get(second)
        cache.get(first)

        assertEquals(listOf("first", "second", "first"), loads)
    }

    @Test
    fun aFailedLoadIsRetried() = runTest {
        var attempts = 0
        val cache = LatestOnlyCache<Key, String>(backgroundScope) { key ->
            attempts += 1
            check(attempts > 1) { "first attempt fails" }
            key.name
        }
        val song = Key("song")

        assertFailsWith<IllegalStateException> { cache.get(song) }
        val retried = cache.get(song)

        assertEquals("song", retried)
        assertEquals(2, attempts)
    }
}
