package com.immersion.learn.ui
import com.immersion.learn.R
import androidx.compose.ui.res.stringResource

import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.immersion.learn.data.StudyDatabase
import com.immersion.learn.data.VocabularyEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 生词本 Tab：CSV 导出、搜索、遮挡释义复习模式、删除、空态提示。 */
@Composable
fun VocabScreen(
    words: List<VocabularyEntry>,
    query: String,
    onQueryChange: (String) -> Unit,
    maskMode: Boolean,
    onMaskModeChange: (Boolean) -> Unit,
    revealed: List<String>,
    onRevealedChange: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val dao = remember { StudyDatabase.get(context).vocabularyDao() }
    val scope = rememberCoroutineScope()
    var pendingExportCsv by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        val csv = pendingExportCsv
        pendingExportCsv = null
        if (uri == null || csv == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        // UTF-8 BOM so Excel opens Chinese definitions correctly.
                        output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                        output.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error(context.getString(R.string.export_open_failed))
                }
            }.isSuccess
            Toast.makeText(
                context,
                context.getString(if (ok) R.string.export_done else R.string.export_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val filtered = remember(words, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) words else words.filter { entry ->
            val example = entry.example.ifBlank { entry.sourceSentence }
            entry.word.lowercase().contains(q) ||
                entry.phonetic.lowercase().contains(q) ||
                entry.partOfSpeech.lowercase().contains(q) ||
                entry.definition.lowercase().contains(q) ||
                example.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.vocab_count, words.size),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF475569)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip(text = stringResource(R.string.export_csv)) {
                    if (words.isEmpty()) {
                        Toast.makeText(context, R.string.vocab_empty_toast, Toast.LENGTH_SHORT).show()
                    } else {
                        pendingExportCsv = buildVocabCsv(words)
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        exportLauncher.launch("immersionlearn-vocab-$stamp.csv")
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        SearchField(
            value = query,
            onValueChange = onQueryChange
        )
        Spacer(modifier = Modifier.height(12.dp))
        BlurModeCard(
            maskMode = maskMode,
            onToggle = { onMaskModeChange(!maskMode) }
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.vocab_no_match),
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 6.dp)
            ) {
                items(filtered, key = { it.word }) { entry ->
                    VocabCard(
                        entry = entry,
                        maskMode = maskMode,
                        revealed = entry.word in revealed,
                        onClickCard = {
                            val next = revealed.toMutableList()
                            if (!next.remove(entry.word)) next.add(entry.word)
                            onRevealedChange(next)
                        },
                        onDelete = {
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { dao.delete(entry.word) }
                                }
                                Toast.makeText(context, R.string.vocab_removed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFF4F46E5))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
    }
}

private fun buildVocabCsv(words: List<VocabularyEntry>): String {
    fun esc(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
    val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    val rows = mutableListOf(
        listOf(
            "word", "phonetic", "part_of_speech", "definition",
            "english_definition", "example", "source_sentence", "created_at"
        ).joinToString(",") { esc(it) }
    )
    words.forEach { entry ->
        rows.add(
            listOf(
                entry.word,
                entry.phonetic,
                entry.partOfSpeech,
                entry.definition,
                entry.englishDefinition,
                entry.example,
                entry.sourceSentence,
                dateFormat.format(Date(entry.createdAt))
            ).joinToString(",") { esc(it) }
        )
    }
    return rows.joinToString("\r\n") + "\r\n"
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = Color(0xFF0F172A),
                fontSize = 12.sp,
                lineHeight = 16.sp
            ),
            cursorBrush = SolidColor(Color(0xFF4F46E5)),
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .border(
                            width = 1.dp,
                            color = if (focused) Color(0xFF6366F1) else Color(0xFFE2E8F0),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(start = 34.dp, end = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = stringResource(R.string.vocab_search_hint),
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1
                        )
                    }
                    inner()
                }
            }
        )
        SearchIcon(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp)
                .size(15.dp)
        )
    }
}

@Composable
private fun BlurModeCard(
    maskMode: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .border(1.dp, Color(0xCCE2E8F0), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = stringResource(R.string.vocab_mask_title),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1E293B)
            )
            Text(
                text = stringResource(R.string.vocab_mask_desc),
                fontSize = 10.sp,
                color = Color(0xFF64748B),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        ToggleSwitch(
            checked = maskMode,
            onCheckedChange = { onToggle() },
            activeColor = Color(0xFF4F46E5)
        )
    }
}

@Composable
private fun VocabCard(
    entry: VocabularyEntry,
    maskMode: Boolean,
    revealed: Boolean,
    onClickCard: () -> Unit,
    onDelete: () -> Unit
) {
    val blurred = maskMode && !revealed
    val example = entry.example.trim().ifEmpty { entry.sourceSentence.trim() }
    val phonetic = entry.phonetic.trim().let { ph ->
        if (ph.isEmpty()) "" else if (ph.startsWith("/")) ph else "/$ph/"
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
            .clickable(enabled = maskMode, onClick = onClickCard)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.word,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF0F172A),
                    maxLines = 1
                )
                if (phonetic.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = phonetic,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.SansSerif,
                        color = Color(0xFF4F46E5),
                        maxLines = 1
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (entry.partOfSpeech.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFF1F5F9))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = entry.partOfSpeech.trim(),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF475569),
                            maxLines = 1
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDelete),
                    contentAlignment = Alignment.Center
                ) {
                    TrashIcon(modifier = Modifier.size(16.dp), color = Color(0xFF94A3B8))
                }
            }
        }

        Text(
            text = entry.definition.trim().ifEmpty { entry.englishDefinition.trim() },
            modifier = Modifier
                .padding(top = 6.dp)
                .then(
                    when {
                        !blurred -> Modifier
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> Modifier.blur(6.dp)
                        else -> Modifier.alpha(0.18f)
                    }
                ),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF334155),
            lineHeight = 17.sp
        )

        if (example.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFF8FAFC))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "\"$example\"",
                    fontSize = 10.5.sp,
                    fontStyle = FontStyle.Italic,
                    color = Color(0xFF64748B),
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun Text(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    fontFamily: FontFamily? = null,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE
) {
    androidx.compose.material3.Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        lineHeight = lineHeight,
        maxLines = maxLines
    )
}