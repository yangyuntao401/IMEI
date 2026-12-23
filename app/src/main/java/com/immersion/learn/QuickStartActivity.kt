package com.immersion.learn

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast

/**
 * Transparent entry from the persistent notification: reads the copied
 * YouTube link and starts the study session immediately, then returns
 * to whatever was in the foreground (YouTube). No app UI is shown.
 */
class QuickStartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = runCatching {
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull()
        val videoId = YouTubeUrlParser.parseVideoId(text)
        when {
            videoId == null ->
                Toast.makeText(this, R.string.toast_copy_link_first, Toast.LENGTH_LONG).show()
            !AppPermissions.allGranted(this) ->
                Toast.makeText(this, R.string.toast_enable_permissions_first, Toast.LENGTH_LONG).show()
            else -> runCatching {
                AppPreferences(this).promotePendingEngine()
                OverlayCaptionService.begin(this, videoId)
            }.onFailure {
                Toast.makeText(
                    this,
                    getString(R.string.toast_start_service_failed, it.message ?: getString(R.string.unknown_error)),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
