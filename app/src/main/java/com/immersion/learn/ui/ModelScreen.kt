package com.immersion.learn.ui
import com.immersion.learn.R
import androidx.compose.ui.res.stringResource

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
import com.immersion.learn.data.DictionaryPack
import com.immersion.learn.EngineType
import com.immersion.learn.StudyLanguage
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
    var sourceLang by remember { mutableStateOf(prefs.sourceLanguage) }
    var targetLang by remember { mutableStateOf(prefs.targetLanguage) }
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
            Toast.makeText(context, context.getString(R.string.toast_model_ready, EngineType.QWEN_05B.shortLabel), Toast.LENGTH_SHORT).show()
        }
        prevReady05 = ready05
    }
    var prevReady15 by remember { mutableStateOf(ready15) }
    LaunchedEffect(ready15) {
        if (ready15 && !prevReady15) {
            Toast.makeText(context, context.getString(R.string.toast_model_ready, EngineType.QWEN_15B.shortLabel), Toast.LENGTH_SHORT).show()
        }
        prevReady15 = ready15
    }

    fun selectEngine(type: EngineType) {
        prefs.activeEngine = type
        selectedEngine = type
        Toast.makeText(context, context.getString(R.string.toast_engine_enabled, type.shortLabel), Toast.LENGTH_SHORT).show()
    }

    fun deleteModel(type: EngineType) {
        ModelDownloadManager.delete(context, type)
        if (prefs.activeEngine == type) prefs.activeEngine = EngineType.ML_KIT
        if (prefs.pendingEngine == type) prefs.pendingEngine = null
        if (selectedEngine == type) selectedEngine = EngineType.ML_KIT
        refreshTick++
        Toast.makeText(context, context.getString(R.string.toast_space_freed, type.sizeLabel), Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LanguageCard(
            source = sourceLang,
            target = targetLang,
            onSourceChange = { sourceLang = it; prefs.sourceLanguage = it },
            onTargetChange = { targetLang = it; prefs.targetLanguage = it },
            onSwap = {
                val old = sourceLang
                sourceLang = targetLang; prefs.sourceLanguage = targetLang
                targetLang = old; prefs.targetLanguage = old
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.models_header),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = Color(0xFF64748B)
            )
            Text(
                text = stringResource(R.string.models_resume_note),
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


@Composable
private fun LanguageCard(
    source: StudyLanguage,
    target: StudyLanguage,
    onSourceChange: (StudyLanguage) -> Unit,
    onTargetChange: (StudyLanguage) -> Unit,
    onSwap: () -> Unit
) {
    var pickingSource by remember { mutableStateOf<Boolean?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, Color(0xCCE2E8F0), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(stringResource(R.string.language_card_title), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
        Text(
            stringResource(R.string.language_card_desc),
            fontSize = 12.sp, color = Color(0xFF64748B)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LanguageChip(source, Modifier.weight(1f)) { pickingSource = true }
            Text(
                "⇄",
                fontSize = 20.sp,
                color = Color(0xFF4F46E5),
                modifier = Modifier.clickable { onSwap() }.padding(6.dp)
            )
            LanguageChip(target, Modifier.weight(1f)) { pickingSource = false }
        }
        DictionaryPackRow(source = source, target = target)
    }
    pickingSource?.let { isSource ->
        AlertDialog(
            onDismissRequest = { pickingSource = null },
            title = { Text(stringResource(if (isSource) R.string.choose_source_language else R.string.choose_target_language)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StudyLanguage.entries.forEach { lang ->
                        val selected = lang == if (isSource) source else target
                        Text(
                            text = "${lang.zhName} · ${lang.nativeName}",
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) Color(0xFF4F46E5) else Color(0xFF0F172A),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0xFFE0E7FF) else Color.Transparent)
                                .clickable {
                                    if (isSource) onSourceChange(lang) else onTargetChange(lang)
                                    pickingSource = null
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pickingSource = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}


@Composable
private fun DictionaryPackRow(source: StudyLanguage, target: StudyLanguage) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isBuiltin = source == StudyLanguage.ENGLISH && target == StudyLanguage.CHINESE
    var refreshTick by remember(source, target) { mutableIntStateOf(0) }
    var downloading by remember(source, target) { mutableStateOf(false) }
    var progressPercent by remember(source, target) { mutableIntStateOf(0) }
    val ready = remember(source, target, refreshTick) {
        DictionaryPack.isReady(context, source, target)
    }
    val sizeBytes = remember(source, target, refreshTick) {
        DictionaryPack.sizeBytes(context, source, target)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF8FAFC))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.dict_pack_title) +
                    " · ${source.nativeName} → ${target.nativeName}",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A)
            )
            Text(
                text = when {
                    isBuiltin -> stringResource(R.string.dict_pack_builtin)
                    downloading -> stringResource(
                        R.string.dict_pack_downloading, progressPercent
                    )
                    ready -> stringResource(
                        R.string.dict_pack_downloaded,
                        ModelCatalog.formatBytes(sizeBytes)
                    )
                    else -> stringResource(R.string.dict_pack_not_downloaded)
                },
                fontSize = 11.sp,
                color = Color(0xFF64748B)
            )
        }
        if (!isBuiltin && ready && !downloading) {
            TextButton(onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        DictionaryPack.delete(context, source, target)
                    }
                    refreshTick++
                    Toast.makeText(
                        context, R.string.dict_pack_deleted, Toast.LENGTH_SHORT
                    ).show()
                }
            }) { Text(stringResource(R.string.dict_pack_delete)) }
        }
        if (!isBuiltin && !ready) {
            TextButton(
                enabled = !downloading,
                onClick = {
                    downloading = true
                    progressPercent = 0
                    scope.launch {
                        val result = runCatching {
                            DictionaryPack.download(context, source, target) { done, total ->
                                if (total > 0) {
                                    progressPercent =
                                        (done * 100 / total).toInt().coerceIn(0, 100)
                                }
                            }
                        }
                        downloading = false
                        refreshTick++
                        if (result.isSuccess) {
                            Toast.makeText(
                                context, R.string.dict_pack_ready, Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.dict_pack_failed,
                                    result.exceptionOrNull()?.message ?: "error"
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            ) {
                Text(
                    if (downloading) {
                        stringResource(R.string.dict_pack_downloading, progressPercent)
                    } else {
                        stringResource(R.string.dict_pack_download)
                    }
                )
            }
        }
    }
}

@Composable
private fun LanguageChip(lang: StudyLanguage, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFEEF2FF))
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(lang.zhName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF312E81))
        Text(lang.nativeName, fontSize = 11.sp, color = Color(0xFF6366F1))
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
                                    text = stringResource(R.string.engine_active),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF4338CA),
                                    lineHeight = 11.sp
                                )
                            }
                        }
                    }
                    Text(
                        text = "${stringResource(type.labelRes)} · ${type.sizeLabel}",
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
                text = stringResource(type.descriptionRes),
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
                                text = stringResource(R.string.engine_switch),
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
                            text = stringResource(R.string.engine_delete_free),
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
                        text = stringResource(R.string.engine_downloading_speed, speedText),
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
                    text = stringResource(R.string.engine_pause_resume),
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
                    text = stringResource(R.string.engine_continue_download, percent),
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
                    text = stringResource(R.string.engine_download_online, type.sizeLabel),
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
                if (freed > 0L) context.getString(R.string.clean_result_freed, label, ModelCatalog.formatBytes(freed)) else context.getString(R.string.clean_result_nothing, label),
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
            text = stringResource(R.string.storage_title),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF0F172A)
        )
        Text(
            text = stringResource(R.string.storage_desc),
            fontSize = 10.sp,
            color = Color(0xFF64748B),
            modifier = Modifier.padding(top = 2.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        val current = stats
        if (current == null) {
            Text(text = stringResource(R.string.storage_calculating), fontSize = 11.sp, color = Color(0xFF94A3B8))
        } else {
            StorageRow(stringResource(R.string.storage_temp_cache), current.cacheBytes)
            StorageRow(stringResource(R.string.storage_partial_downloads), current.partialDownloadBytes)
            StorageRow(stringResource(R.string.storage_dict_cache), current.dictionaryBytes)
            StorageRow(stringResource(R.string.storage_dict_packs), current.dictionaryPackBytes)
            StorageRow(stringResource(R.string.storage_downloaded_models), current.modelBytes)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StorageButton(text = stringResource(R.string.clean_cache), primary = false) {
                clean({ CacheCleaner.clearTransientCache(context) }, context.getString(R.string.cache_cleaned))
            }
            StorageButton(text = stringResource(R.string.clean_partial), primary = false) {
                clean({ CacheCleaner.clearPartialDownloads(context) }, context.getString(R.string.partial_cleaned))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        StorageButton(text = stringResource(R.string.clean_all_cache), primary = true) { showConfirm = true }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(stringResource(R.string.clean_all_title), fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
stringResource(R.string.clean_all_desc)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    clean({ CacheCleaner.clearAllCaches(context) }, context.getString(R.string.all_cache_cleaned))
                }) { Text(stringResource(R.string.clean)) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text(stringResource(R.string.cancel)) }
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
                    text = stringResource(R.string.offset_title),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = stringResource(R.string.offset_desc),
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
                text = stringResource(R.string.offset_earlier),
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
                text = stringResource(R.string.offset_later),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF94A3B8)
            )
        }
    }
}