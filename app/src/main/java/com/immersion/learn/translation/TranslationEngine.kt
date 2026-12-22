package com.immersion.learn.translation

import android.content.Context
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.immersion.learn.AppPreferences
import com.immersion.learn.EngineType
import com.immersion.learn.MnnLlm
import com.immersion.learn.TranslationPrompt
import com.immersion.learn.download.ModelCatalog
import kotlinx.coroutines.tasks.await

data class TranslationRequest(
    val prevEn: String?,
    val currentEn: String,
    val nextEn: String?
)

interface TranslationEngine {
    val type: EngineType
    suspend fun translate(request: TranslationRequest): String?
    fun release() {}
}

/** 默认内置：Google ML Kit 端侧英译中（不支持上下文）。 */
class MlKitEngine(private val context: Context, private val prefs: AppPreferences) : TranslationEngine {
    override val type: EngineType = EngineType.ML_KIT
    private var translator: Translator? = null
    private var translatorPair: Pair<String, String>? = null
    @Volatile private var modelDownloaded = false

    override suspend fun translate(request: TranslationRequest): String? {
        val source = prefs.sourceLanguage
        val target = prefs.targetLanguage
        if (source == target) return request.currentEn
        return try {
            val pair = source.code to target.code
            if (translatorPair != pair) {
                runCatching { translator?.close() }
                translator = null
                translatorPair = pair
                modelDownloaded = false
            }
            val client = translator ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.fromLanguageTag(source.code) ?: TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.fromLanguageTag(target.code) ?: TranslateLanguage.CHINESE)
                    .build()
            ).also { translator = it }
            if (!modelDownloaded) {
                client.downloadModelIfNeeded().await()
                modelDownloaded = true
            }
            client.translate(request.currentEn).await().trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    override fun release() {
        runCatching { translator?.close() }
        translator = null
        translatorPair = null
        modelDownloaded = false
    }
}

/** 本地 Qwen2.5-0.5B / 1.5B MNN INT4 引擎，启用双向语境 Prompt。 */
class MnnEngine(
    private val context: Context,
    override val type: EngineType,
    private val prefs: AppPreferences
) : TranslationEngine {
    override suspend fun translate(request: TranslationRequest): String? {
        if (type == EngineType.ML_KIT) return null
        if (!ModelCatalog.isReady(context, type)) return null
        val dir = ModelCatalog.modelDir(context, type)
        val userPrompt = TranslationPrompt.userPrompt(request.prevEn, request.currentEn, request.nextEn)
        val raw = MnnLlm.generate(
            configDirPath = dir.absolutePath,
            systemPrompt = TranslationPrompt.systemPrompt(prefs.sourceLanguage, prefs.targetLanguage),
            userPrompt = userPrompt,
            maxTokens = 128
        ) ?: return null
        return TranslationPrompt.clean(raw)
    }

    override fun release() {
        // native 模型由 TranslationManager 统一回收（MnnLlm 单实例）。
    }
}