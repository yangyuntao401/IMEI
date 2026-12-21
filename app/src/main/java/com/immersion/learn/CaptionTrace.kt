package com.immersion.learn

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Debug-only, device-local diagnostics. No audio samples are recorded. */
object CaptionTrace {
    private data class Event(val seq: Long, val elapsed: Long, val wall: Long,
        val stage: String, val fields: Map<String, Any?>)
    private val queue = Channel<Event>(4096)
    private val sequence = AtomicLong()
    @Volatile var enabled = false
        private set
    private var initialized = false

    @Synchronized fun initialize(context: Context) {
        if (!BuildConfig.DEBUG || initialized) return
        initialized = true
        val file = File(context.applicationContext.filesDir, "caption-trace.jsonl")
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var writer: java.io.BufferedWriter? = null
            var written = 0
            try {
                for (event in queue) {
                    if (writer != null && written % 128 == 0 && file.length() > 16_000_000) {
                        writer.close()
                        writer = null
                    }
                    if (writer == null) {
                        if (file.length() > 16_000_000) {
                            File(file.parentFile, "caption-trace.previous.jsonl").delete()
                            file.renameTo(File(file.parentFile, "caption-trace.previous.jsonl"))
                        }
                        writer = java.io.FileOutputStream(file, true).writer(Charsets.UTF_8).buffered(32 * 1024)
                    }
                    val json = JSONObject().apply {
                        put("seq", event.seq)
                        put("elapsed_ms", event.elapsed)
                        put("wall_ms", event.wall)
                        put("stage", event.stage)
                        event.fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
                    }.toString()
                    writer.write(json)
                    writer.newLine()
                    writer.flush()
                    written++
                    Log.i("CaptionTrace", json.take(3500))
                }
            } catch (e: Exception) {
                enabled = false
                Log.e("CaptionTrace", "Trace writer failed", e)
            } finally { writer?.close() }
        }
        enabled = true
        event("trace.start", "session" to System.currentTimeMillis())
    }

    fun setEnabled(value: Boolean) {
        if (!BuildConfig.DEBUG || !initialized) return
        if (!value) event("trace.stop")
        enabled = value
        if (value) event("trace.resume")
    }

    fun event(stage: String, vararg fields: Pair<String, Any?>) {
        if (!enabled) return
        queue.trySend(Event(sequence.incrementAndGet(), SystemClock.elapsedRealtime(),
            System.currentTimeMillis(), stage, fields.toMap()))
    }
}
