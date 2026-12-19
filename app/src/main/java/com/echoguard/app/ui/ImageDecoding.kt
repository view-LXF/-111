package com.echoguard.app.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build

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
    return openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: error("图片解码失败")
}

internal fun imageSampleSize(longEdge: Int, maxEdge: Int): Int {
    require(maxEdge > 0)
    var sample = 1
    while (longEdge > maxEdge.toLong() * sample && sample < (1 shl 30)) sample *= 2
    return sample
}
