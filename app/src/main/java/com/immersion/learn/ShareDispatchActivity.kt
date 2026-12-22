package com.immersion.learn

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * 透明零跳转分享中转页：接收 YouTube 分享文本 -> 提取 videoId -> 启动悬浮精读服务 -> 立即无动画销毁。
 * 不跳转任何界面，底层官方 YouTube 保持前台。
 */
class ShareDispatchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dispatch(intent)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatch(intent)
        finish()
        overridePendingTransition(0, 0)
    }

    private fun dispatch(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_VIEW) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.dataString
        val videoId = YouTubeUrlParser.parseVideoId(text)
        if (videoId == null) {
            Toast.makeText(this, R.string.toast_no_youtube_link, Toast.LENGTH_SHORT).show()
            return
        }
        if (!AppPermissions.allGranted(this)) {
            Toast.makeText(this, R.string.toast_enable_permissions_first, Toast.LENGTH_LONG).show()
            return
        }
        try {
            // 预约模型只在下次分享新视频时晋升生效，避免播放中热切大模型导致内存峰值。
            AppPreferences(this).promotePendingEngine()
            OverlayCaptionService.begin(this, videoId)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_start_service_failed, e.message ?: getString(R.string.unknown_error)), Toast.LENGTH_SHORT).show()
        }
    }
}