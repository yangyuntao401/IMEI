package com.immersion.learn.translation

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.immersion.learn.AppPreferences
import com.immersion.learn.EngineType
import com.immersion.learn.MnnLlm
import com.immersion.learn.SubtitleCue
import com.immersion.learn.download.ModelCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 三档翻译引擎路由 + 隔离 LRU 缓存 + 优先级后台预翻译队列。
 *
 * 优先级（与 immersionlearn.md 一致）：
 * 0 = anchorIdx 当前句，1 = anchorIdx+1，2 = anchorIdx+2，其余按距离 anchorIdx 由近及远低优补齐。
 * 模型未下载/加载异常静默降级 ML Kit；连续 3 分钟无交互自动释放 MNN native 内存。
 */
class TranslationManager(
    context: Context,
    private val prefs: AppPreferences
) {
    private val appContext = context.applicationContext
    private val engines: Map<EngineType, TranslationEngine> = mapOf(
        EngineType.ML_KIT to MlKitEngine(appContext, prefs),
        EngineType.QWEN_05B to MnnEngine(appContext, EngineType.QWEN_05B, prefs),
        EngineType.QWEN_15B to MnnEngine(appContext, EngineType.QWEN_15B, prefs)
    )
    private val cache = LruCache<String, String>(CACHE_SIZE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val lastUse = AtomicLong(SystemClock.elapsedRealtime())

    /** 每写入一条新译文自增；UI/服务据此同步右上角已翻译句数与译文。 */
    private val _cacheVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val cacheVersion: kotlinx.coroutines.flow.StateFlow<Int> = _cacheVersion

    private val queueLock = Any()
    private val queue = PriorityBlockingQueue<PrefetchTask>(
        32,
        Comparator { a, b ->
            val byPriority = a.priority.compareTo(b.priority)
            if (byPriority != 0) byPriority else a.seq.compareTo(b.seq)
        }
    )
    private val pushedPriority = ConcurrentHashMap<String, Int>()
    private val seqGen = AtomicLong(0L)
    private var backgroundEngine: EngineType? = null
    private var backgroundCuesId: Int = 0
    private var backgroundAnchor: Int = -1
    private var prefetchWorker: Job? = null

    private data class PrefetchTask(
        val engine: EngineType,
        val cues: List<SubtitleCue>,
        val index: Int,
        val priority: Int,
        val seq: Long
    )

    private val idleWatchdog = scope.launch {
        while (isActive) {
            delay(IDLE_CHECK_MS)
            val idle = SystemClock.elapsedRealtime() - lastUse.get()
            if (idle >= MNN_IDLE_RELEASE_MS) {
                runCatching { MnnLlm.release() }
            }
        }
    }

    /** 用户选择但模型尚未就绪时，静默降级回 ML Kit。 */
    fun activeEngine(): EngineType {
        val requested = prefs.activeEngine
        if (requested == EngineType.ML_KIT) return EngineType.ML_KIT
        return if (ModelCatalog.isReady(appContext, requested)) requested else EngineType.ML_KIT
    }

    fun isEngineReady(type: EngineType): Boolean = ModelCatalog.isReady(appContext, type)

    fun cached(
        engine: EngineType,
        prevEn: String?,
        currentEn: String,
        nextEn: String?
    ): String? = synchronized(cache) { cache.get(cacheKey(engine, prevEn, currentEn, nextEn)) }

    fun cachedAt(engine: EngineType, cues: List<SubtitleCue>, index: Int): String? {
        val cue = cues.getOrNull(index) ?: return null
        return cached(
            engine,
            cues.getOrNull(index - 1)?.enText,
            cue.enText,
            cues.getOrNull(index + 1)?.enText
        )
    }

    fun cachedCount(engine: EngineType, cues: List<SubtitleCue>): Int {
        var count = 0
        for (i in cues.indices) {
            if (cachedAt(engine, cues, i) != null) count++
        }
        return count
    }

    fun requestAt(engine: EngineType, cues: List<SubtitleCue>, index: Int): Deferred<String?> {
        val cue = cues.getOrNull(index) ?: return scope.async { null }
        return request(
            engine,
            cues.getOrNull(index - 1)?.enText,
            cue.enText,
            cues.getOrNull(index + 1)?.enText
        )
    }

    fun request(
        engine: EngineType,
        prevEn: String?,
        currentEn: String,
        nextEn: String?
    ): Deferred<String?> {
        val key = cacheKey(engine, prevEn, currentEn, nextEn)
        synchronized(cache) { cache.get(key) }?.let { value ->
            lastUse.set(SystemClock.elapsedRealtime())
            return scope.async { value }
        }
        inFlight[key]?.let { return it }
        val deferred = scope.async(start = CoroutineStart.LAZY) {
            try {
                val result = translateInternal(engine, prevEn, currentEn, nextEn)
                if (!result.isNullOrBlank()) {
                    synchronized(cache) { cache.put(key, result) }
                    _cacheVersion.value = _cacheVersion.value + 1
                }
                result
            } finally {
                inFlight.remove(key)
            }
        }
        val existing = inFlight.putIfAbsent(key, deferred)
        if (existing != null) {
            deferred.cancel()
            return existing
        }
        deferred.start()
        return deferred
    }

    private suspend fun translateInternal(
        engine: EngineType,
        prevEn: String?,
        currentEn: String,
        nextEn: String?
    ): String? {
        lastUse.set(SystemClock.elapsedRealtime())
        val request = TranslationRequest(prevEn, currentEn, nextEn)
        val primary = engines[engine] ?: engines.getValue(EngineType.ML_KIT)
        val primaryResult = runCatching { primary.translate(request) }.getOrNull()
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (primaryResult != null) return primaryResult
        if (engine != EngineType.ML_KIT) {
            val fallback = runCatching { engines.getValue(EngineType.ML_KIT).translate(request) }
                .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            if (fallback != null) return fallback
        }
        return null
    }

    /**
     * 启动/更新后台预翻译调度。首次或引擎/字幕轨变化时铺满全轨任务，
     * 之后仅把当前句与后两句提升到最高优先级插队。
     */
    fun startPrefetch(engine: EngineType, cues: List<SubtitleCue>, anchorIdx: Int) {
        if (cues.isEmpty() || anchorIdx !in cues.indices) return
        val cuesId = System.identityHashCode(cues)
        synchronized(queueLock) {
            val changed = backgroundEngine != engine || backgroundCuesId != cuesId
            val anchorChanged = backgroundAnchor != anchorIdx
            if (changed || anchorChanged) {
                queue.clear()
                pushedPriority.clear()
                backgroundEngine = engine
                backgroundCuesId = cuesId
                backgroundAnchor = anchorIdx
                for (i in cues.indices) {
                    val priority = when (i - anchorIdx) {
                        0 -> 0
                        1 -> 1
                        2 -> 2
                        else -> 3 + kotlin.math.abs(i - anchorIdx)
                    }
                    enqueueLocked(PrefetchTask(engine, cues, i, priority, seqGen.incrementAndGet()))
                }
            } else {
                for (offset in 0..2) {
                    val i = anchorIdx + offset
                    if (i !in cues.indices) break
                    enqueueLocked(PrefetchTask(engine, cues, i, offset, seqGen.incrementAndGet()))
                }
            }
            ensureWorkerLocked()
        }
    }

    private fun enqueueLocked(task: PrefetchTask) {
        if (task.index !in task.cues.indices) return
        val key = taskKey(task.engine, task.cues, task.index)
        if (cachedAt(task.engine, task.cues, task.index) != null) return
        val existing = pushedPriority[key]
        if (existing != null && existing <= task.priority) return
        pushedPriority[key] = task.priority
        queue.offer(task)
    }

    private fun ensureWorkerLocked() {
        if (prefetchWorker?.isActive == true) return
        prefetchWorker = scope.launch {
            while (isActive) {
                val task = try {
                    queue.poll(150L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    null
                } ?: continue
                val key = taskKey(task.engine, task.cues, task.index)
                val currentPriority = pushedPriority[key]
                if (currentPriority != null && currentPriority != task.priority) {
                    // 该句已被更高优先级的新任务取代
                    continue
                }
                pushedPriority.remove(key)
                if (task.index !in task.cues.indices) continue
                if (cachedAt(task.engine, task.cues, task.index) != null) continue
                runCatching { requestAt(task.engine, task.cues, task.index).await() }
            }
        }
    }

    /** 等待指定句完成翻译（含超时保护），用于中段分享时前两句优先缓冲。 */
    suspend fun awaitAt(
        engine: EngineType,
        cues: List<SubtitleCue>,
        index: Int,
        timeoutMs: Long
    ): Boolean {
        if (index !in cues.indices) return true
        if (cachedAt(engine, cues, index) != null) return true
        return try {
            withTimeoutOrNull(timeoutMs) {
                requestAt(engine, cues, index).await()
                true
            } ?: (cachedAt(engine, cues, index) != null)
        } catch (_: Throwable) {
            false
        }
    }

    fun onEngineChanged() {
        synchronized(queueLock) {
            queue.clear()
            pushedPriority.clear()
            backgroundEngine = null
            backgroundCuesId = 0
            backgroundAnchor = -1
        }
        lastUse.set(SystemClock.elapsedRealtime())
        scope.launch { runCatching { MnnLlm.release() } }
    }

    fun release() {
        synchronized(queueLock) {
            queue.clear()
            pushedPriority.clear()
            prefetchWorker?.cancel()
            prefetchWorker = null
        }
        idleWatchdog.cancel()
        inFlight.values.forEach { runCatching { it.cancel() } }
        inFlight.clear()
        // Session translations are cache, not user data: do not keep them
        // in memory after the study session ends.
        synchronized(cache) { cache.evictAll() }
        scope.cancel()
        runCatching { engines.getValue(EngineType.ML_KIT).release() }
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { MnnLlm.release() }
        }
    }

    private fun cacheKey(engine: EngineType, prev: String?, current: String, next: String?): String =
        "${prefs.sourceLanguage.code}>${prefs.targetLanguage.code}|${engine.storageKey}|${prev.orEmpty()}|${current}|${next.orEmpty()}"

    private fun taskKey(engine: EngineType, cues: List<SubtitleCue>, index: Int): String =
        "${engine.storageKey}#${System.identityHashCode(cues)}#$index"

    companion object {
        private const val CACHE_SIZE = 192
        private const val IDLE_CHECK_MS = 30_000L
        private const val MNN_IDLE_RELEASE_MS = 180_000L
    }
}