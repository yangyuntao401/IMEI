package com.immersion.learn

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder

/** Streams mono 16 kHz audio in 100 ms frames. */
class AudioDecoder {
    suspend fun decode(context: Context, uri: Uri, startMs: Long = 0, onChunk: (Long, FloatArray) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("视频中没有可解码的音轨")
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var outputFormat = codec.outputFormat
            var inputDone = false
            var outputDone = false
            val info = MediaCodec.BufferInfo()
            val resampler = MonoResampler(onChunk)
            var lastProgress = System.nanoTime()
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (System.nanoTime() - lastProgress > 30_000_000_000L) error("音频解码超时")
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        lastProgress = System.nanoTime()
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = codec.outputFormat
                        lastProgress = System.nanoTime()
                    }
                    else -> if (index >= 0) {
                        val buffer = codec.getOutputBuffer(index)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            buffer.order(ByteOrder.LITTLE_ENDIAN)
                            val rate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            val bytes = when (encoding) {
                                AudioFormat.ENCODING_PCM_16BIT -> 2
                                AudioFormat.ENCODING_PCM_FLOAT -> 4
                                AudioFormat.ENCODING_PCM_8BIT -> 1
                                else -> error("不支持的 PCM 格式 $encoding")
                            }
                            resampler.begin(info.presentationTimeUs, rate)
                            while (buffer.remaining() >= bytes * channels) {
                                var sum = 0f
                                repeat(channels) {
                                    sum += when (encoding) {
                                        AudioFormat.ENCODING_PCM_16BIT -> buffer.short / 32768f
                                        AudioFormat.ENCODING_PCM_FLOAT -> buffer.float
                                        else -> ((buffer.get().toInt() and 255) - 128) / 128f
                                    }
                                }
                                resampler.frame(sum / channels)
                            }
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(index, false)
                        lastProgress = System.nanoTime()
                    }
                }
            }
            resampler.finish()
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            codec?.release()
            extractor.release()
        }
    }
}

private class MonoResampler(private val emit: (Long, FloatArray) -> Unit) {
    private val chunk = FloatArray(1_600)
    private var count = 0
    private var emitted = 0L
    private var rate = 0
    private var originMs = 0L
    private var frameIndex = 0L
    private var next = 0.0
    private var previous = 0f

    fun begin(pts: Long, sampleRate: Int) {
        require(sampleRate > 0)
        if (rate == 0) {
            rate = sampleRate
            originMs = (pts / 1000).coerceAtLeast(0)
        } else require(rate == sampleRate) { "音频采样率发生变化" }
    }

    fun frame(value: Float) {
        if (frameIndex == 0L) {
            append(value)
            next = rate / 16_000.0
        } else {
            while (next <= frameIndex) {
                val fraction = (next - (frameIndex - 1)).toFloat()
                append(previous + (value - previous) * fraction)
                next += rate / 16_000.0
            }
        }
        previous = value
        frameIndex++
    }

    private fun append(value: Float) {
        chunk[count++] = value.coerceIn(-1f, 1f)
        if (count == chunk.size) flush()
    }

    private fun flush() {
        if (count == 0) return
        emit(originMs + emitted * 1000 / 16_000, chunk.copyOf(count))
        emitted += count
        count = 0
    }

    fun finish() = flush()
}
