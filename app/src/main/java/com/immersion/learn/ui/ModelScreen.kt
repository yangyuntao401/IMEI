package com.immersion.learn.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.work.WorkInfo
import com.immersion.learn.AppPreferences
import com.immersion.learn.CacheCleaner
import com.immersion.learn.EngineType
import com.immersion.learn.download.ModelCatalog
import com.immersion.learn.download.ModelDownloadManager
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 模型下载 Tab：三档引擎卡片（下载/暂停断点续传/切换/删除）+ 时间轴偏移微调。 */
@Composable
fun ModelScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { AppPreferences(context) }
    var selectedEngine by remember {
        mutableStateOf(initialActiveEngine(context, prefs))
    }
    var offsetMs by remember { mutableStateOf(prefs.offsetMs) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val infos05 by remember {
        ModelDownloadManager.observeFlow(context, EngineType.QWEN_05B)
    }.collectAsState(initial = emptyList())
    val infos15 by remember {
        ModelDownloadManager.observeFlow(context, EngineType.QWEN_15B)
    }.collectAsState(initial = emptyList())

    val ready05 = remember(infos05, refreshTick) {
        ModelCatalog.isReady(context, EngineType.QWEN_05B)
    }
    val ready15 = remember(infos15, refreshTick) {
        ModelCatalog.isReady(context, EngineType.QWEN_15B)
    }
    val active05 = remember(infos05) { activeWork(infos05) }
    val active15 = remember(infos15) { activeWork(infos15) }
    val local05 = remember(infos05, refreshTick) {
        ModelCatalog.localProgressBytes(context, EngineType.QWEN_05B)
    }
    val local15 = remember(infos15, refreshTick) {
        ModelCatalog.localProgressBytes(context, EngineType.QWEN_15B)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val active = initialActiveEngine(context, prefs)
                selectedEngine = active
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var prevReady05 by remember { mutableStateOf(ready05) }
    LaunchedEffect(ready05) {
        if (ready05 && !prevReady05) {
            Toast.makeText(context, "${EngineType.QWEN_05B.shortLabel} 已就绪", Toast.LENGTH_SHORT).show()
        }
        prevReady05 = ready05
    }
    var prevReady15 by remember { mutableStateOf(ready15) }
    LaunchedEffect(ready15) {
        if (ready15 && !prevReady15) {
            Toast.makeText(context, "${EngineType.QWEN_15B.shortLabel} 已就绪", Toast.LENGTH_SHORT).show()
        }
        prevReady15 = ready15
    }

    fun selectEngine(type: EngineType) {
        prefs.activeEngine = type
        selectedEngine = type
        Toast.makeText(context, "已启用 ${type.shortLabel}", Toast.LENGTH_SHORT).show()
    }

    fun deleteModel(type: EngineType) {
        ModelDownloadManager.delete(context, type)
        if (prefs.activeEngine == type) prefs.activeEngine = EngineType.ML_KIT
        if (prefs.pendingEngine == type) prefs.pendingEngine = null
        if (selectedEngine == type) selectedEngine = EngineType.ML_KIT
        refreshTick++
        Toast.makeText(context, "已释放 ${type.sizeLabel}", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "三档本地翻译引擎",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = Color(0xFF64748B)
            )
            Text(
                text = "ModelScope 断点续传",
                fontSize = 10.sp,
                color = Color(0xFF94A3B8)
            )
        }

        ModelCard(
            type = EngineType.ML_KIT,
            selected = selectedEngine == EngineType.ML_KIT,
            ready = true,
            activeWork = null,
            localBytes = 0L,
            onSelect = { selectEngine(EngineType.ML_KIT) },
            onDownload = {},
            onCancel = {},
            onDelete = {}
        )
        ModelCard(
            type = EngineType.QWEN_05B,
            selected = selectedEngine == EngineType.QWEN_05B,
            ready = ready05,
            activeWork = active05,
            localBytes = local05,
            onSelect = { selectEngine(EngineType.QWEN_05B) },
            onDownload = { ModelDownloadManager.enqueue(context, EngineType.QWEN_05B) },
            onCancel = { ModelDownloadManager.cancel(context, EngineType.QWEN_05B) },
            onDelete = { deleteModel(EngineType.QWEN_05B) }
        )
        ModelCard(
            type = EngineType.QWEN_15B,
            selected = selectedEngine == EngineType.QWEN_15B,
            ready = ready15,
            activeWork = active15,
            localBytes = local15,
            onSelect = { selectEngine(EngineType.QWEN_15B) },
            onDownload = { ModelDownloadManager.enqueue(context, EngineType.QWEN_15B) },
            onCancel = { ModelDownloadManager.cancel(context, EngineType.QWEN_15B) },
            onDelete = { deleteModel(EngineType.QWEN_15B) }
        )

        OffsetCard(
            offsetMs = offsetMs,
            onOffsetChange = { value ->
                offsetMs = value
                prefs.offsetMs = value
            }
        )
        StorageCard(refreshTick = refreshTick, onCleaned = { refreshTick++ })
        Spacer(modifier = Modifier.height(4.dp))
    }
}

private fun initialActiveEngine(context: Context, prefs: AppPreferences): EngineType {
    val active = prefs.activeEngine
    return if (active == EngineType.ML_KIT || ModelCatalog.isReady(context, active)) {
        active
    } else {
        EngineType.ML_KIT
    }
}

private fun activeWork(infos: List<WorkInfo>): WorkInfo? {
    return infos.lastOrNull { info ->
        info.state == WorkInfo.State.ENQUEUED ||
            info.state == WorkInfo.State.RUNNING ||
            info.state == WorkInfo.State.BLOCKED
    }
}

@Composable
private fun ModelCard(
    type: EngineType,
    selected: Boolean,
    ready: Boolean,
    activeWork: WorkInfo?,
    localBytes: Long,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val builtin = !ModelCatalog.isDownloadable(type)
    val ringColor = Color(0x264F46E5)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) ringColor else Color.Transparent)
            .padding(2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 1.dp,
                    shape = RoundedCornerShape(16.dp),
                    ambientColor = Color(0x140F172A),
                    spotColor = Color(0x140F172A)
                )
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .border(
                    width = 1.dp,
                    color = if (selected) Color(0xFF6366F1) else Color(0xCCE2E8F0),
                    shape = RoundedCornerShape(16.dp)
                )
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = type.displayName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF0F172A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (selected) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFFE0E7FF))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "生效中",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF4338CA),
                                    lineHeight = 11.sp
                                )
                            }
                        }
                    }
                    Text(
                        text = "${type.label} · ${type.sizeLabel}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF4F46E5),
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                RadioCircle(
                    selected = selected,
                    ready = ready,
                    onSelect = onSelect
                )
            }

            Text(
                text = type.description,
                fontSize = 11.sp,
                color = Color(0xFF64748B),
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 6.dp)
            )

            if (ready) {
                if (!builtin) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!selected) {
                            ActionButton(
                                text = "切换使用",
                                modifier = Modifier.weight(1f),
                                heightDp = 30,
                                background = Color(0xFFEEF2FF),
                                textColor = Color(0xFF4338CA),
                                fontSize = 11,
                                fontWeight = FontWeight.Bold,
                                onClick = onSelect
                            )
                        }
                        ActionButton(
                            text = "删除释放",
                            modifier = Modifier,
                            heightDp = 30,
                            background = Color(0xFFF1F5F9),
                            textColor = Color(0xFF475569),
                            fontSize = 11,
                            fontWeight = FontWeight.SemiBold,
                            horizontalPadding = 12,
                            onClick = onDelete
                        )
                    }
                }
            } else if (activeWork != null) {
                val total = activeWork.progress.getLong(ModelDownloadManager.KEY_TOTAL, 0L)
                    .takeIf { it > 0L } ?: ModelCatalog.totalBytes(type)
                val workDownloaded = activeWork.progress
                    .getLong(ModelDownloadManager.KEY_DOWNLOADED, 0L)
                val downloaded = maxOf(workDownloaded, localBytes)
                val fraction = ModelDownloadManager.progressFraction(downloaded, total)
                val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)
                val speed = activeWork.progress.getDouble(ModelDownloadManager.KEY_SPEED, 0.0)
                val speedText = String.format(Locale.US, "%.1f MB/s", speed)

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "下载中 $speedText",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF4F46E5)
                    )
                    Text(
                        text = "$percent%",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF4F46E5)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                ProgressTrack(
                    fraction = fraction,
                    fillColor = Color(0xFF4F46E5),
                    trackColor = Color(0xFFF1F5F9)
                )
                Spacer(modifier = Modifier.height(6.dp))
                ActionButton(
                    text = "暂停（支持断点续传）",
                    modifier = Modifier.fillMaxWidth(),
                    heightDp = 28,
                    background = Color(0xFFF1F5F9),
                    textColor = Color(0xFF334155),
                    fontSize = 10,
                    fontWeight = FontWeight.SemiBold,
                    onClick = onCancel
                )
            } else if (localBytes > 0L) {
                val total = ModelCatalog.totalBytes(type)
                val fraction = ModelDownloadManager.progressFraction(localBytes, total)
                val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)

                Spacer(modifier = Modifier.height(10.dp))
                ProgressTrack(
                    fraction = fraction,
                    fillColor = Color(0xFFF59E0B),
                    trackColor = Color(0xFFF1F5F9)
                )
                Spacer(modifier = Modifier.height(6.dp))
                ActionButton(
                    text = "继续下载 ($percent%)",
                    modifier = Modifier.fillMaxWidth(),
                    heightDp = 30,
                    background = Color(0xFFF59E0B),
                    textColor = Color.White,
                    fontSize = 11,
                    fontWeight = FontWeight.Bold,
                    onClick = onDownload
                )
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                ActionButton(
                    text = "在线下载 (${type.sizeLabel})",
                    modifier = Modifier.fillMaxWidth(),
                    heightDp = 30,
                    background = Color(0xFF4F46E5),
                    textColor = Color.White,
                    fontSize = 11,
                    fontWeight = FontWeight.Bold,
                    onClick = onDownload
                )
            }
        }
    }
}

@Composable
private fun RadioCircle(
    selected: Boolean,
    ready: Boolean,
    onSelect: () -> Unit
) {
    val borderColor = when {
        selected -> Color(0xFF4F46E5)
        ready -> Color(0xFFCBD5E1)
        else -> Color(0xFFE2E8F0)
    }
    Box(
        modifier = Modifier
            .padding(top = 2.dp)
            .size(20.dp)
            .alpha(if (ready) 1f else 0.35f)
            .clip(CircleShape)
            .clickable(enabled = ready && !selected, onClick = onSelect)
            .background(if (selected) Color(0xFF4F46E5) else Color.Transparent)
            .border(2.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(Color.White, CircleShape)
            )
        }
    }
}

@Composable
private fun ProgressTrack(
    fraction: Float,
    fillColor: Color,
    trackColor: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor)
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(fillColor)
            )
        }
    }
}

@Composable
private fun ActionButton(
    text: String,
    modifier: Modifier,
    heightDp: Int,
    background: Color,
    textColor: Color,
    fontSize: Int,
    fontWeight: FontWeight,
    horizontalPadding: Int = 0,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(heightDp.dp)
            .clip(RoundedCornerShape(if (heightDp <= 28) 8.dp else 12.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = fontSize.sp,
            fontWeight = fontWeight,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun StorageCard(refreshTick: Int, onCleaned: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<CacheCleaner.Stats?>(null) }
    var showConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(refreshTick) {
        stats = withContext(Dispatchers.IO) { CacheCleaner.stats(context) }
    }

    fun clean(action: () -> Long, label: String) {
        scope.launch {
            val freed = withContext(Dispatchers.IO) { runCatching(action).getOrDefault(0L) }
            stats = withContext(Dispatchers.IO) { CacheCleaner.stats(context) }
            onCleaned()
            Toast.makeText(
                context,
                if (freed > 0L) "$label，已释放 ${ModelCatalog.formatBytes(freed)}" else "$label，没有可清理的内容",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 1.dp,
                shape = RoundedCornerShape(16.dp),
                ambientColor = Color(0x140F172A),
                spotColor = Color(0x140F172A)
            )
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, Color(0xCCE2E8F0), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Text(
            text = "存储与缓存清理",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF0F172A)
        )
        Text(
            text = "清理缓存不会删除生词本、设置和已下载的翻译模型",
            fontSize = 10.sp,
            color = Color(0xFF64748B),
            modifier = Modifier.padding(top = 2.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        val current = stats
        if (current == null) {
            Text(text = "正在统计…", fontSize = 11.sp, color = Color(0xFF94A3B8))
        } else {
            StorageRow("临时缓存", current.cacheBytes)
            StorageRow("未完成下载", current.partialDownloadBytes)
            StorageRow("离线词典缓存", current.dictionaryBytes)
            StorageRow("已下载模型（不随缓存清理）", current.modelBytes)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StorageButton(text = "清理缓存", primary = false) {
                clean({ CacheCleaner.clearTransientCache(context) }, "缓存已清理")
            }
            StorageButton(text = "清理未完成下载", primary = false) {
                clean({ CacheCleaner.clearPartialDownloads(context) }, "未完成下载已清理")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        StorageButton(text = "清理全部缓存", primary = true) { showConfirm = true }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("清理全部缓存？", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "会清理临时缓存、未完成的模型下载和离线词典缓存。" +
                        "生词本、设置和已下载完成的翻译模型不会被删除；词典下次查词时会自动重新生成。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    clean({ CacheCleaner.clearAllCaches(context) }, "全部缓存已清理")
                }) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 11.sp, color = Color(0xFF475569))
        Text(
            text = ModelCatalog.formatBytes(bytes),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF0F172A)
        )
    }
}

@Composable
private fun StorageButton(text: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (primary) Color(0xFF4F46E5) else Color(0xFFEEF2FF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (primary) Color.White else Color(0xFF4338CA)
        )
    }
}

@Composable
private fun OffsetCard(
    offsetMs: Int,
    onOffsetChange: (Int) -> Unit
) {
    val label = if (offsetMs > 0) "+$offsetMs ms" else "$offsetMs ms"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 1.dp,
                shape = RoundedCornerShape(16.dp),
                ambientColor = Color(0x140F172A),
                spotColor = Color(0x140F172A)
            )
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, Color(0xCCE2E8F0), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "时间轴偏移微调",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = "实时作用于断句暂停与重听定位",
                    fontSize = 10.sp,
                    color = Color(0xFF64748B),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFEEF2FF))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4338CA)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Slider(
            value = offsetMs.toFloat(),
            onValueChange = { raw ->
                val snapped = ((raw / 10f).roundToInt() * 10).coerceIn(-300, 300)
                if (snapped != offsetMs) onOffsetChange(snapped)
            },
            valueRange = -300f..300f,
            steps = 59,
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF4F46E5),
                activeTrackColor = Color(0xFF4F46E5),
                inactiveTrackColor = Color(0xFFE2E8F0),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "-300ms (提前)",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF94A3B8)
            )
            Text(
                text = "0ms",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF94A3B8)
            )
            Text(
                text = "+300ms (延后)",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF94A3B8)
            )
        }
    }
}