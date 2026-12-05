package com.echoguard.app.core.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.HotwordSemanticParser
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 端侧离线中文票据/排号单 OCR 引擎（Google ML Kit Bundled 中文模型）。
 *
 * 100% 离线随包安装，无需网络即可对拍下的奶茶排号小票、火车票、医院候诊单进行文本识别，
 * 并自动联动 HotwordSemanticParser 提炼为动态监听热词。
 */
class TicketOcrEngine {

    data class OcrExtractionResult(
        val rawText: String,
        val candidates: List<ExtractedTaskCandidate>
    )

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /** 对图像 Bitmap 执行端侧离线中文识别并提取监听热词。 */
    suspend fun recognizeBitmap(bitmap: Bitmap): Result<OcrExtractionResult> = runCatching {
        val image = InputImage.fromBitmap(bitmap, 0)
        val textResult = suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    if (cont.isActive) cont.resume(visionText.text)
                }
                .addOnFailureListener { exc ->
                    if (cont.isActive) cont.resumeWithException(exc)
                }
        }
        val candidates = HotwordSemanticParser.parse(textResult)
        OcrExtractionResult(
            rawText = textResult.trim(),
            candidates = candidates
        )
    }

    fun release() {
        runCatching { recognizer.close() }
    }
}

/**
 * 样票渲染器：用于“样票一键 OCR 实测”，真实在内存中绘制高仿真小票/车票/医院候诊单 Bitmap，
 * 送入真实的 ML Kit 离线中文 OCR 引擎走完端到端图像识别链路。
 */
object SampleTicketBitmapGenerator {

    enum class SampleType(val title: String) {
        MILK_TEA_RECEIPT("奶茶排号小票 (A38)"),
        RAILWAY_TICKET("高铁电子客票 (南京南站)"),
        HOSPITAL_QUEUE("校医院候诊单 (B106)")
    }

    fun createSampleBitmap(type: SampleType): Bitmap {
        val width = 880
        val height = 640
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 42f
            typeface = Typeface.DEFAULT_BOLD
        }
        val bigCodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 86f
            typeface = Typeface.DEFAULT_BOLD
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 32f
        }
        val linePaint = Paint().apply {
            color = Color.LTGRAY
            strokeWidth = 3f
        }

        when (type) {
            SampleType.MILK_TEA_RECEIPT -> {
                canvas.drawText("喜茶 HEYTEA 取茶凭证", 64f, 88f, titlePaint)
                canvas.drawLine(64f, 118f, width - 64f, 118f, linePaint)
                canvas.drawText("取餐码: A38", 64f, 228f, bigCodePaint)
                canvas.drawText("商品: 多肉葡萄(少冰少甜) x1", 64f, 320f, bodyPaint)
                canvas.drawText("门店: 大学城商业街店", 64f, 378f, bodyPaint)
                canvas.drawText("状态: 正在制作中，请留意门店叫号", 64f, 436f, bodyPaint)
                canvas.drawText("提示: 预计等待 8 分钟，取餐后自动结束监听", 64f, 510f, bodyPaint)
            }
            SampleType.RAILWAY_TICKET -> {
                canvas.drawText("中国铁路电子客票行程单", 64f, 88f, titlePaint)
                canvas.drawLine(64f, 118f, width - 64f, 118f, linePaint)
                canvas.drawText("G7012  上海站 -> 南京南站", 64f, 206f, titlePaint)
                canvas.drawText("检票口: 12B", 64f, 312f, bigCodePaint)
                canvas.drawText("发车时间: 16:40   座位: 05车12F", 64f, 396f, bodyPaint)
                canvas.drawText("候车提醒: 请注意站台及检票口变更广播", 64f, 466f, bodyPaint)
            }
            SampleType.HOSPITAL_QUEUE -> {
                canvas.drawText("校医院门诊排队候诊单", 64f, 88f, titlePaint)
                canvas.drawLine(64f, 118f, width - 64f, 118f, linePaint)
                canvas.drawText("就诊号: B106", 64f, 228f, bigCodePaint)
                canvas.drawText("科室: 全科门诊 2诊室", 64f, 320f, bodyPaint)
                canvas.drawText("前方等候: 3 人（预计 6 分钟）", 64f, 378f, bodyPaint)
                canvas.drawText("请在大厅候诊区等候语音叫号", 64f, 446f, bodyPaint)
            }
        }
        return bmp
    }
}
