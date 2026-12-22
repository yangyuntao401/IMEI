package com.immersion.learn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat

/** 通知使用权（NotificationListenerService，用于读取 MediaSession，不是无障碍）。 */
class MediaNotificationListener : android.service.notification.NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        val youtubeCount = runCatching {
            activeNotifications.count { it.packageName == YOUTUBE_PACKAGE }
        }.getOrDefault(-1)
        Log.d(TAG, "notification listener connected, YouTube notifications=$youtubeCount")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn?.packageName == YOUTUBE_PACKAGE) {
            Log.d(TAG, "YouTube notification posted key=${sbn.key} category=${sbn.notification.category}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == YOUTUBE_PACKAGE) {
            Log.d(TAG, "YouTube notification removed key=${sbn.key} category=${sbn.notification.category}")
        }
    }

    companion object {
        private const val TAG = "IMEI"
        private const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    }
}

object AppPermissions {
    fun hasOverlay(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun hasNotificationAccess(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun allGranted(context: Context): Boolean =
        hasOverlay(context) && hasNotificationAccess(context)

    fun overlaySettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /** 某些 ROM 上通知使用权页面不接受包名 Uri，只用 Action 跳系统设置列表。 */
    fun notificationListenerComponent(context: Context): ComponentName =
        ComponentName(context, MediaNotificationListener::class.java)
}