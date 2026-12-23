package com.immersion.learn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.immersion.learn.data.StudyDatabase
import com.immersion.learn.data.VocabularyEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        createChannels()
        pushShareShortcut()
        postQuickStartNotification(this)
        seedInitialVocabularyIfNeeded()
    }

    /**
     * Registers a Sharing Shortcut so IMEI appears in the share sheet's
     * direct-share row instead of being buried under "More".
     */
    private fun pushShareShortcut() {
        runCatching {
            val shortcut = ShortcutInfoCompat.Builder(this, "share_video")
                .setShortLabel(getString(R.string.share_shortcut_label))
                .setLongLabel(getString(R.string.share_shortcut_label))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher))
                .setCategories(setOf("com.yangyuntao.imei.category.SHARE_VIDEO"))
                .setIntent(
                    Intent(Intent.ACTION_SEND)
                        .setComponent(ComponentName(this, ShareDispatchActivity::class.java))
                        .setType("text/plain")
                )
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val overlay = NotificationChannel(
            CHANNEL_OVERLAY,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.overlay_channel_desc)
            setShowBadge(false)
        }
        val download = NotificationChannel(
            CHANNEL_DOWNLOAD,
            getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.download_channel_desc)
            setShowBadge(false)
        }
        val quickStart = NotificationChannel(
            CHANNEL_QUICK_START,
            getString(R.string.quick_start_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        nm.createNotificationChannel(overlay)
        nm.createNotificationChannel(download)
        nm.createNotificationChannel(quickStart)
    }

    /** 首次安装写入原型展示用的 4 个示例生词，之后完全由用户增删。 */
    private fun seedInitialVocabularyIfNeeded() {
        val prefs = getSharedPreferences(AppPreferences.PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(AppPreferences.KEY_SEEDED, false)) return
        appScope.launch {
            runCatching {
                val dao = StudyDatabase.get(this@App).vocabularyDao()
                if (dao.count() == 0) {
                    val now = System.currentTimeMillis()
                    val exampleContext =
                        "Native speakers rely heavily on context and subtle tone rather than literal meaning."
                    val exampleHabit =
                        "Over time, this effortless habit turns passive watching into genuine language immersion."
                    dao.upsert(
                        VocabularyEntry(
                            word = "context",
                            phonetic = "ˈkɒntekst",
                            partOfSpeech = "n.",
                            definition = getString(R.string.seed_def_context),
                            example = "",
                            sourceSentence = exampleContext,
                            createdAt = now + 4
                        )
                    )
                    dao.upsert(
                        VocabularyEntry(
                            word = "subtle",
                            phonetic = "ˈsʌtl",
                            partOfSpeech = "adj.",
                            definition = getString(R.string.seed_def_subtle),
                            example = "",
                            sourceSentence = exampleContext,
                            createdAt = now + 3
                        )
                    )
                    dao.upsert(
                        VocabularyEntry(
                            word = "effortless",
                            phonetic = "ˈefətləs",
                            partOfSpeech = "adj.",
                            definition = getString(R.string.seed_def_effortless),
                            example = "",
                            sourceSentence = exampleHabit,
                            createdAt = now + 2
                        )
                    )
                    dao.upsert(
                        VocabularyEntry(
                            word = "immersion",
                            phonetic = "ɪˈmɜːʃn",
                            partOfSpeech = "n.",
                            definition = getString(R.string.seed_def_immersion),
                            example = "",
                            sourceSentence = exampleHabit,
                            createdAt = now + 1
                        )
                    )
                }
                prefs.edit().putBoolean(AppPreferences.KEY_SEEDED, true).apply()
            }
        }
    }

    companion object {
        const val CHANNEL_OVERLAY = "overlay_caption"
        const val CHANNEL_DOWNLOAD = "model_download"
        const val CHANNEL_QUICK_START = "quick_start"
        private const val QUICK_START_NOTIFICATION_ID = 4201

        /**
         * Persistent low-priority notification with a one-tap start:
         * copy a YouTube link, pull down the shade, tap Start, and the
         * overlay session begins without opening the app UI.
         */
        fun postQuickStartNotification(context: Context) {
            runCatching {
                val manager = NotificationManagerCompat.from(context)
                if (!manager.areNotificationsEnabled()) return
                val startIntent = PendingIntent.getActivity(
                    context, 0,
                    Intent(context, QuickStartActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val openIntent = PendingIntent.getActivity(
                    context, 1,
                    Intent(context, com.immersion.learn.ui.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notification = NotificationCompat.Builder(context, CHANNEL_QUICK_START)
                    .setSmallIcon(R.drawable.ic_stat_caption)
                    .setContentTitle(context.getString(R.string.quick_start_title))
                    .setContentText(context.getString(R.string.quick_start_text))
                    .setContentIntent(openIntent)
                    .addAction(0, context.getString(R.string.quick_start_action), startIntent)
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()
                manager.notify(QUICK_START_NOTIFICATION_ID, notification)
            }
        }
    }
}