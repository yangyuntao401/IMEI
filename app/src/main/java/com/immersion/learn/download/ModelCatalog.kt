package com.immersion.learn.download

import android.content.Context
import com.immersion.learn.EngineType
import java.io.File

data class ModelFile(val name: String, val bytes: Long)

/** 模型文件清单与 ModelScope 直链（实际文件大小来自 ModelScope API）。 */
object ModelCatalog {
    private val QWEN_05B_FILES = listOf(
        ModelFile("config.json", 200L),
        ModelFile("llm_config.json", 2_903L),
        ModelFile("llm.mnn", 681_000L),
        ModelFile("llm.mnn.json", 1_593_060L),
        ModelFile("llm.mnn.weight", 262_882_442L),
        ModelFile("tokenizer.mtok", 4_109_683L),
        ModelFile("embeddings_bf16.bin", 272_269_312L)
    )

    private val QWEN_15B_FILES = listOf(
        ModelFile("config.json", 200L),
        ModelFile("llm_config.json", 3_158L),
        ModelFile("llm.mnn", 1_243_656L),
        ModelFile("llm.mnn.json", 2_987_023L),
        ModelFile("llm.mnn.weight", 820_955_378L),
        ModelFile("tokenizer.mtok", 4_109_683L)
    )

    private val FILES: Map<EngineType, List<ModelFile>> = mapOf(
        EngineType.QWEN_05B to QWEN_05B_FILES,
        EngineType.QWEN_15B to QWEN_15B_FILES
    )

    fun files(type: EngineType): List<ModelFile> = FILES[type].orEmpty()

    fun totalBytes(type: EngineType): Long = files(type).sumOf { it.bytes }

    fun isDownloadable(type: EngineType): Boolean = type != EngineType.ML_KIT && files(type).isNotEmpty()

    fun modelDir(context: Context, type: EngineType): File =
        File(context.applicationContext.filesDir, "models/${type.modelFolder}")

    fun readyFlag(context: Context, type: EngineType): File = File(modelDir(context, type), READY_FLAG)

    fun hasAllFiles(context: Context, type: EngineType): Boolean {
        if (type == EngineType.ML_KIT) return true
        val dir = modelDir(context, type)
        return files(type).all { f ->
            val file = File(dir, f.name)
            file.isFile && file.length() == f.bytes
        }
    }

    fun isReady(context: Context, type: EngineType): Boolean {
        if (type == EngineType.ML_KIT) return true
        if (!readyFlag(context, type).isFile) return false
        return hasAllFiles(context, type)
    }

    /** 已落盘进度：完整文件 + 断点续传留下的 .tmp 未完成部分，用于暂停后继续下载的百分比恢复。 */
    fun localProgressBytes(context: Context, type: EngineType): Long {
        val dir = modelDir(context, type)
        return files(type).sumOf { f ->
            val target = File(dir, f.name)
            if (target.isFile && target.length() == f.bytes) {
                f.bytes
            } else {
                val part = File(dir, "${f.name}.tmp")
                if (part.isFile) part.length().coerceIn(0L, f.bytes) else 0L
            }
        }
    }

    /**
     * Download sources in preference order. Hugging Face (taobao-mnn) first:
     * its CDN is much faster outside China; ModelScope is the fallback.
     * Both host byte-identical files (sizes in the catalog match both).
     */
    fun modelUrls(type: EngineType, file: ModelFile): List<String> {
        val folder = when (type) {
            EngineType.QWEN_05B -> "Qwen2.5-0.5B-Instruct-MNN"
            EngineType.QWEN_15B -> "Qwen2.5-1.5B-Instruct-MNN"
            EngineType.ML_KIT -> ""
        }
        return listOf(
            "https://huggingface.co/taobao-mnn/$folder/resolve/main/${file.name}",
            "https://modelscope.cn/models/${type.repoId}/resolve/master/${file.name}"
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0) else String.format("%.0f MB", mb)
    }

    const val READY_FLAG = "ready.flag"
}