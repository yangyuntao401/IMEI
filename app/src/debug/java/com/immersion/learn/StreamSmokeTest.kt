package com.immersion.learn

import android.app.Activity
import android.app.Instrumentation
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.tasks.await
import androidx.room.Room
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.File

class StreamSmokeTest : Instrumentation() {
    private var playback = false
    private var study = false
    private var controls = false
    private var quality = false
    private var overlay = false
    private var continuous = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        playback = arguments?.getString("mode") == "playback"
        study = arguments?.getString("mode") == "study"
        controls = arguments?.getString("mode") == "controls"
        quality = arguments?.getString("mode") == "quality"
        overlay = arguments?.getString("mode") == "overlay"
        continuous = arguments?.getString("mode") == "continuous"
        start()
    }

    override fun onStart() {
        val report = Bundle()
        var code = Activity.RESULT_CANCELED
        try {
            val context = targetContext
            if (overlay) {
                report.putString("overlay", testOverlay())
                finish(Activity.RESULT_OK, report)
                return
            }
            if (study) {
                runBlocking(Dispatchers.IO) {
                    val word = checkNotNull(LocalDictionary(context).lookup("country"))
                    check(word.definition.isNotBlank())
                    val db = Room.databaseBuilder(context, StudyDatabase::class.java, "study-smoke.db").build()
                    try {
                        val dao = db.studyDao()
                        dao.deleteWord(word.word)
                        val entry = VocabularyEntry(word.word, word.phonetic, word.partOfSpeech,
                            word.definition, "", "", "A country.", System.currentTimeMillis())
                        dao.insertWord(entry)
                        check(dao.findWord(word.word)?.definition == word.definition)
                        dao.updateWord(entry.reviewed(true))
                        check(dao.findWord(word.word)?.reviewStatus == 1)
                        dao.deleteWord(word.word)
                        report.putString("dictionaryRoom", "ok: " + word.word)
                    } finally { db.close(); context.deleteDatabase("study-smoke.db") }
                    val translator = Translation.getClient(TranslatorOptions.Builder()
                        .setSourceLanguage(TranslateLanguage.ENGLISH)
                        .setTargetLanguage(TranslateLanguage.CHINESE).build())
                    try {
                        withTimeout(90_000) {
                            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                            report.putString("translation", translator.translate("I am learning English.").await())
                        }
                    } finally { translator.close() }
                }
                finish(Activity.RESULT_OK, report)
                return
            }
            val video = File(context.cacheDir, "stream-smoke.mp4")
            context.assets.open("stream-test.mp4").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            if (continuous) {
                report.putString("continuous", testContinuous(video))
                finish(Activity.RESULT_OK, report)
                return
            }
            if (controls) {
                report.putString("controls", testControls(context.applicationContext as Application, video))
                finish(Activity.RESULT_OK, report)
                return
            }
            if (quality) {
                report.putString("quality", testQuality(context.applicationContext as Application, video))
                finish(Activity.RESULT_OK, report)
                return
            }
            if (playback) {
                report.putString("playback", testPlayback(context.applicationContext as Application, video))
                finish(Activity.RESULT_OK, report)
                return
            }
            val start = SystemClock.elapsedRealtime()
            val lines = mutableListOf<Sentence>()
            var firstTextMs = -1L
            val model = StreamingSpeechModel(context)
            val engine = StreamingSpeechEngine(model) { sentence ->
                if (firstTextMs < 0) firstTextMs = SystemClock.elapsedRealtime() - start
                if (lines.lastOrNull()?.finalized == false) lines[lines.lastIndex] = sentence
                else lines.add(sentence)
            }
            val loadMs = SystemClock.elapsedRealtime() - start
            var end = 0L
            try {
                runBlocking(Dispatchers.IO) {
                    AudioDecoder().decode(context, Uri.fromFile(video)) { offset, samples ->
                        engine.accept(offset, samples)
                        end = offset + samples.size / 16
                    }
                }
                engine.finish(end)
            } finally { engine.close(); model.close() }
            check(lines.isNotEmpty()) { "No speech recognized" }
            report.putLong("loadMs", loadMs)
            report.putLong("firstTextMs", firstTextMs)
            report.putString("result", lines.joinToString(" | ") { it.text })
            report.putLong("totalMs", SystemClock.elapsedRealtime() - start)
            code = Activity.RESULT_OK
        } catch (e: Throwable) {
            report.putString("error", e.stackTraceToString())
        }
        finish(code, report)
    }

    private fun testPlayback(application: Application, video: File): String {
        val store = ViewModelStore()
        lateinit var vm: PlayerViewModel
        runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(application))[PlayerViewModel::class.java]
            vm.player.volume = 0f
            vm.select(Uri.fromFile(video))
        }
        val start = SystemClock.elapsedRealtime()
        var firstCaptionAt = -1L
        var firstPosition = -1L
        var captions = 0
        var message: String? = null
        try {
            while (SystemClock.elapsedRealtime() - start < 40_000) {
                val state = vm.state.value
                if (state.current >= 0 && state.sentences.getOrNull(state.current) != null && state.playing) {
                    if (firstCaptionAt < 0) {
                        firstCaptionAt = SystemClock.elapsedRealtime() - start
                        firstPosition = state.position
                    }
                    captions = maxOf(captions, state.sentences.size)
                }
                message = state.message
                if (firstCaptionAt >= 0 && !state.playing && state.position >= state.duration - 200) break
                SystemClock.sleep(100)
            }
            check(firstCaptionAt >= 0) { "No caption during playback: $message" }
            return "firstCaptionMs=$firstCaptionAt firstPositionMs=$firstPosition segments=$captions"
        } finally {
            runOnMainSync { vm.pause(); store.clear() }
        }
    }

    private fun testContinuous(video: File): String {
        val model = StreamingSpeechModel(targetContext, enableEndpoints = false)
        checkNotNull(model.speaker) { "Speaker embedding model failed to load" }
        val lines = mutableListOf<Sentence>()
        val engine = StreamingSpeechEngine(model) { sentence ->
            if (lines.lastOrNull()?.finalized == false) lines[lines.lastIndex] = sentence else lines.add(sentence)
        }
        var end = 0L
        try {
            runBlocking(Dispatchers.IO) {
                AudioDecoder().decode(targetContext, Uri.fromFile(video)) { offset, samples ->
                    engine.accept(offset, samples)
                    end = offset + samples.size / 16
                }
            }
            val beforeFinish = lines.count { it.finalized }
            engine.finish(end)
            val finals = lines.filter { it.finalized }
            check(beforeFinish > 0 && finals.size >= 2) { "No incremental cuts: $lines" }
            check(finals.zipWithNext().all { (a, b) -> a.start <= b.start }) { "Non-monotonic captions" }
            val reference = "and so my fellow americans ask not what your country can do for you ask what you can do for your country"
            fun words(s: String) = Regex("[a-z]+").findAll(s.lowercase()).map { it.value }.toList()
            val ref = words(reference)
            val hyp = words(finals.joinToString(" ") { it.text })
            var row = IntArray(hyp.size + 1) { it }
            for (word in ref) {
                val next = IntArray(hyp.size + 1)
                next[0] = row[0] + 1
                for (i in hyp.indices) next[i + 1] = minOf(next[i] + 1, row[i + 1] + 1,
                    row[i] + if (word == hyp[i]) 0 else 1)
                row = next
            }
            return "cutsBeforeFinish=$beforeFinish segments=${finals.size} wordErrors=${row.last()}/${ref.size} " +
                finals.joinToString(" | ") { "${it.start}-${it.end}:${it.text}" }
        } finally { engine.close(); model.close() }
    }

    private fun testOverlay(): String {
        val context = targetContext
        if (!Settings.canDrawOverlays(context)) return "permission missing, window test skipped"
        if (FloatingSession.state.value.running) return "already running, existing session preserved"
        val activity = startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 8000
            while (!condition()) {
                check(SystemClock.elapsedRealtime() < deadline) { "Overlay timed out: ${FloatingSession.state.value}" }
                SystemClock.sleep(50)
            }
        }
        try {
            runOnMainSync { FloatingStudyService.start(activity) }
            waitFor { FloatingSession.state.value.running }
            runOnMainSync { FloatingSession.update { it.copy(expanded = true, learning = true, bilingual = true) } }
            waitFor { FloatingSession.state.value.let { it.expanded && it.learning && it.bilingual } }
            SystemClock.sleep(300)
            runOnMainSync { FloatingStudyService.stop(activity) }
            waitFor { !FloatingSession.state.value.running }
            return "service, expanded state, learning state and stop verified"
        } finally {
            runOnMainSync { FloatingStudyService.stop(activity); activity.finish() }
        }
    }

    private fun testQuality(application: Application, video: File): String {
        val store = ViewModelStore()
        lateinit var vm: PlayerViewModel
        lateinit var study: StudyViewModel
        runOnMainSync {
            val provider = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(application))
            vm = provider[PlayerViewModel::class.java]
            study = provider[StudyViewModel::class.java]
            vm.player.volume = 0f
            study.setBilingual(true)
            vm.select(Uri.fromFile(video))
        }
        val deadline = SystemClock.elapsedRealtime() + 45_000
        val paired = linkedMapOf<String, String>()
        var firstPair = -1L
        var lastState = vm.state.value
        try {
            while (SystemClock.elapsedRealtime() < deadline) {
                lastState = vm.state.value
                val index = if (lastState.current >= 0) lastState.current else lastState.navigationIndex + 1
                runOnMainSync { study.prepareTranslations(lastState.sentences, index) }
                val sentence = lastState.sentences.getOrNull(lastState.current)
                val translation = sentence?.text?.let { study.state.value.translations[it] }
                if (sentence != null && sentence.finalized && translation != null) {
                    if (firstPair < 0) firstPair = lastState.position
                    paired[sentence.text] = translation
                }
                if (lastState.duration > 0 && lastState.position >= lastState.duration - 150 && !lastState.playing) break
                SystemClock.sleep(100)
            }
            check(paired.isNotEmpty()) { "No synchronized captions: $lastState / ${study.state.value}" }
            return "firstPairPositionMs=$firstPair pairs=${paired.size} captions=" +
                paired.entries.joinToString(" | ") { "${it.key} => ${it.value}" }
        } finally {
            runOnMainSync { vm.pause(); store.clear() }
        }
    }

    private fun testControls(application: Application, video: File): String {
        val store = ViewModelStore()
        lateinit var vm: PlayerViewModel
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 20_000
            while (!condition()) {
                check(SystemClock.elapsedRealtime() < deadline) { "Control test timed out: " + vm.state.value }
                SystemClock.sleep(50)
            }
        }
        runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(application))[PlayerViewModel::class.java]
            vm.player.volume = 0f
            vm.select(Uri.fromFile(video))
        }
        try {
            waitFor { vm.state.value.playing && vm.state.value.sentences.any { it.finalized } }
            runOnMainSync { vm.setListening(true) }
            waitFor { !vm.state.value.playing && vm.state.value.position > 0 }
            val pausedAt = vm.state.value.position
            runOnMainSync { vm.togglePlay() }
            waitFor { vm.state.value.playing && vm.state.value.position > pausedAt + 100 }
            runOnMainSync { vm.pause() }
            val first = vm.state.value.sentences.first().start
            runOnMainSync { vm.seek(first); vm.navigate(1) }
            waitFor { vm.state.value.sentences.size >= 2 }
            val second = vm.state.value.sentences[1].start
            waitFor { vm.state.value.position >= second - 150 }
            return "pausedAtMs=" + pausedAt + " resumed and next verified"
        } finally {
            runOnMainSync { vm.pause(); store.clear() }
        }
    }
}
