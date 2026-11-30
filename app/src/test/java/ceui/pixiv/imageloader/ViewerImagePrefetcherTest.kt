package ceui.pixiv.imageloader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewerImagePrefetcherTest {

    @Test
    fun `workers respect concurrency and fill nearest pages first`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val started = mutableListOf<String>()
        val releases = mutableMapOf<String, CompletableDeferred<Unit>>()
        val prefetcher =
            ViewerImagePrefetcher(
                scope = scope,
                pageCount = 20,
                preloadAhead = 6,
                maxConcurrent = 2,
                urlAt = { "p$it" },
                prefetch = { url ->
                    started += url
                    releases.getOrPut(url) { CompletableDeferred() }.await()
                },
            )

        prefetcher.setActive(true)
        prefetcher.updateCurrentPage(3, foregroundReady = true)
        scope.runCurrent()

        assertEquals(setOf("p4", "p5"), started.toSet())
        releases.getValue("p4").complete(Unit)
        scope.runCurrent()

        assertTrue(started.contains("p6"))
        assertEquals(3, started.size)
    }

    @Test
    fun `foreground gate prevents background dispatch until current page settles`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val started = mutableListOf<String>()
        val prefetcher =
            ViewerImagePrefetcher(
                scope = scope,
                pageCount = 10,
                preloadAhead = 4,
                maxConcurrent = 3,
                urlAt = { "p$it" },
                prefetch = { started += it },
            )

        prefetcher.setActive(true)
        prefetcher.updateCurrentPage(2, foregroundReady = false)
        scope.runCurrent()
        assertTrue(started.isEmpty())

        prefetcher.markForegroundReady(2)
        scope.runCurrent()
        assertEquals(4, started.size)
        assertEquals(setOf("p3", "p4", "p5", "p6"), started.toSet())
    }

    @Test
    fun `jumping pages keeps old in flight workers and switches pending window`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val started = mutableListOf<String>()
        val releases = mutableMapOf<String, CompletableDeferred<Unit>>()
        val prefetcher =
            ViewerImagePrefetcher(
                scope = scope,
                pageCount = 30,
                preloadAhead = 5,
                maxConcurrent = 2,
                urlAt = { "p$it" },
                prefetch = { url ->
                    started += url
                    releases.getOrPut(url) { CompletableDeferred() }.await()
                },
            )

        prefetcher.setActive(true)
        prefetcher.updateCurrentPage(0, foregroundReady = true)
        scope.runCurrent()
        assertEquals(setOf("p1", "p2"), started.toSet())

        prefetcher.onPageScrolling()
        prefetcher.updateCurrentPage(10, foregroundReady = true)
        scope.runCurrent()
        // 两个旧 worker 仍被 p1/p2 占用，不能脱管后再额外起两路。
        assertEquals(2, started.size)

        releases.getValue("p1").complete(Unit)
        scope.runCurrent()
        assertTrue(started.contains("p11"))
        assertEquals(3, started.size)
    }

    @Test
    fun `foreground retry closes gate until current page settles again`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val started = mutableListOf<String>()
        val releases = mutableMapOf<String, CompletableDeferred<Unit>>()
        val prefetcher =
            ViewerImagePrefetcher(
                scope = scope,
                pageCount = 10,
                preloadAhead = 3,
                maxConcurrent = 1,
                urlAt = { "p$it" },
                prefetch = { url ->
                    started += url
                    releases.getOrPut(url) { CompletableDeferred() }.await()
                },
            )

        prefetcher.setActive(true)
        prefetcher.updateCurrentPage(0, foregroundReady = true)
        scope.runCurrent()
        assertEquals(listOf("p1"), started)

        prefetcher.markForegroundPending(0)
        releases.getValue("p1").complete(Unit)
        scope.runCurrent()
        assertEquals(listOf("p1"), started)

        prefetcher.markForegroundReady(0)
        scope.runCurrent()
        assertEquals(listOf("p1", "p2"), started)
    }

    @Test
    fun `inactive viewer and zero window do not dispatch`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val started = mutableListOf<String>()
        val prefetcher =
            ViewerImagePrefetcher(
                scope = scope,
                pageCount = 10,
                preloadAhead = 0,
                maxConcurrent = 10,
                urlAt = { "p$it" },
                prefetch = { started += it },
            )

        prefetcher.updateCurrentPage(0, foregroundReady = true)
        scope.runCurrent()
        assertTrue(started.isEmpty())

        prefetcher.setActive(true)
        scope.runCurrent()
        assertTrue(started.isEmpty())
    }
}
