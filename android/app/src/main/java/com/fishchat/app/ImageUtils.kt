package com.fishchat.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

data class PreparedImage(
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String,
)

private val ALLOWED_IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
private const val MAX_SOURCE_BYTES = 40 * 1024 * 1024

/**
 * Reads a picked image and makes sure it fits both DSH image admission and our
 * WebSocket/history budget. Stickers that are already small and in a supported
 * format are sent byte-for-byte; larger photos are resized and re-encoded.
 */
fun prepareImageForUpload(context: Context, uri: Uri): PreparedImage? {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri)?.lowercase() ?: "image/jpeg"
    val original = try {
        resolver.openInputStream(uri)?.use { readLimited(it, MAX_SOURCE_BYTES) }
    } catch (_: Exception) {
        null
    } ?: return null
    if (original.isEmpty()) return null

    val orientation = readOrientation(context, uri)
    val fileName = displayName(context, uri) ?: "image.${extensionFor(mime)}"
    if (ALLOWED_IMAGE_TYPES.contains(mime) &&
        orientation == ExifInterface.ORIENTATION_NORMAL &&
        original.size <= MAX_IMAGE_BYTES
    ) {
        return PreparedImage(original, mime, fileName)
    }

    val compressed = compressToJpeg(original, orientation) ?: return null
    return PreparedImage(
        bytes = compressed,
        mimeType = "image/jpeg",
        fileName = fileName.substringBeforeLast('.') + ".jpg",
    )
}

private fun readLimited(input: InputStream, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > limit) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun readOrientation(context: Context, uri: Uri): Int {
    return try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }
}

private fun displayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun extensionFor(mime: String): String = when (mime) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> "jpg"
}

private fun compressToJpeg(bytes: ByteArray, orientation: Int): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val attempts = listOf(
        1600 to 85,
        1280 to 75,
        1024 to 65,
        800 to 60,
    )
    for ((maxDim, quality) in attempts) {
        var sample = 1
        while ((bounds.outWidth / sample) > maxDim || (bounds.outHeight / sample) > maxDim) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (_: Exception) {
            null
        } ?: continue
        var bitmap = applyOrientation(decoded, orientation)
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide > maxDim) {
            val scale = maxDim.toFloat() / maxSide
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        val out = ByteArrayOutputStream()
        val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        val result = out.toByteArray()
        if (ok && result.size <= MAX_IMAGE_BYTES) return result
    }
    return null
}

private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        else -> return bitmap
    }
    if (matrix.isIdentity) return bitmap
    val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (transformed !== bitmap) bitmap.recycle()
    return transformed
}

/**
 * Decodes a chat image and saves it into the phone gallery under
 * Pictures/FishChat. On Android 10+ this goes through MediaStore and needs no
 * storage permission; on Android 8/9 it writes the public Pictures folder
 * (the caller is expected to have WRITE_EXTERNAL_STORAGE there).
 */
fun saveImageBase64ToGallery(
    context: Context,
    base64: String,
    displayName: String?,
    mimeType: String?,
): Result<String> {
    val bytes = try {
        Base64.decode(base64, Base64.DEFAULT)
    } catch (error: Exception) {
        return Result.failure(error)
    }
    if (bytes.isEmpty()) return Result.failure(IllegalArgumentException("图片内容为空"))
    val mime = mimeType?.lowercase()?.takeIf { ALLOWED_IMAGE_TYPES.contains(it) } ?: "image/png"
    val extension = extensionFor(mime)
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
        .format(java.util.Date())
    val rawBase = displayName.orEmpty()
        .substringBeforeLast('.')
        .replace(Regex("[^\\p{L}\\p{N}_-]+"), "_")
        .trim('_')
        .take(60)
    val safeBase = rawBase.ifBlank { "fishchat" }
    val name = "${safeBase}_$stamp.$extension"

    val resolver = context.contentResolver
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FishChat")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return Result.failure(IllegalStateException("无法创建相册文件"))
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入相册文件")
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
            Result.success("相册/FishChat/$name")
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "FishChat",
            )
            if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建相册目录")
            val file = File(dir, name)
            file.outputStream().use { it.write(bytes) }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
            Result.success("相册/FishChat/$name")
        }
    } catch (error: Exception) {
        Result.failure(error)
    }
}
