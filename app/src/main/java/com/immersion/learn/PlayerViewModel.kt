package com.immersion.learn

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlayerState(
    val captionRevision: Int = 0,
    val selected: Boolean = false,
    val preparing: Boolean = false,
    val playing: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val analyzing: Boolean = false,
    val progressMs: Long = 0,
    val sentences: List<Sentence> = emptyList(),
    val listening: Boolean = false,
    val current: Int = -1,
    val navigationIndex: Int = -1,
    val findingNext: Boolean = false,
    val message: String? = null
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    val player = ExoPlayer.Builder(application).build()
    private val mutable = MutableStateFlow(PlayerState())
    val state = mutable.asStateFlow()
    private val timeline = ListeningTimeline()
    private val modelScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val model = modelScope.async(start = CoroutineStart.LAZY) { StreamingSpeechModel(application) }
    private var analysis: Job? = null
    @Volatile private var generation = 0
    private var analysisStart = 0L
    private var autoplayRequested = false
    private var captionRevision = 0
    @Volatile private var nextAfter: Long? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                mutable.update { it.copy(message = "播放失败：${error.errorCodeName}") }
            }
        })
        viewModelScope.launch {
            while (isActive) {
                val position = player.currentPosition.coerceAtLeast(0)
                if (mutable.value.listening && player.isPlaying && timeline.shouldPause(position)) player.pause()
                val duration = player.duration.coerceAtLeast(0)
                val index = if (mutable.value.listening) timeline.current else timeline.indexAt(position)
                val navigation = if (mutable.value.listening && timeline.current >= 0) timeline.current
                    else timeline.navigationIndex(position)
                mutable.update { it.copy(position = position, duration = duration, playing = player.isPlaying,
                    current = index, navigationIndex = navigation) }
                delay(40)
            }
        }
    }

    fun select(uri: Uri) {
        lastUri = uri
        nextAfter = null
        autoplayRequested = true
        generation++
        analysis?.cancel()
        timeline.sentences = emptyList()
        timeline.armAt(0)
        mutable.value = PlayerState(selected = true, preparing = true, captionRevision = ++captionRevision)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        analyze(uri)
        val id = generation
        viewModelScope.launch {
            try {
                model.await()
                if (generation == id) {
                    mutable.update { it.copy(preparing = false) }
                    if (autoplayRequested) player.play()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (generation == id) mutable.update { it.copy(preparing = false) }
            } catch (_: LinkageError) {
                if (generation == id) mutable.update { it.copy(preparing = false) }
            }
        }
    }

    private fun analyze(uri: Uri, startMs: Long = 0) {
        val id = ++generation
        analysis?.cancel()
        analysisStart = startMs
        nextAfter = null
        timeline.sentences = emptyList()
        timeline.armAt(0)
        mutable.update { it.copy(analyzing = true, progressMs = startMs, sentences = emptyList(),
            current = -1, message = null) }
        analysis = viewModelScope.launch {
            try {
                val sentences = withContext(Dispatchers.IO) {
                    engineMutex.withLock {
                        val result = mutableListOf<Sentence>()
                        val engine = StreamingSpeechEngine(model.await(), studyMode = { true }) { sentence ->
                            if (result.lastOrNull()?.finalized == false) result[result.lastIndex] = sentence
                            else result.add(sentence)
                        }
                        try {
                            val work = currentCoroutineContext()
                            var lastPublished = emptyList<Sentence>()
                            var processed = startMs
                            var lastUpdate = startMs
                            fun publish() {
                                val snapshot = result.toList()
                                val progress = processed
                                viewModelScope.launch {
                                    if (generation == id && mutable.value.analyzing) {
                                        timeline.sentences = snapshot
                                        if (mutable.value.listening && timeline.current < 0)
                                            timeline.armAt(player.currentPosition)
                                        mutable.update { it.copy(sentences = snapshot, progressMs = progress) }
                                        nextAfter?.let { start ->
                                            val index = snapshot.indexOfFirst { it.start > start }
                                            if (index >= 0) {
                                                nextAfter = null
                                                mutable.update { it.copy(findingNext = false) }
                                                jump(index)
                                            }
                                        }
                                    }
                                }
                            }
                            AudioDecoder().decode(getApplication(), uri, startMs) { offset, samples ->
                                // Decode ahead of local playback to prepare complete bilingual captions.
                                while (offset > mutable.value.position + 15_000 && nextAfter == null) {
                                    work.ensureActive()
                                    Thread.sleep(80)
                                }
                                work.ensureActive()
                                engine.accept(offset, samples)
                                processed = offset + samples.size * 1000L / 16_000
                                if (result.lastOrNull() != lastPublished.lastOrNull() ||
                                    processed - lastUpdate >= 500) {
                                    publish()
                                    lastPublished = result.toList()
                                    lastUpdate = processed
                                }
                            }
                            engine.finish(processed)
                            publish()
                            result
                        } finally { engine.close() }
                    }
                }
                if (generation != id) return@launch
                timeline.sentences = sentences
                val missingNext = nextAfter != null
                nextAfter = null
                mutable.update { it.copy(analyzing = false, sentences = sentences,
                    findingNext = false, message = if (missingNext) "没有下一句" else if (sentences.isEmpty()) "未识别到英语语音" else null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == id) {
                    nextAfter = null
                    mutable.update { it.copy(analyzing = false, findingNext = false, message = "识别失败：" + (e.message ?: "未知错误")) }
                }
            } catch (e: LinkageError) {
                if (generation == id) mutable.update { it.copy(analyzing = false, message = "识别引擎加载失败：${e.message}") }
            }
        }
    }

    private var lastUri: Uri? = null
    fun retry() { lastUri?.let { analyze(it) } }
    fun togglePlay() {
        nextAfter = null
        mutable.update { it.copy(findingNext = false) }
        if (player.isPlaying) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0)
                if (mutable.value.listening) timeline.armAt(0)
            } else if (mutable.value.listening) {
                // Resume at the paused position. Repeating requires the separate repeat action.
                timeline.armAt(player.currentPosition)
            }
            player.play()
        }
    }
    fun setListening(enabled: Boolean) {
        if (enabled && timeline.sentences.isEmpty()) return
        if (enabled) {
            timeline.armAt(player.currentPosition)
            if (timeline.current < 0) timeline.select(0)?.let { player.seekTo(it.start) }
        }
        mutable.update { it.copy(listening = enabled) }
    }
    fun jump(index: Int) {
        val s = timeline.select(index) ?: return
        nextAfter = null
        player.seekTo(s.start)
        player.play()
        mutable.update { it.copy(current = index, findingNext = false, captionRevision = ++captionRevision) }
    }
    fun navigate(direction: Int) {
        val index = if (mutable.value.listening && timeline.current >= 0) timeline.current
            else timeline.navigationIndex(player.currentPosition)
        val target = if (index >= 0) index + direction else if (direction > 0) 0 else -1
        if (timeline.sentences.getOrNull(target) != null) {
            nextAfter = null
            mutable.update { it.copy(findingNext = false) }
            jump(target)
        } else if (direction > 0 && mutable.value.analyzing && index >= 0) {
            nextAfter = timeline.sentences[index].start
            player.pause()
            mutable.update { it.copy(findingNext = true, message = null) }
        }
    }
    fun repeatSentence() {
        val i = if (timeline.current >= 0 && mutable.value.listening) timeline.current else
            timeline.sentences.indexOfFirst { player.currentPosition >= it.start && player.currentPosition <= it.end }
        if (i >= 0) {
            mutable.update { it.copy(listening = true) }
            jump(i)
        }
    }
    fun seek(position: Long) {
        nextAfter = null
        mutable.update { it.copy(findingNext = false, captionRevision = ++captionRevision) }
        player.seekTo(position)
        if (position < analysisStart || position > mutable.value.progressMs + 8_000) {
            lastUri?.let { analyze(it, (position - 1_500).coerceAtLeast(0)) }
        }
        if (mutable.value.listening) timeline.armAt(position)
    }
    fun pause() {
        autoplayRequested = false
        nextAfter = null
        mutable.update { it.copy(findingNext = false) }
        player.pause()
    }
    override fun onCleared() {
        analysis?.cancel()
        if (!model.isActive && !model.isCompleted) {
            modelScope.cancel()
            player.release()
            super.onCleared()
            return
        }
        modelScope.launch {
            engineMutex.withLock { runCatching { model.await().close() } }
            modelScope.cancel()
        }
        player.release()
        super.onCleared()
    }
    companion object { private val engineMutex = Mutex() }
}
