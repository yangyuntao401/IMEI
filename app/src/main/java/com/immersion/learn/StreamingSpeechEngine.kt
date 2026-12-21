package com.immersion.learn

import android.content.Context
import com.k2fsa.sherpa.onnx.*
import java.util.Locale
import kotlin.math.roundToLong

/** The model is loaded once and shared by sequential playback streams. */
class StreamingSpeechModel(context: Context, enableEndpoints: Boolean = true) : AutoCloseable {
    val recognizer: OnlineRecognizer
    val punctuation: OnlinePunctuation
    val speaker: SpeakerEmbeddingExtractor?
    init {
        val config = OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "encoder.onnx",
                    decoder = "decoder.onnx",
                    joiner = "joiner.onnx"
                ),
                tokens = "tokens.txt",
                numThreads = 2,
                provider = "cpu"
            ),
            decodingMethod = "modified_beam_search",
            maxActivePaths = 4,
            enableEndpoint = enableEndpoints,
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 1.5f, 0f),
                rule2 = EndpointRule(true, 0.75f, 0f),
                rule3 = EndpointRule(false, 0f, 20f)
            )
        )
        recognizer = OnlineRecognizer(assetManager = context.assets, config = config)
        punctuation = OnlinePunctuation(assetManager = context.assets, config = OnlinePunctuationConfig(
            model = OnlinePunctuationModelConfig(cnnBilstm = "punctuation.onnx",
                bpeVocab = "punctuation-bpe.vocab", numThreads = 1)
        ))
        speaker = runCatching {
            SpeakerEmbeddingExtractor(context.assets, SpeakerEmbeddingExtractorConfig(
                model = "speaker.onnx", numThreads = 1))
        }.getOrNull()
    }
    override fun close() {
        speaker?.release()
        punctuation.release()
        recognizer.release()
    }
}

/** One stream per decoding job. Calls are serialized by the owner. */
class StreamingSpeechEngine(model: StreamingSpeechModel, private val source: String = "local",
    private val studyMode: () -> Boolean = { false },
    private val publish: (Sentence) -> Unit) : AutoCloseable {
    private val recognizer = model.recognizer
    private val punctuation = model.punctuation
    private var stream: OnlineStream = recognizer.createStream()
    private var streamStart = -1L
    private var decodedMs = 0L
    private var segmentOffset = 0L
    private var lastText = ""
    private var pending: Sentence? = null
    private var committedWords = 0
    private var committedPrefix = emptyList<String>()
    private val cutProbe = StableSpeechCut()
    private val speakerExtractor = model.speaker
    private var speakers = speakerExtractor?.let { SpeakerChangeDetector(it) }

    /** Discard audio from before a seek while retaining the loaded models. */
    fun resetAfterSeek() {
        stream.release()
        stream = recognizer.createStream()
        streamStart = -1
        decodedMs = 0
        segmentOffset = 0
        lastText = ""
        pending = null
        committedWords = 0
        committedPrefix = emptyList()
        cutProbe.reset()
        speakers = speakerExtractor?.let { SpeakerChangeDetector(it) }
    }

    fun accept(offset: Long, samples: FloatArray) {
        if (streamStart < 0) streamStart = offset
        speakers?.accept(offset, samples)
        stream.acceptWaveform(samples, 16_000)
        val end = offset + samples.size * 1000L / 16_000
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
            // The bundled Zipformer has a 32-frame decode shift at 10 ms/frame.
            decodedMs += 320
            if (recognizer.isEndpoint(stream)) {
                emit(end, true)
                recognizer.reset(stream)
                segmentOffset = decodedMs
                lastText = ""
                committedWords = 0
                committedPrefix = emptyList()
                cutProbe.reset()
            }
        }
        emit(end, false)
    }

    private fun emit(end: Long, finalized: Boolean) {
        val result = recognizer.getResult(stream)
        val raw = result.text.trim()
        if (raw.isEmpty()) {
            pending?.let { if (streamStart + decodedMs > it.end + pendingGap(it)) flushPending() }
            return
        }
        if (!finalized && raw == lastText) return
        lastText = raw
        if (CaptionTrace.enabled) CaptionTrace.event("asr.raw", "source" to source, "raw" to raw, "final" to finalized,
            "audio_end_ms" to end, "stream_start_ms" to streamStart, "decoded_ms" to decodedMs,
            "segment_offset_ms" to segmentOffset, "committed_words" to committedWords,
            "tokens" to result.tokens.joinToString(" "),
            "token_times_ms" to result.timestamps.joinToString(",") { (it * 1000).roundToLong().toString() })
        val rawWords = raw.lowercase(Locale.US).split(Regex("""\s+"""))
        if (committedPrefix.isNotEmpty()) {
            committedWords = SentenceSegmenter.alignedPrefix(committedPrefix, rawWords)
            committedPrefix = rawWords.take(committedWords)
        }
        val tail = rawWords.drop(committedWords)
        if (tail.isEmpty()) return
        val base = streamStart + segmentOffset
        val tokenTimes = result.tokens.indices.filter { i -> i == 0 || result.tokens[i].startsWith("▁") ||
            result.tokens[i].startsWith(" ") }.mapNotNull { i ->
            result.timestamps.getOrNull(i)?.let { base + (it * 1000).roundToLong() }
        }
        val firstTime = tokenTimes.firstOrNull() ?: base
        val lastTime = result.timestamps.lastOrNull()?.let { base + (it * 1000).roundToLong() } ?: end
        fun wordTime(index: Int): Long = if (tokenTimes.size == rawWords.size)
            tokenTimes[index.coerceIn(0, tokenTimes.lastIndex)]
        else firstTime + (lastTime - firstTime).coerceAtLeast(0) * index / rawWords.size
        var start = wordTime(committedWords)
        if (pending?.let { start > it.end + pendingGap(it) } == true) flushPending()
        if (!finalized) {
            if (cutProbe.shouldProbe(decodedMs, tail.size)) {
                val restored = runCatching { punctuation.addPunctuation(tail.joinToString(" ")) }
                    .getOrDefault(tail.joinToString(" "))
                val tailEnd = (lastTime + 350).coerceAtMost(end).coerceAtLeast(start + 1)
                val times = tail.indices.map { wordTime(committedWords + it) }
                val parts = SentenceSegmenter.split(restored, start, tailEnd, times)
                val study = studyMode()
                val textCut = if (study && parts.size < 2) 0 else
                    SentenceSegmenter.streamingCut(parts, times, tail, start, tailEnd,
                        allowForcedCut = !study)
                val speakerCut = (speakers?.boundary(start, tailEnd, times) ?: 0)
                    .takeIf { SentenceSegmenter.allowsSpeakerCut(tail, it) } ?: 0
                val cut = if (speakerCut > 0 && (textCut == 0 || speakerCut < textCut))
                    speakerCut else textCut
                val count = cutProbe.confirm(tail, cut, decodedMs, if (study) 640 else 320)
                CaptionTrace.event("asr.cut_probe", "source" to source, "start_ms" to start,
                    "end_ms" to tailEnd, "text_cut" to textCut, "speaker_cut" to speakerCut,
                    "candidate" to cut, "confirmed" to count)
                if (count > 0) {
                    val boundaryTime = wordTime(committedWords + count)
                    val text = parts.firstOrNull()?.takeIf {
                        it.text.trim().split(Regex("""\s+""")).size == count
                    }?.text ?: tail.take(count).joinToString(" ").replaceFirstChar { it.uppercaseChar() } + "."
                    publishParts(mutableListOf(Sentence(text, start, (boundaryTime - 60).coerceAtLeast(start + 1), 0.0)), false)
                    committedWords += count
                    committedPrefix = rawWords.take(committedWords)
                    start = boundaryTime
                }
            }
            val remaining = rawWords.drop(committedWords).joinToString(" ")
                .replaceFirstChar { it.titlecase(Locale.US) }
            val prefix = pending
            if (remaining.isNotBlank()) send(Sentence(if (prefix == null) remaining else join(prefix.text, remaining),
                prefix?.start ?: start, (end + 200).coerceAtLeast(start + 1), 0.0, false))
            return
        }
        val text = tail.joinToString(" ").replaceFirstChar { it.titlecase(Locale.US) }
        val restored = runCatching { punctuation.addPunctuation(tail.joinToString(" ")) }
            .getOrDefault(text).trim().ifBlank { text }
        val punctuated = if (restored.lastOrNull() in listOf('.', '!', '?')) restored
            else restored.trimEnd(',', ';', ':') + "."
        val words = tail.indices.map { wordTime(committedWords + it) }
        val stop = (lastTime + 350).coerceAtMost(end).coerceAtLeast(start + 1)
        val parts = SentenceSegmenter.split(punctuated, start, stop, words).toMutableList()
        publishParts(parts, true)
    }

    private fun publishParts(parts: MutableList<Sentence>, allowPending: Boolean) {
        pending?.let { prefix ->
            if (parts.isNotEmpty()) {
                val firstPart = parts[0]
                parts[0] = firstPart.copy(text = join(prefix.text, firstPart.text), start = prefix.start)
                pending = null
            }
        }
        parts.forEachIndexed { index, part ->
            if (allowPending && index == parts.lastIndex && SentenceSegmenter.isUnfinished(part.text)) {
                pending = part
                send(part.copy(finalized = false))
            } else send(part)
        }
    }

    private fun pendingGap(sentence: Sentence) = if (SentenceSegmenter.isAddress(sentence.text)) 2400L else 1600L

    private fun send(sentence: Sentence) {
        CaptionTrace.event("asr.sentence", "source" to source, "text" to sentence.text,
            "start_ms" to sentence.start, "end_ms" to sentence.end, "final" to sentence.finalized)
        publish(sentence)
    }

    private fun join(first: String, second: String): String =
        first.trimEnd('.', ',', '!', '?', ' ') + (if (SentenceSegmenter.isAddress(first)) ", " else " ") +
            second.replaceFirstChar { if (it == 'I') it else it.lowercaseChar() }

    private fun flushPending() {
        pending?.let { send(it); pending = null }
    }

    fun finish(end: Long) {
        if (streamStart < 0) return
        stream.acceptWaveform(FloatArray(8_000), 16_000)
        stream.inputFinished()
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
            decodedMs += 320
        }
        emit(end, true)
        flushPending()
    }

    override fun close() {
        stream.release()
    }
}
