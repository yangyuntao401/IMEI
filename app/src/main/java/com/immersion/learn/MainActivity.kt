package com.immersion.learn

import android.os.Bundle
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView

private val Ink = Color(0xFF19332F)
private val Green = Color(0xFF087F70)
private val Paper = Color(0xFFF3F6F3)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val vm: PlayerViewModel by viewModels()
    private val study: StudyViewModel by viewModels()
    private var overlayAllowed by mutableStateOf(false)
    private var mediaControlAllowed by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        overlayAllowed = Settings.canDrawOverlays(this)
        mediaControlAllowed = StudyMediaListener.enabled(this)
    }

    private fun startFloating() {
        try { FloatingStudyService.start(this) }
        catch (_: Exception) { FloatingSession.reset("悬浮窗启动失败，请检查权限") }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            FloatingSession.reset("无法打开悬浮窗权限设置")
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CaptionTrace.initialize(this)
        setContent {
            val state by vm.state.collectAsState()
            val studyState by study.state.collectAsState()
            val words by study.words.collectAsState()
            val floating by FloatingSession.state.collectAsState()
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                startFloating()
            }
            var vocabularyOpen by remember { mutableStateOf(false) }
            var reviewing by remember { mutableStateOf(false) }
            var tracing by remember { mutableStateOf(CaptionTrace.enabled) }
            BackHandler(vocabularyOpen) {
                if (reviewing) reviewing = false else vocabularyOpen = false
            }
            val rawSentence = state.sentences.getOrNull(state.current)
                ?: state.sentences.getOrNull(state.navigationIndex)
            val captionStability = remember(state.captionRevision) { CaptionStability() }
            var visibleSentence by remember(state.captionRevision) { mutableStateOf<Sentence?>(null) }
            LaunchedEffect(rawSentence, state.playing, captionStability) {
                rawSentence?.let {
                    if (captionStability.accept(it, android.os.SystemClock.elapsedRealtime(), !state.playing))
                        visibleSentence = it
                }
            }
            var pairedSentence by remember(state.captionRevision) { mutableStateOf<Sentence?>(null) }
            LaunchedEffect(visibleSentence, studyState.translations) {
                visibleSentence?.takeIf { it.finalized && studyState.translations.containsKey(it.text) }
                    ?.let { pairedSentence = it }
            }
            val currentSentence = if (studyState.bilingual) pairedSentence ?: visibleSentence else visibleSentence
            val translation = currentSentence?.text?.let { studyState.translations[it] }
            val floatingSentence = if (floating.bilingual) pairedSentence else visibleSentence
            val floatingTranslation = floatingSentence?.text?.let { studyState.translations[it] }
            LaunchedEffect(currentSentence, translation) {
                currentSentence?.let {
                    CaptionTrace.event("local.display", "text" to it.text, "translation" to translation,
                        "start_ms" to it.start, "end_ms" to it.end, "final" to it.finalized,
                        "position_ms" to state.position)
                }
            }
            LaunchedEffect(floating.running, floating.learning, floating.bilingual, floating.capturing) {
                study.setFloatingBilingual(floating.running && floating.learning && floating.bilingual && !floating.capturing)
            }
            LaunchedEffect(floating.learning, floating.capturing, floating.youtubeCaptions,
                floating.bilingual, floatingSentence, floatingTranslation) {
                if (floating.capturing || floating.youtubeCaptions) return@LaunchedEffect
                if (floating.learning && floatingSentence != null) {
                    if (!floating.bilingual || floatingTranslation != null)
                        FloatingCaptions.publish(FloatingCaption(floatingSentence.text, floatingTranslation.orEmpty(),
                            provisional = !floatingSentence.finalized))
                    else if (FloatingCaptions.state.value.english.isBlank())
                        FloatingCaptions.publish(FloatingCaption(floatingSentence.text, preparing = true))
                } else if (!floating.learning) FloatingCaptions.clear()
            }
            LaunchedEffect(state.sentences, state.current, state.navigationIndex, studyState.bilingual,
                studyState.floatingBilingual, studyState.translationReady) {
                val index = if (state.current >= 0) state.current else state.navigationIndex.coerceAtLeast(0)
                study.prepareTranslations(state.sentences, index)
            }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) vm.select(uri)
            }
            MaterialTheme(colorScheme = lightColorScheme(primary = Green, onPrimary = Color.White,
                background = Paper, surface = Color.White, onSurface = Ink)) {
                if (vocabularyOpen) {
                    VocabularyScreen(words, reviewing, { reviewing = it },
                        onBack = { if (reviewing) reviewing = false else vocabularyOpen = false },
                        onReview = study::review, onDelete = study::delete)
                    return@MaterialTheme
                }
                Column(Modifier.fillMaxSize().background(Paper)
                    .windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)) {
                    if (BuildConfig.DEBUG) {
                        TextButton(onClick = {
                            CaptionTrace.setEnabled(!tracing)
                            tracing = CaptionTrace.enabled
                        }) { Text(if (tracing) "字幕诊断记录中 · 点击停止" else "开始字幕诊断") }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("LISTEN LAB", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text("英语精听", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { vm.pause(); vocabularyOpen = true }) { Text("生词本") }
                        Button(onClick = { picker.launch("video/*") }, shape = RoundedCornerShape(14.dp)) {
                            Text("选择视频")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = {
                            when {
                                floating.running -> FloatingStudyService.stop(this@MainActivity)
                                !overlayAllowed -> openOverlaySettings()
                                Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else -> startFloating()
                            }
                        }) {
                            Text(when {
                                floating.running -> "关闭悬浮窗"
                                !overlayAllowed -> "授权悬浮窗"
                                else -> "开启悬浮窗"
                            })
                        }
                        Text("  " + if (floating.running) "悬浮窗运行中" else "开启后可学习外部媒体",
                            color = Green, fontSize = 12.sp)
                    }
                    if (floating.running && !floating.capturing) {
                        TextButton(onClick = {
                            FloatingSession.update { it.copy(learning = true, status = "等待系统授权") }
                            try { startActivity(Intent(this@MainActivity, CapturePermissionActivity::class.java)) }
                            catch (_: Exception) {
                                FloatingSession.update { it.copy(learning = false, status = "无法打开授权页面") }
                            }
                        }) { Text("授权并开始外部音频学习") }
                    }
                    if (floating.running && !mediaControlAllowed) {
                        TextButton(onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        }) { Text("授权媒体控制（逐句暂停与跳转）") }
                    }
                    if (!YouTubeCaptionAccessibility.enabled(this@MainActivity)) {
                        TextButton(onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        }) { Text("授权读取 YouTube 可见字幕") }
                    }
                    if (floating.running && floating.status != null) {
                        Text(floating.status.orEmpty(), color = Green, fontSize = 12.sp)
                    }
                    floating.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF102824)) {
                        Box(Modifier.fillMaxWidth().heightIn(max = 220.dp).aspectRatio(16f / 9f),
                            contentAlignment = Alignment.Center) {
                            if (state.selected) {
                                AndroidView(factory = { context ->
                                    PlayerView(context).apply {
                                        useController = false
                                        player = vm.player
                                    }
                                }, modifier = Modifier.fillMaxSize())
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("▶", color = Color(0xFF8AD7C3), fontSize = 32.sp)
                                    Text("选择本地英语视频开始精听", color = Color.White, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                    var dragging by remember { mutableStateOf<Float?>(null) }
                    val duration = state.duration.coerceAtLeast(1)
                    Slider(
                        value = dragging ?: (state.position.toFloat() / duration).coerceIn(0f, 1f),
                        onValueChange = { dragging = it },
                        onValueChangeFinished = { dragging?.let { vm.seek((it * duration).toLong()) }; dragging = null },
                        enabled = state.selected && state.duration > 0,
                        modifier = Modifier.height(32.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(time(state.position), fontSize = 12.sp, color = Ink)
                        Text(time(state.duration), fontSize = 12.sp, color = Ink)
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::togglePlay, enabled = state.selected && !state.preparing, modifier = Modifier.weight(1f)) {
                            Text(if (state.playing) "暂停" else "继续播放")
                        }
                        OutlinedButton(onClick = vm::repeatSentence, enabled = state.sentences.isNotEmpty()) { Text("重听") }
                        OutlinedButton(onClick = {
                            val enabled = !state.listening
                            vm.setListening(enabled)
                            study.setBilingual(enabled)
                        }, enabled = state.sentences.isNotEmpty()) {
                            Text(if (state.listening) "精听：开" else "精听：关")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("实时字幕", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
                        FilterChip(selected = studyState.bilingual, enabled = !state.listening,
                            onClick = { study.setBilingual(!studyState.bilingual) },
                            label = { Text(if (!studyState.translationReady) "双语字幕 · 首次需下载" else "双语字幕") })
                    }
                    Surface(color = Color(0xFF173B34), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(14.dp)) {
                            if (currentSentence != null && (!studyState.bilingual || (currentSentence.finalized && translation != null))) {
                                CaptionWords(currentSentence.text) { word ->
                                    vm.pause()
                                    study.lookup(word, currentSentence.text, translation.orEmpty())
                                }
                                if (studyState.bilingual) {
                                    Text(translation.orEmpty(),
                                        Modifier.padding(top = 8.dp), color = Color(0xFFB9D3CB), fontSize = 15.sp)
                                }
                            } else if (currentSentence != null && studyState.bilingual) {
                                if (currentSentence.text in studyState.failedTranslations)
                                    TextButton(onClick = { study.retryTranslation(currentSentence.text) }) { Text("翻译失败，重试") }
                                else Text(if (studyState.downloading) "正在下载翻译模型…" else "正在匹配双语字幕…",
                                    color = Color(0xFFB9D3CB), fontSize = 17.sp)
                            } else Text(when {
                                state.preparing -> "正在准备实时识别…"
                                state.analyzing -> "等待英语语音…"
                                state.selected -> "暂无字幕"
                                else -> "选择视频后显示字幕"
                            }, color = Color(0xFFB9D3CB), fontSize = 17.sp)
                        }
                    }
                    if (studyState.bilingual && !studyState.translationReady) {
                        if (studyState.downloading) Text("正在下载翻译模型，首次使用需要网络", fontSize = 13.sp, color = Green)
                        else TextButton(onClick = { study.setBilingual(true) }) {
                            Text(studyState.translationError ?: "下载翻译模型")
                        }
                    }
                    if (state.sentences.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { vm.navigate(-1) }, enabled = state.navigationIndex > 0) {
                                Text("上一句")
                            }
                            TextButton(onClick = { vm.navigate(1) },
                                enabled = !state.findingNext && (state.navigationIndex < state.sentences.lastIndex ||
                                    (state.analyzing && state.position < state.duration - 250))) {
                                Text(if (state.findingNext) "查找下一句…" else "下一句")
                            }
                        }
                    }
                    if (state.analyzing) Text("本地实时识别中", color = Green, fontSize = 13.sp)
                    state.message?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(it, Modifier.weight(1f), fontSize = 13.sp, color = Green)
                            if (it.contains("失败")) TextButton(onClick = vm::retry) { Text("重试") }
                        }
                    }
                }
                WordDialog(studyState, study::closeLookup, study::saveWord)
            }
        }
    }
    override fun onStop() {
        if (!FloatingSession.state.value.capturing) FloatingCaptions.clear()
        vm.pause()
        super.onStop()
    }
}

private fun time(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}
