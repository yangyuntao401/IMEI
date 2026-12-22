package com.immersion.learn

import android.content.Context
import android.content.SharedPreferences
import com.immersion.learn.download.ModelCatalog

class AppPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var mode: ReadingMode
        get() = ReadingMode.fromKey(prefs.getString(KEY_MODE, null))
        set(value) = prefs.edit().putString(KEY_MODE, value.storageKey).apply()

    /** 字幕原语言（学习语言），默认英语。 */
    var sourceLanguage: StudyLanguage
        get() = StudyLanguage.fromCode(prefs.getString(KEY_SOURCE_LANG, null), StudyLanguage.ENGLISH)
        set(value) = prefs.edit().putString(KEY_SOURCE_LANG, value.code).apply()

    /** 译文语言（母语），默认中文。 */
    var targetLanguage: StudyLanguage
        get() = StudyLanguage.fromCode(prefs.getString(KEY_TARGET_LANG, null), StudyLanguage.CHINESE)
        set(value) = prefs.edit().putString(KEY_TARGET_LANG, value.code).apply()

    var offsetMs: Int
        get() = prefs.getInt(KEY_OFFSET_MS, 0).coerceIn(-300, 300)
        set(value) = prefs.edit().putInt(KEY_OFFSET_MS, value.coerceIn(-300, 300).let { v -> (v / 10) * 10 }).apply()

    /** 当前生效引擎（下次分享前保持不变）。 */
    var activeEngine: EngineType
        get() = EngineType.fromKey(
            prefs.getString(KEY_ACTIVE_ENGINE, prefs.getString("engine", null))
        )
        set(value) = prefs.edit().putString(KEY_ACTIVE_ENGINE, value.storageKey).apply()

    /** 悬浮窗 ⚙ 中预约的引擎：仅在下一次分享新视频时晋升为 activeEngine。 */
    var pendingEngine: EngineType?
        get() = prefs.getString(KEY_PENDING_ENGINE, null)
            ?.let { EngineType.fromKey(it) }
            ?.takeIf { it != activeEngine }
        set(value) = prefs.edit().putString(
            KEY_PENDING_ENGINE,
            if (value == null || value == activeEngine) null else value.storageKey
        ).apply()

    /** 兼容旧调用点。 */
    var engine: EngineType
        get() = activeEngine
        set(value) {
            activeEngine = value
        }

    /**
     * 分享新视频时安全切换模型：若预约模型已下载就绪则晋升为 activeEngine，并清除预约；
     * 未下载/已删除的预约模型会被清除。
     */
    fun promotePendingEngine(): EngineType {
        val pending = prefs.getString(KEY_PENDING_ENGINE, null)?.let { EngineType.fromKey(it) }
        if (pending != null) {
            if (pending != activeEngine && ModelCatalog.isReady(appContext, pending)) {
                activeEngine = pending
            }
            prefs.edit().putString(KEY_PENDING_ENGINE, null).apply()
        }
        val active = activeEngine
        if (active != EngineType.ML_KIT && !ModelCatalog.isReady(appContext, active)) {
            activeEngine = EngineType.ML_KIT
        }
        return activeEngine
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val PREFS_NAME = "immersion_prefs"
        const val KEY_MODE = "mode"
        const val KEY_OFFSET_MS = "offset_ms"
        const val KEY_ACTIVE_ENGINE = "active_engine_id"
        const val KEY_PENDING_ENGINE = "pending_engine_id"
        const val KEY_SEEDED = "seeded_v1"
        const val KEY_SOURCE_LANG = "source_language"
        const val KEY_TARGET_LANG = "target_language"
    }
}