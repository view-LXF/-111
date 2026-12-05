package com.echoguard.app.core.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream

/**
 * 端侧离线语音模型资产安装器。
 *
 * 将内置于 APK `assets/vosk-model-cn/` 下的中文流式声学模型一次性解压到应用私有目录，
 * 校验 `model_version.txt` 匹配后二次启动秒级跳过，全程断网零依赖。
 */
object AssetModelInstaller {
    private val installMutex = Mutex()

    private const val ASSET_MODEL_DIR = "vosk-model-cn"
    private const val EXPECTED_VERSION = "small-cn-0.22"

    sealed interface InstallState {
        data object Idle : InstallState
        data class Installing(val progressPercent: Int, val detail: String) : InstallState
        data class Ready(val modelDir: File) : InstallState
        data class Failed(val errorMessage: String) : InstallState
    }

    /**
     * 确保离线中文模型已就绪并返回本地绝对路径目录。
     */
    suspend fun ensureVoskModelReady(
        context: Context,
        onProgress: (Int, String) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        installMutex.withLock { runCatching {
            val targetDir = File(context.filesDir, ASSET_MODEL_DIR)
            val versionFile = File(targetDir, "model_version.txt")
            val finalMdl = File(targetDir, "am/final.mdl")

            if (versionFile.exists() && finalMdl.exists() && finalMdl.length() > 1_000_000L &&
                listOf("graph/HCLr.fst", "graph/Gr.fst", "ivector/final.ie").all { File(targetDir, it).length() > 0 }) {
                val ver = versionFile.readText().trim()
                if (ver == EXPECTED_VERSION) {
                    onProgress(100, "离线语音模型已校验就绪")
                    return@runCatching targetDir
                }
            }

            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()

            val assetManager = context.assets
            val allFiles = mutableListOf<String>()
            collectAssetFiles(assetManager, ASSET_MODEL_DIR, allFiles)
            if (allFiles.isEmpty()) {
                error("APK assets/$ASSET_MODEL_DIR 下未找到离线模型文件")
            }

            val total = allFiles.size
            var lastReportedPct = 0
            allFiles.forEachIndexed { index, assetRelPath ->
                val relativeOut = assetRelPath.removePrefix("$ASSET_MODEL_DIR/")
                val outFile = File(targetDir, relativeOut)
                outFile.parentFile?.mkdirs()
                assetManager.open(assetRelPath).use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output, bufferSize = 128 * 1024)
                    }
                }
                val pct = (((index + 1) * 100) / total).coerceIn(1, 100)
                if (pct - lastReportedPct >= 4 || pct == 100) {
                    lastReportedPct = pct
                    onProgress(pct, "正在部署离线语音引擎 ($pct%)")
                }
            }

            if (!finalMdl.exists()) {
                error("离线模型部署校验失败：缺少 am/final.mdl")
            }
            targetDir
        } }
    }

    /** 将压缩打包在 APK assets 中的 Dolphin 方言模型流式部署至应用私有目录，支持本地文件映射加载。 */
    suspend fun ensureDialectModelReady(context: Context): Result<File> = withContext(Dispatchers.IO) {
        installMutex.withLock { runCatching {
            val targetDir = File(context.filesDir, "dolphin-dialect")
            val modelFile = File(targetDir, "model.int8.onnx")
            val tokensFile = File(targetDir, "tokens.txt")
            if (modelFile.exists() && modelFile.length() > 50_000_000L &&
                tokensFile.exists() && tokensFile.length() > 100_000L) {
                return@runCatching targetDir
            }
            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            val assetManager = context.assets
            for (name in listOf("model.int8.onnx", "tokens.txt")) {
                val outFile = File(targetDir, name)
                assetManager.open("dolphin-dialect/$name").use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output, bufferSize = 128 * 1024)
                    }
                }
            }
            if (!modelFile.exists() || !tokensFile.exists()) {
                error("Dolphin 方言模型部署失败")
            }
            targetDir
        } }
    }

    private fun collectAssetFiles(
        assetManager: android.content.res.AssetManager,
        path: String,
        collector: MutableList<String>
    ) {
        val children = assetManager.list(path) ?: return
        if (children.isEmpty()) {
            collector.add(path)
        } else {
            for (child in children) {
                collectAssetFiles(assetManager, "$path/$child", collector)
            }
        }
    }
}
