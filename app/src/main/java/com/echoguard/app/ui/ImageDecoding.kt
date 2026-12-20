package com.echoguard.app.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

/** 在解码前限制长边，避免 Android 8 先把整张高分辨率原图读入内存。 */
internal fun ContentResolver.decodeImage(uri: Uri, maxEdge: Int): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(this, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = maxOf(info.size.width, info.size.height) / maxEdge.toFloat()
            if (scale > 1f) decoder.setTargetSize(
                (info.size.width / scale).toInt().coerceAtLeast(1),
                (info.size.height / scale).toInt().coerceAtLeast(1)
            )
        }
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0) { "无法识别图片格式" }
    options.inJustDecodeBounds = false
    options.inSampleSize = imageSampleSize(maxOf(options.outWidth, options.outHeight), maxEdge)
    val bitmap = openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: error("图片解码失败")
    // Android 8 的 BitmapFactory 不会像 ImageDecoder 一样按相机的 EXIF 方向摆正图片。
    if (options.outMimeType != "image/jpeg") return bitmap
    val orientation = try {
        openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    } catch (_: IOException) {
        null // 图片仍可用时，不因缺少或无法读取元数据而放弃识别。
    }
    val values = exifOrientationMatrix(orientation) ?: return bitmap
    val matrix = Matrix().apply { setValues(values) }
    val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
    if (upright !== bitmap) bitmap.recycle()
    return upright
}

/** Bitmap.createBitmap 会平移变换后的边界，这里只需给出横纵轴的方向。 */
internal fun exifOrientationMatrix(orientation: Int?): FloatArray? {
    fun axes(xx: Float, xy: Float, yx: Float, yy: Float) =
        floatArrayOf(xx, xy, 0f, yx, yy, 0f, 0f, 0f, 1f)
    return when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> axes(-1f, 0f, 0f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> axes(-1f, 0f, 0f, -1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> axes(1f, 0f, 0f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> axes(0f, 1f, 1f, 0f)
        ExifInterface.ORIENTATION_ROTATE_90 -> axes(0f, -1f, 1f, 0f)
        ExifInterface.ORIENTATION_TRANSVERSE -> axes(0f, -1f, -1f, 0f)
        ExifInterface.ORIENTATION_ROTATE_270 -> axes(0f, 1f, -1f, 0f)
        else -> null
    }
}

internal fun imageSampleSize(longEdge: Int, maxEdge: Int): Int {
    require(maxEdge > 0)
    var sample = 1
    while (longEdge > maxEdge.toLong() * sample && sample < (1 shl 30)) sample *= 2
    return sample
}
