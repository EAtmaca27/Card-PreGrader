package de.cardpregrader.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** JPEG samt Drehung im Uhrzeigersinn, die es aufrecht stellt. */
class Photo(val jpeg: ByteArray, val rotation: Int) {
    companion object {
        fun read(context: Context, uri: Uri): Photo {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Bild nicht lesbar")
            val isJpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
            if (isJpeg) return Photo(bytes, exifRotation(bytes))
            // HEIC, PNG und WebP umwandeln; der Decoder dreht dabei selbst aufrecht.
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            return of(bitmap)
        }

        fun of(upright: Bitmap): Photo {
            val out = ByteArrayOutputStream()
            upright.compress(Bitmap.CompressFormat.JPEG, 100, out)
            return Photo(out.toByteArray(), 0)
        }

        /** Kleine aufrechte Vorschau; [rotation] null nimmt die Angabe aus der Datei. */
        fun thumb(context: Context, uri: Uri, rotation: Int?, size: Int): Bitmap? = runCatching {
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / size))
            }
            if (rotation == null) return b
            val exif = context.contentResolver.openInputStream(uri)?.use(::exifRotation) ?: 0
            val turn = (rotation - exif + 360) % 360
            if (turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
        }.getOrNull()

        private fun exifRotation(jpeg: ByteArray) = exifRotation(jpeg.inputStream())

        // Nur JPEG: bei HEIC dreht bereits der Decoder, dort liefert der Zustand 0.
        private fun exifRotation(s: java.io.InputStream): Int {
            val b = s.buffered()
            b.mark(4)
            val isJpeg = b.read() == 0xFF && b.read() == 0xD8
            b.reset()
            if (!isJpeg) return 0
            return when (runCatching { ExifInterface(b).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }.getOrDefault(0)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }
    }
}
