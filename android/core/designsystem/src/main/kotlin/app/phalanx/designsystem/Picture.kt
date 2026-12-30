package app.phalanx.designsystem

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

private const val MAX_SIDE = 4096
private const val SHOWN_SIDE = 256

/** Null for a file that isn't a picture, or one so large that decoding it could fill the memory. */
fun decodePicture(file: ByteArray?): ImageBitmap? {
    if (file == null) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(file, 0, file.size, options)
    val side = maxOf(options.outWidth, options.outHeight)
    if (minOf(options.outWidth, options.outHeight) <= 0 || side > MAX_SIDE) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = (side / SHOWN_SIDE).coerceAtLeast(1).takeHighestOneBit()
    return BitmapFactory.decodeByteArray(file, 0, file.size, options)?.asImageBitmap()
}
