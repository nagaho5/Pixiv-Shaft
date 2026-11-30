package ceui.pixiv.imageloader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.util.ArrayDeque
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 普通 Pixiv 二级大图的主动原图预取调度器。
 *
 * [preloadAhead] 只是候选窗口，真正同时占用后台下载槽位的最多只有 [maxConcurrent] 个 worker。
 * 快速翻页时只替换尚未开始的候选窗口；worker 已经启动的共享 ImageLoadTask 不被强杀，完成后自动
 * 从最新窗口继续取最近页。这样不会为了取消预取而误伤正在被大图页/保存/AI 复用的共享任务。
 *
 * 当前可见页不走这里：宿主仍使用 FragmentImageDetail 的原加载链。宿主在当前页原图 settled、
 * 且 ViewPager 停稳后才把 [foregroundReady] 打开，避免当前页尚未完成时继续派发新的后台请求。
 *
 * 调度语义由 JVM 单测覆盖；本类本身不持有任何 Android View。
 */
internal class ViewerImagePrefetcher(
    private val scope: CoroutineScope,
    private val pageCount: Int,
    preloadAhead: Int,
    maxConcurrent: Int,
    private val urlAt: (Int) -> String?,
    private val prefetch: suspend (String) -> Unit,
) {
    private data class Target(
        val generation: Long,
        val page: Int,
        val url: String,
    )

    private val preloadAhead = preloadAhead.coerceIn(0, 50)
    private val workerCount = maxConcurrent.coerceIn(1, 10)
    private val lock = Any()
    // StateFlow 的每次版本变化会唤醒所有等待 worker；Channel(CONFLATED) 只会唤醒一个，
    // 并发设成 5 时会退化成单 worker，不能用。
    private val wakeVersion = MutableStateFlow(0L)
    private val pending = ArrayDeque<Target>()

    private var generation = 0L
    private var active = false
    private var foregroundReady = false
    private var currentPage = -1

    init {
        repeat(workerCount) {
            scope.launch { workerLoop() }
        }
    }

    fun setActive(active: Boolean) {
        synchronized(lock) {
            this.active = active
        }
        wake()
    }

    /** ViewPager 开始拖动/settling 后停止派发新任务；已启动 worker 继续等自己的共享任务结束。 */
    fun onPageScrolling() {
        synchronized(lock) {
            foregroundReady = false
        }
        wake()
    }

    /**
     * ViewPager 进入 IDLE 后替换候选窗口。旧窗口里尚未启动的 Target 直接丢弃，
     * 已经在 worker 中运行的任务不受影响。
     */
    fun updateCurrentPage(
        page: Int,
        foregroundReady: Boolean,
    ) {
        synchronized(lock) {
            generation += 1
            currentPage = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            this.foregroundReady = foregroundReady
            pending.clear()

            if (pageCount <= 1 || preloadAhead <= 0 || currentPage < 0) {
                return@synchronized
            }
            val end = (currentPage + preloadAhead).coerceAtMost(pageCount - 1)
            if (end <= currentPage) return@synchronized

            val currentGeneration = generation
            for (targetPage in (currentPage + 1)..end) {
                val url = urlAt(targetPage)?.takeIf { it.isNotBlank() } ?: continue
                pending.addLast(Target(currentGeneration, targetPage, url))
            }
        }
        wake()
    }

    /** 当前页开始/重新开始取原图时关闸；重试期间也不能继续派发新的后台预取。 */
    fun markForegroundPending(page: Int) {
        synchronized(lock) {
            if (page != currentPage) return
            foregroundReady = false
        }
        wake()
    }

    /** 相邻页可能在真正选中前就完成；只给当前页打开前台门控，旧页的晚到回调不影响新窗口。 */
    fun markForegroundReady(page: Int) {
        synchronized(lock) {
            if (page != currentPage) return
            foregroundReady = true
        }
        wake()
    }

    private suspend fun workerLoop() {
        while (true) {
            // 先记版本再看队列，避免“检查为空 -> 恰好收到 wake -> 才开始等待”造成丢唤醒。
            val observedVersion = wakeVersion.value
            val target =
                synchronized(lock) {
                    if (!active || !foregroundReady || pending.isEmpty()) {
                        null
                    } else {
                        pending.removeFirst()
                    }
                }
            if (target == null) {
                wakeVersion.first { it != observedVersion }
                continue
            }

            val stillCurrent =
                synchronized(lock) {
                    target.generation == generation
                }
            if (!stillCurrent) continue

            try {
                prefetch(target.url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // 单页失败只释放这个 worker，继续后面的页；ImageLoadTask 自己负责失败状态与显式重试语义。
                Timber.w(error, "[ViewerPrefetch] page=%d failed", target.page)
            }
        }
    }

    private fun wake() {
        synchronized(lock) {
            wakeVersion.value = wakeVersion.value + 1L
        }
    }
}
