package com.immersion.learn.download

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.immersion.learn.App
import com.immersion.learn.EngineType
import com.immersion.learn.HttpClients
import com.immersion.learn.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** ModelScope 断点续传下载管理器：WorkManager 调度 + OkHttp Range，支持后台/重启续传。 */
object ModelDownloadManager {
    const val KEY_ENGINE = "engine"
    const val KEY_FILE = "file"
    const val KEY_FILE_INDEX = "file_index"
    const val KEY_FILE_COUNT = "file_count"
    const val KEY_DOWNLOADED = "downloaded_bytes"
    const val KEY_TOTAL = "total_bytes"
    const val KEY_SPEED = "speed_mbps"
    const val KEY_ERROR = "error"
    private const val TAG = "model_download"

    fun uniqueWorkName(type: EngineType): String = "${TAG}_${type.storageKey}"

    fun enqueue(context: Context, type: EngineType) {
        if (!ModelCatalog.isDownloadable(type)) return
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(KEY_ENGINE to type.storageKey))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(uniqueWorkName(type), ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context, type: EngineType) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueWorkName(type))
    }

    fun observe(context: Context, type: EngineType) =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkLiveData(uniqueWorkName(type))

    fun observeFlow(context: Context, type: EngineType) =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkFlow(uniqueWorkName(type))

    fun delete(context: Context, type: EngineType) {
        if (!ModelCatalog.isDownloadable(type)) return
        cancel(context, type)
        val dir = ModelCatalog.modelDir(context, type)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun progressFraction(downloaded: Long, total: Long): Float =
        if (total <= 0L) 0f else (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val engine = EngineType.fromKey(inputData.getString(ModelDownloadManager.KEY_ENGINE))
        if (!ModelCatalog.isDownloadable(engine)) return@withContext Result.failure()
        val dir = ModelCatalog.modelDir(applicationContext, engine)
        if (!dir.exists() && !dir.mkdirs()) {
            return@withContext Result.failure(errorData(applicationContext.getString(R.string.download_no_dir)))
        }
        val flag = File(dir, ModelCatalog.READY_FLAG)
        if (flag.exists()) flag.delete()

        val files = ModelCatalog.files(engine)
        val totalAll = ModelCatalog.totalBytes(engine)
        // completed counts only files finished in this run's loop below;
        // pre-existing complete files are added there, not here (double count).
        var completed = 0L
        Log.i("IMEI", "model download start engine=$engine total=$totalAll")
        showForeground(engine, files.firstOrNull()?.name.orEmpty(), completed, totalAll)
        emitProgress(engine, files.firstOrNull()?.name.orEmpty(), 0, files.size, completed, totalAll, 0.0)

        try {
            files.forEachIndexed { index, file ->
                if (isStopped) return@withContext Result.failure(errorData(applicationContext.getString(R.string.download_cancelled)))
                val target = File(dir, file.name)
                val part = File(dir, "${file.name}.tmp")
                if (target.isFile && target.length() == file.bytes) {
                    completed += file.bytes
                    emitProgress(engine, file.name, index, files.size, completed, totalAll, 0.0)
                    return@forEachIndexed
                }
                if (target.exists() && target.length() != file.bytes) target.delete()
                var existing = if (part.isFile) part.length() else 0L
                if (existing > file.bytes) {
                    part.delete()
                    existing = 0L
                }
                val result = downloadFile(engine, file, part, existing, index, files.size, completed, totalAll)
                if (result != DownloadOutcome.DONE) {
                    if (isStopped) return@withContext Result.failure(errorData(applicationContext.getString(R.string.download_cancelled)))
                    return@withContext when (result) {
                        DownloadOutcome.RETRY -> Result.retry()
                        else -> Result.failure(errorData(applicationContext.getString(R.string.download_failed_file, file.name)))
                    }
                }
                if (part.length() != file.bytes) {
                    return@withContext if (part.length() < file.bytes) Result.retry()
                    else Result.failure(errorData(applicationContext.getString(R.string.download_size_check_failed, file.name)))
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    return@withContext Result.failure(errorData(applicationContext.getString(R.string.download_save_failed, file.name)))
                }
                completed += file.bytes
                emitProgress(engine, file.name, index, files.size, completed, totalAll, 0.0)
            }
            if (!ModelCatalog.hasAllFiles(applicationContext, engine)) {
                return@withContext Result.retry()
            }
            flag.writeText("ready\n${System.currentTimeMillis()}\n$totalAll")
            Result.success(
                workDataOf(
                    ModelDownloadManager.KEY_ENGINE to engine.storageKey,
                    ModelDownloadManager.KEY_DOWNLOADED to totalAll,
                    ModelDownloadManager.KEY_TOTAL to totalAll
                )
            )
        } catch (e: IOException) {
            Log.w("IMEI", "model download IO error, will retry", e)
            if (isStopped) Result.failure(errorData(applicationContext.getString(R.string.download_cancelled))) else Result.retry()
        } catch (e: Throwable) {
            Log.e("IMEI", "model download failed", e)
            if (isStopped) Result.failure(errorData(applicationContext.getString(R.string.download_cancelled))) else Result.failure(errorData(e.message ?: applicationContext.getString(R.string.download_error)))
        }
    }

    private suspend fun downloadFile(
        engine: EngineType,
        modelFile: ModelFile,
        part: File,
        existingBytes: Long,
        index: Int,
        count: Int,
        completedBefore: Long,
        totalAll: Long
    ): DownloadOutcome {
        var lastOutcome = DownloadOutcome.RETRY
        var remainingBytes = existingBytes
        for (url in ModelCatalog.modelUrls(engine, modelFile)) {
            val outcome = downloadFromUrl(
                url, engine, modelFile, part, remainingBytes, index, count, completedBefore, totalAll
            )
            if (outcome == DownloadOutcome.DONE || outcome == DownloadOutcome.CANCEL) return outcome
            lastOutcome = outcome
            Log.w("IMEI", "model file ${modelFile.name} from $url -> $outcome, trying next source")
            // Partial bytes may come from a different source; sizes are
            // identical across sources so resume stays valid.
            remainingBytes = if (part.isFile) part.length().coerceAtMost(modelFile.bytes) else 0L
        }
        return lastOutcome
    }

    private suspend fun downloadFromUrl(
        url: String,
        engine: EngineType,
        modelFile: ModelFile,
        part: File,
        existingBytes: Long,
        index: Int,
        count: Int,
        completedBefore: Long,
        totalAll: Long
    ): DownloadOutcome {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
            .header("Accept", "application/octet-stream")
        if (existingBytes > 0L) builder.header("Range", "bytes=$existingBytes-")
        val call = HttpClients.downloadClient.newCall(builder.build())
        val response = try {
            call.execute()
        } catch (e: IOException) {
            return DownloadOutcome.RETRY
        }
        response.use { resp ->
            if (resp.code == 416 && existingBytes == modelFile.bytes) {
                return DownloadOutcome.DONE
            }
            if (resp.code != 200 && resp.code != 206) {
                return if (resp.code in 500..599 || resp.code == 429) DownloadOutcome.RETRY else DownloadOutcome.FAIL
            }
            val append = existingBytes > 0L && resp.code == 206
            val startBytes = if (append) existingBytes else 0L
            val body = resp.body ?: return DownloadOutcome.FAIL
            FileOutputStream(part, append).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = startBytes
                    var lastReportBytes = downloaded
                    var lastReportAt = System.currentTimeMillis()
                    var lastSpeedMbps = 0.0
                    while (true) {
                        if (isStopped) {
                            call.cancel()
                            return DownloadOutcome.CANCEL
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (downloaded - lastReportBytes >= 512 * 1024 || now - lastReportAt >= 800) {
                            val elapsedMs = (now - lastReportAt).coerceAtLeast(1L)
                            lastSpeedMbps = ((downloaded - lastReportBytes).toDouble() / (1024.0 * 1024.0)) /
                                (elapsedMs / 1000.0)
                            emitProgress(
                                engine, modelFile.name, index, count,
                                completedBefore + downloaded,
                                totalAll,
                                lastSpeedMbps
                            )
                            lastReportBytes = downloaded
                            lastReportAt = now
                        }
                    }
                    output.fd.sync()
                    emitProgress(
                        engine, modelFile.name, index, count,
                        completedBefore + downloaded, totalAll, lastSpeedMbps
                    )
                    if (downloaded < modelFile.bytes) return DownloadOutcome.RETRY
                    if (downloaded > modelFile.bytes) return DownloadOutcome.FAIL
                }
            }
        }
        return DownloadOutcome.DONE
    }

    private fun emitProgress(
        engine: EngineType,
        fileName: String,
        index: Int,
        count: Int,
        downloaded: Long,
        total: Long,
        speedMbps: Double
    ) {
        val data = workDataOf(
            ModelDownloadManager.KEY_ENGINE to engine.storageKey,
            ModelDownloadManager.KEY_FILE to fileName,
            ModelDownloadManager.KEY_FILE_INDEX to index,
            ModelDownloadManager.KEY_FILE_COUNT to count,
            ModelDownloadManager.KEY_DOWNLOADED to downloaded,
            ModelDownloadManager.KEY_TOTAL to total,
            ModelDownloadManager.KEY_SPEED to speedMbps
        )
        setProgressAsync(data)
    }

    private suspend fun showForeground(engine: EngineType, fileName: String, downloaded: Long, total: Long) {
        val notification: Notification = NotificationCompat.Builder(applicationContext, App.CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_caption)
            .setContentTitle(applicationContext.getString(R.string.download_notif_title, engine.shortLabel))
            .setContentText("${modelProgressText(downloaded, total)} · $fileName")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val info = ForegroundInfo(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        runCatching { setForegroundAsync(info).get() }
    }

    private fun modelProgressText(downloaded: Long, total: Long): String {
        if (total <= 0L) return applicationContext.getString(R.string.download_preparing)
        val percent = (downloaded * 100.0 / total).toInt().coerceIn(0, 100)
        return "$percent% (${ModelCatalog.formatBytes(downloaded)} / ${ModelCatalog.formatBytes(total)})"
    }

    private fun errorData(message: String): Data =
        workDataOf(ModelDownloadManager.KEY_ERROR to message)

    private enum class DownloadOutcome { DONE, RETRY, FAIL, CANCEL }

    companion object {
        private const val NOTIFICATION_ID = 4202
    }
}