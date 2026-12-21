package com.immersion.learn

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class StudyState(
    val bilingual: Boolean = false,
    val floatingBilingual: Boolean = false,
    val translationReady: Boolean = false,
    val downloading: Boolean = false,
    val translations: Map<String, String> = emptyMap(),
    val failedTranslations: Set<String> = emptySet(),
    val translationError: String? = null,
    val lookupWord: String? = null,
    val lookupSentence: String = "",
    val lookupTranslation: String = "",
    val dictionary: DictionaryWord? = null,
    val lookupLoading: Boolean = false,
    val saved: Boolean = false,
    val lookupError: String? = null
)

class StudyViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = StudyDatabase.get(application).studyDao()
    private val dictionary = LocalDictionary(application)
    private val mutable = MutableStateFlow(StudyState())
    val state = mutable.asStateFlow()
    val words = dao.vocabulary().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val translator = Translation.getClient(TranslatorOptions.Builder()
        .setSourceLanguage(TranslateLanguage.ENGLISH)
        .setTargetLanguage(TranslateLanguage.CHINESE).build())
    private var download: Job? = null
    private var lookup: Job? = null
    private val requests = Channel<List<String>>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            var batch = requests.receive()
            worker@ while (true) {
                for (text in batch) {
                    if ((mutable.value.bilingual || mutable.value.floatingBilingual) && mutable.value.translationReady &&
                        text !in mutable.value.translations && text !in mutable.value.failedTranslations) {
                        try {
                            val cacheKey = "v2:$text"
                            val result = dao.translation(cacheKey) ?: run {
                                val address = TranslationPhrases.extract(text)
                                if (address == null) translator.translate(text).await()
                                else if (address.remainder.isBlank()) address.prefix + "。"
                                else address.prefix + "，" + translator.translate(
                                    address.remainder.replaceFirstChar { it.uppercaseChar() }).await()
                            }.also {
                                dao.saveTranslation(TranslationEntry(cacheKey, it))
                            }
                            mutable.update { it.copy(translations = (it.translations + (text to result))
                                .entries.toList().takeLast(128).associate { entry -> entry.toPair() }) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) {
                            mutable.update { it.copy(failedTranslations = it.failedTranslations + text) }
                        }
                    }
                    val newer = requests.tryReceive().getOrNull()
                    if (newer != null) {
                        batch = newer
                        continue@worker
                    }
                }
                batch = requests.receive()
            }
        }
    }

    fun setBilingual(enabled: Boolean) {
        mutable.update { it.copy(bilingual = enabled, translationError = null) }
        updateTranslationDemand()
    }

    fun setFloatingBilingual(enabled: Boolean) {
        mutable.update { it.copy(floatingBilingual = enabled, translationError = null) }
        updateTranslationDemand()
    }

    private fun updateTranslationDemand() {
        val enabled = mutable.value.bilingual || mutable.value.floatingBilingual
        if (!enabled) requests.trySend(emptyList())
        if (enabled && !mutable.value.translationReady && download?.isActive != true) {
            download = viewModelScope.launch {
                mutable.update { it.copy(downloading = true) }
                try {
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                    mutable.update { it.copy(translationReady = true, downloading = false) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    mutable.update { it.copy(downloading = false, translationError = "翻译模型下载失败，请检查网络后重试") }
                }
            }
        }
    }

    fun prepareTranslations(sentences: List<Sentence>, current: Int) {
        if ((!mutable.value.bilingual && !mutable.value.floatingBilingual) || !mutable.value.translationReady) return
        requests.trySend(sentences.drop(current.coerceAtLeast(0)).take(7)
            .filter { it.finalized }.map { it.text }.distinct())
    }

    fun retryTranslation(text: String) {
        mutable.update { it.copy(failedTranslations = it.failedTranslations - text) }
        requests.trySend(listOf(text))
    }

    fun lookup(word: String, sentence: String, sentenceTranslation: String = "") {
        lookup?.cancel()
        mutable.update { it.copy(lookupWord = word, lookupSentence = sentence,
            lookupTranslation = sentenceTranslation, dictionary = null,
            lookupLoading = true, saved = false, lookupError = null) }
        lookup = viewModelScope.launch {
            try {
                val entry = dictionary.lookup(word)
                val saved = entry?.let { dao.findWord(it.word) } != null
                mutable.update { it.copy(dictionary = entry, lookupLoading = false, saved = saved,
                    lookupError = if (entry == null) "本地词典未收录此词" else null) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                mutable.update { it.copy(lookupLoading = false, lookupError = "查词失败") }
            }
        }
    }

    fun closeLookup() {
        lookup?.cancel()
        mutable.update { it.copy(lookupWord = null) }
    }

    fun saveWord() {
        val word = mutable.value.dictionary ?: return
        val sentence = mutable.value.lookupSentence
        val sentenceTranslation = mutable.value.lookupTranslation
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            dao.insertWord(VocabularyEntry(word.word, word.phonetic, word.partOfSpeech,
                word.definition, sentence, sentenceTranslation, sentence, now))
            mutable.update { it.copy(saved = true) }
        }
    }

    fun review(word: VocabularyEntry, remembered: Boolean) {
        viewModelScope.launch { dao.updateWord(word.reviewed(remembered)) }
    }
    fun delete(word: VocabularyEntry) {
        viewModelScope.launch { dao.deleteWord(word.word) }
    }

    override fun onCleared() {
        requests.close()
        translator.close()
        super.onCleared()
    }
}
