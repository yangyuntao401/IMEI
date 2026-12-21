package com.immersion.learn

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val englishWord = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")

@Composable
fun CaptionWords(text: String, onWord: (String) -> Unit) {
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val callback by rememberUpdatedState(onWord)
    Text(text, Modifier.fillMaxWidth().pointerInput(text) {
        detectTapGestures { point ->
            val offset = layout?.getOffsetForPosition(point) ?: return@detectTapGestures
            englishWord.findAll(text).firstOrNull { offset in it.range || offset - 1 in it.range }
                ?.let { callback(it.value) }
        }
    }, color = Color.White, fontSize = 17.sp, lineHeight = 23.sp, onTextLayout = { layout = it })
}

@Composable
fun WordDialog(state: StudyState, onClose: () -> Unit, onSave: () -> Unit) {
    val word = state.lookupWord ?: return
    AlertDialog(onDismissRequest = onClose, title = { Text(word, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.lookupLoading) CircularProgressIndicator()
                state.lookupError?.let { Text(it) }
                state.dictionary?.let { entry ->
                    if (entry.word != word.lowercase()) Text("原形 " + entry.word)
                    if (entry.phonetic.isNotBlank()) Text("/" + entry.phonetic + "/")
                    if (entry.partOfSpeech.isNotBlank()) Text("词性 " + entry.partOfSpeech)
                    Text(entry.definition)
                    if (entry.phrases.isNotEmpty()) {
                        Text("常用搭配", fontWeight = FontWeight.Bold)
                        Text(entry.phrases.joinToString(" · "))
                    }
                    Text("视频原句", fontWeight = FontWeight.Bold)
                    Text(state.lookupSentence)
                }
            }
        }, confirmButton = {
            TextButton(onClick = onSave, enabled = state.dictionary != null && !state.saved) {
                Text(if (state.saved) "已收藏" else "收藏生词")
            }
        }, dismissButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
fun VocabularyScreen(words: List<VocabularyEntry>, reviewing: Boolean, setReviewing: (Boolean) -> Unit,
    onBack: () -> Unit, onReview: (VocabularyEntry, Boolean) -> Unit, onDelete: (VocabularyEntry) -> Unit) {
    var deleting by remember { mutableStateOf<VocabularyEntry?>(null) }
    val due = words.firstOrNull { it.dueAt <= System.currentTimeMillis() }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(if (reviewing) "生词复习" else "生词本", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(48.dp))
        }
        Spacer(Modifier.height(16.dp))
        if (reviewing) {
            if (due == null) {
                Text("暂无到期词汇")
                TextButton(onClick = { setReviewing(false) }) { Text("返回生词本") }
            } else {
                key(due.word) {
                    var show by remember { mutableStateOf(false) }
                    Surface(tonalElevation = 2.dp) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(due.word, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            if (show) {
                                Text(due.definition)
                                Text(due.sourceSentence)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { onReview(due, false); show = false }) { Text("不记得") }
                                    Button(onClick = { onReview(due, true); show = false }) { Text("记得") }
                                }
                            } else Button(onClick = { show = true }) { Text("查看释义") }
                        }
                    }
                }
            }
        } else {
            Button(onClick = { setReviewing(true) }, enabled = due != null) { Text("复习到期生词") }
            Text("已收藏 " + words.size + " 个单词", Modifier.padding(vertical = 12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(words, key = { it.word }) { word ->
                    Surface(tonalElevation = 1.dp) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text(word.word, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(word.definition)
                            Text(word.sourceSentence, fontSize = 13.sp)
                            TextButton(onClick = { deleting = word }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { word ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除生词") },
            text = { Text("删除 " + word.word + "？") },
            confirmButton = { TextButton(onClick = { onDelete(word); deleting = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
}
