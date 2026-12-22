package com.immersion.learn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Thin Kotlin wrapper around the bundled MNN-LLM native bridge (libmnnllm.so). */
object MnnLlm {
    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("mnnllm")
        true
    }.getOrDefault(false)

    private val mutex = Mutex()
    private var handle: Long = 0L
    private var loadedPath: String? = null
    private var failedPath: String? = null

    private external fun nativeCreate(configPath: String): Long
    private external fun nativeGenerate(
        handle: Long,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int
    ): String
    private external fun nativeDestroy(handle: Long)

    val available: Boolean get() = libraryLoaded

    suspend fun generate(
        configDirPath: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 128
    ): String? = withContext(Dispatchers.IO) {
        if (!libraryLoaded) return@withContext null
        mutex.withLock {
            if (handle == 0L || loadedPath != configDirPath) {
                if (handle != 0L) {
                    runCatching { nativeDestroy(handle) }
                    handle = 0L
                    loadedPath = null
                }
                if (failedPath == configDirPath) return@withLock null
                val created = runCatching { nativeCreate(configDirPath) }.getOrDefault(0L)
                if (created == 0L) {
                    failedPath = configDirPath
                    return@withLock null
                }
                handle = created
                loadedPath = configDirPath
                failedPath = null
            }
            runCatching { nativeGenerate(handle, systemPrompt, userPrompt, maxTokens) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
    }

    suspend fun release() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (handle != 0L) {
                runCatching { nativeDestroy(handle) }
                handle = 0L
                loadedPath = null
            }
            failedPath = null
        }
    }
}