package com.immersion.learn

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Obtains a fresh system consent token for each user-started capture session. */
class CapturePermissionActivity : ComponentActivity() {
    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) requestProjection() else fail("需要录音权限才能捕获播放音频")
    }
    private val projectionPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null &&
            FloatingSession.state.value.let { it.running && it.learning }) {
            try {
                PlaybackCaptureService.start(this, result.resultCode, data)
                finish()
            } catch (_: Exception) { fail("无法启动音频捕获服务") }
        } else fail("已取消音频授权")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                requestProjection()
            else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestProjection() {
        try {
            projectionPermission.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        } catch (_: Exception) { fail("无法打开系统音频授权") }
    }

    private fun fail(message: String) {
        FloatingSession.update { it.copy(learning = false, capturing = false, status = message) }
        FloatingCaptions.clear()
        finish()
    }
}
