package com.immersion.learn

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** Captures only Android-permitted media playback. Audio stays on the device. */
class PlaybackCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val finals = Channel<Sentence>(8, BufferOverflow.DROP_OLDEST)
    private val partials = Channel<Sentence>(Channel.CONFLATED)
    private val warmup = Channel<Unit>(Channel.CONFLATED)
    private val cache = ConcurrentHashMap<String, String>()
    private var projection: MediaProjection? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var latest: Sentence? = null
    @Volatile private var ending = false
    private var partialJob: Job? = null
    private val delivery = CaptionDeliveryQueue()
    private val displayed get() = delivery.displayed
    @Volatile private var pausedAudio = false
    private var mediaPaused = false
    private var sawPlayingMedia = false
    private var studySentence: Sentence? = null
    private var studyPauseObserved = false
    private val displayPaused get() = pausedAudio || mediaPaused

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        try {
            startForeground(43, notification())
            val data = intent?.getParcelableExtra<Intent>(DATA)
            if (intent == null || intent.getIntExtra(CODE, Activity.RESULT_CANCELED) != Activity.RESULT_OK ||
                data == null || !FloatingSession.state.value.let { it.running && it.learning }) {
                fail("音频授权已取消")
                return START_NOT_STICKY
            }
            val media = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, data)
            projection = media
            media.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!ending) fail("系统已停止音频授权")
                }
            }, Handler(Looper.getMainLooper()))
            FloatingSession.update { it.copy(capturing = true, status = "正在加载识别模型") }
            FloatingCaptions.publish(FloatingCaption(message = "正在加载识别模型…"))
            startTranslations()
            scope.launch(Dispatchers.IO) { capture(media) }
        } catch (_: Exception) {
            fail("音频捕获启动失败，请重新授权")
        }
        return START_NOT_STICKY
    }

    private suspend fun capture(media: MediaProjection) {
        try {
            StreamingSpeechModel(this).use { model ->
                currentCoroutineContext().ensureActive()
                val config = AudioPlaybackCaptureConfiguration.Builder(media)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
                val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT)
                check(minimum > 0) { "不支持 16 kHz 音频输入" }
                val audio = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(minimum * 2, 6400)).build()
                recorder = audio
                try {
                    StreamingSpeechEngine(model, "capture",
                        studyMode = { FloatingSession.state.value.autoPause }) { sentence ->
                        latest = sentence
                        scope.launch { handleSentence(sentence) }
                    }.use { engine ->
                        MediaBridge.beginCapture(true)
                        audio.startRecording()
                        CaptionTrace.event("capture.start")
                        check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                        FloatingSession.update { it.copy(status = null) }
                        FloatingCaptions.publish(FloatingCaption(message = "正在监听媒体音频…"))
                        val buffer = ShortArray(1600)
                        var samples = 0L
                        var silentSamples = 0L
                        var silenceReported = false
                        var captureEpoch = MediaBridge.captureEpoch()
                        while (currentCoroutineContext().isActive && !ending) {
                            val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                            if (count < 0) error("音频读取失败 $count")
                            if (count == 0) continue
                            MediaBridge.markAudio(samples * 1000 / 16000)
                            val currentEpoch = MediaBridge.captureEpoch()
                            if (currentEpoch != captureEpoch) {
                                engine.resetAfterSeek()
                                captureEpoch = currentEpoch
                            }
                            var energy = 0.0
                            val floats = FloatArray(count) { i ->
                                val value = buffer[i] / 32768f
                                energy += value * value
                                value
                            }
                            if (sqrt(energy / count) < 0.001) silentSamples += count else {
                                silentSamples = 0
                                val resumed = pausedAudio
                                pausedAudio = false
                                if (resumed) {
                                    CaptionTrace.event("audio.resume", "audio_ms" to (samples * 1000 / 16000))
                                    scope.launch { drainDisplay() }
                                }
                                if (silenceReported) {
                                    silenceReported = false
                                    scope.launch {
                                        if (displayed == null && FloatingCaptions.state.value.english.isBlank())
                                            FloatingCaptions.publish(FloatingCaption(message = "正在监听媒体音频…"))
                                    }
                                }
                            }
                            if (silentSamples >= 9600 && !pausedAudio) {
                                pausedAudio = true
                                CaptionTrace.event("audio.silence", "audio_ms" to (samples * 1000 / 16000),
                                    "silence_ms" to (silentSamples * 1000 / 16000))
                            }
                            if (silentSamples >= 16000 * 8L && !silenceReported) {
                                silenceReported = true
                                latest = null
                                scope.launch {
                                    if (displayed == null && FloatingCaptions.state.value.english.isBlank())
                                        FloatingCaptions.publish(FloatingCaption(message =
                                            "未检测到媒体声音，请播放视频；应用也可能禁止捕获"))
                                }
                            }
                            engine.accept(samples * 1000 / 16000, floats)
                            samples += count
                        }
                    }
                } finally {
                    CaptionTrace.event("capture.stop")
                    MediaBridge.beginCapture(false)
                    recorder = null
                    runCatching { audio.stop() }
                    audio.release()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            withContext(Dispatchers.Main.immediate) { if (!ending) fail("音频捕获失败，请检查授权并重试") }
        } catch (e: LinkageError) {
            withContext(Dispatchers.Main.immediate) { if (!ending) fail("识别引擎加载失败") }
        }
    }

    // All presentation state is updated on the main thread.
    private fun handleSentence(sentence: Sentence) {
        if (ending) return
        if (FloatingSession.state.value.autoPause && studySentence != null) return
        CaptionTrace.event("capture.received", "text" to sentence.text, "start_ms" to sentence.start,
            "end_ms" to sentence.end, "final" to sentence.finalized,
            "media_position_ms" to MediaBridge.tracePosition(), "paused_audio" to pausedAudio,
            "media_paused" to mediaPaused,
            "bilingual" to FloatingSession.state.value.bilingual)
        if (MediaBridge.onSentence(sentence)) {
            if (FloatingSession.state.value.autoPause) {
                studySentence = sentence
                studyPauseObserved = false
            }
            FloatingSession.update { it.copy(status = "已逐句暂停") }
        }
        if (!FloatingSession.state.value.bilingual) {
            if (sentence.finalized) {
                offerDisplay(CaptionPacket(sentence))
            } else schedulePartial(sentence, translate = false)
            return
        }
        // Study mode waits for the confirmed sentence before translating it.
        if (FloatingSession.state.value.autoPause && !sentence.finalized) return
        if (displayed == null && !FloatingCaptions.state.value.preparing) {
            FloatingCaptions.publish(FloatingCaption(english = sentence.text, preparing = true))
        }
        cache[sentence.text]?.let { offerPair(sentence, it); return }
        if (sentence.finalized) {
            partialJob?.cancel()
            finals.trySend(sentence)
        } else schedulePartial(sentence, translate = true)
    }

    private fun schedulePartial(sentence: Sentence, translate: Boolean) {
        if (partialJob?.isActive == true) return
        partialJob = scope.launch {
            delay(250)
            latest?.takeIf { kotlin.math.abs(it.start - sentence.start) <= 250 && !it.finalized &&
                it.text.split(' ').size >= 3 && !displayPaused }?.let {
                if (translate) partials.trySend(it)
                else offerDisplay(CaptionPacket(it))
            }
        }
    }

    private fun offerPair(sentence: Sentence, chinese: String) {
        if (ending || !FloatingSession.state.value.bilingual) return
        studySentence?.let {
            if (sentence.start != it.start || sentence.text != it.text) return
        }
        val newest = latest
        if (!FloatingSession.state.value.autoPause && newest != null && newest.start > sentence.start + 250 &&
            newest.end > sentence.end + 1200) return
        if (!sentence.finalized) {
            if (newest == null) return
            if (displayPaused || newest.finalized || newest.start > sentence.start + 250) return
        }
        offerDisplay(CaptionPacket(sentence, chinese))
    }

    private fun offerDisplay(packet: CaptionPacket) {
        delivery.offer(packet)
        CaptionTrace.event("display.queued", "text" to packet.sentence.text,
            "start_ms" to packet.sentence.start, "final" to packet.sentence.finalized,
            "paused_audio" to pausedAudio, "media_paused" to mediaPaused)
        drainDisplay()
    }

    private fun drainDisplay() {
        val now = SystemClock.elapsedRealtime()
        delivery.poll(now, displayPaused, FloatingSession.state.value.autoPause)?.let { packet ->
            FloatingCaptions.publish(FloatingCaption(packet.sentence.text, packet.chinese,
                provisional = !packet.sentence.finalized))
        }
    }

    private fun startTranslations() {
        scope.launch {
            MediaBridge.state.collect { media ->
                if (!media.available) sawPlayingMedia = false
                if (media.available && media.playing) sawPlayingMedia = true
                val paused = media.available && sawPlayingMedia && !media.playing
                if (studySentence != null && paused) studyPauseObserved = true
                if (studyPauseObserved && media.playing) {
                    studySentence = null
                    studyPauseObserved = false
                }
                if (paused != mediaPaused) {
                    mediaPaused = paused
                    CaptionTrace.event("media.pause_state", "paused" to paused)
                    if (!paused) drainDisplay()
                }
            }
        }
        scope.launch {
            FloatingSession.state.map { it.bilingual }.distinctUntilChanged().collect { bilingual ->
                partialJob?.cancel()
                val previous = displayed
                delivery.reset()
                if (bilingual) warmup.trySend(Unit)
                if (!FloatingSession.state.value.autoPause) {
                    studySentence = null
                    studyPauseObserved = false
                }
                (latest ?: previous)?.let { handleSentence(it) }
            }
        }
        scope.launch(Dispatchers.IO) {
            val translator = Translation.getClient(TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.CHINESE).build())
            var ready = false
            try {
                while (isActive) {
                    // Final sentences take priority over provisional translations.
                    val sentence = finals.tryReceive().getOrNull() ?: select<Sentence?> {
                        finals.onReceive { it }
                        warmup.onReceive { null }
                        partials.onReceive { it }
                    }
                    if (!FloatingSession.state.value.bilingual) continue
                    try {
                        if (!ready) {
                            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                            ready = true
                        }
                        if (sentence == null) continue
                        val text = sentence.text
                        val translationStart = SystemClock.elapsedRealtime()
                        CaptionTrace.event("translation.request", "text" to text, "start_ms" to sentence.start,
                            "final" to sentence.finalized)
                        val address = TranslationPhrases.extract(text)
                        val result = cache[text] ?: when {
                            address == null -> translator.translate(text).await()
                            address.remainder.isBlank() -> address.prefix + "。"
                            else -> address.prefix + "，" + translator.translate(
                                address.remainder.replaceFirstChar { it.uppercaseChar() }).await()
                        }
                        if (cache.size >= 128) cache.clear()
                        cache[text] = result
                        CaptionTrace.event("translation.ready", "text" to text, "chinese" to result,
                            "start_ms" to sentence.start, "final" to sentence.finalized,
                            "duration_ms" to (SystemClock.elapsedRealtime() - translationStart))
                        scope.launch { offerPair(sentence, result) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        CaptionTrace.event("translation.error", "text" to sentence?.text,
                            "error" to e.toString())
                        scope.launch {
                            if (displayed == null && FloatingSession.state.value.bilingual)
                                FloatingCaptions.publish(FloatingCaption(message = "翻译模型未就绪，请检查网络或切换英文后重试"))
                        }
                    }
                }
            } finally { translator.close() }
        }
    }

    private fun fail(message: String) {
        FloatingSession.update { if (it.running) it.copy(learning = false, capturing = false, status = message) else it }
        FloatingCaptions.clear()
        stopSelf()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("playback_capture", "媒体音频学习",
            NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2, Intent(this, PlaybackCaptureService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "playback_capture")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("英语精听正在捕获媒体音频")
            .setContentText("音频仅在本机识别，点击停止可结束学习").setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build()).build()
    }

    override fun onDestroy() {
        ending = true
        runCatching { recorder?.stop() }
        runCatching { projection?.stop() }
        scope.cancel()
        finals.close()
        partials.close()
        warmup.close()
        FloatingCaptions.clear()
        FloatingSession.update { if (it.running) it.copy(learning = false, capturing = false) else it }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CODE = "projection_code"
        private const val DATA = "projection_data"
        private const val STOP = "com.immersion.learn.STOP_CAPTURE"
        fun start(context: Context, code: Int, data: Intent) {
            context.startForegroundService(Intent(context, PlaybackCaptureService::class.java)
                .putExtra(CODE, code).putExtra(DATA, data))
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackCaptureService::class.java))
        }
    }
}
