package de.cardpregrader.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.Measurement
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties

/** Eine gespeicherte Messung: Foto, Vorschaubild und Zwischenstand in einem eigenen Ordner. */
class Session private constructor(private val dir: File) {
    val created = dir.name.toLong()
    val thumb = File(dir, "thumb.jpg")
    private val photo = File(dir, "photo.jpg")
    private val stateFile = File(dir, "state.properties")

    /** Drehung im Uhrzeigersinn, die das Foto aufrecht stellt. */
    var rotation = 0
        private set
    var width = 0
        private set
    var height = 0
        private set
    private var lines: String? = null

    /** Ergebnisbild in der Galerie, damit eine Korrektur es ersetzt statt ein zweites anzulegen. */
    private var resultUri: String? = null

    fun guide() = guideRect(width.toDouble(), height.toDouble())

    fun measurement(): Measurement {
        val g = guide()
        return lines?.let { runCatching { Measurement.decode(g, it) }.getOrNull() } ?: Measurement(g)
    }

    fun openPhoto() = PhotoSource.decode(photo.readBytes(), rotation)

    @Synchronized
    fun store(m: Measurement) = storeLines(m.encode())

    @Synchronized
    private fun storeLines(text: String?) {
        lines = text
        write()
    }

    private fun write() {
        // Gelöschte Messungen nicht wieder anlegen.
        if (!dir.isDirectory) return
        val p = Properties()
        p["rotation"] = "$rotation"
        p["width"] = "$width"
        p["height"] = "$height"
        lines?.let { p["lines"] = it }
        resultUri?.let { p["result"] = it }
        // Erst vollständig schreiben, dann austauschen: ein Abbruch zerstört den alten Stand nicht.
        val tmp = File(dir, "state.tmp")
        tmp.outputStream().use { p.store(it, null); it.fd.sync() }
        check(tmp.renameTo(stateFile)) { "Zwischenstand nicht gespeichert" }
    }

    private fun read() {
        val p = Properties().apply { stateFile.inputStream().use(::load) }
        rotation = p.getProperty("rotation").toInt()
        width = p.getProperty("width").toInt()
        height = p.getProperty("height").toInt()
        lines = p.getProperty("lines")
        resultUri = p.getProperty("result")
    }

    /** Dreht das Foto um 90 Grad; bisherige Linien passen danach nicht mehr. */
    @Synchronized
    fun rotate() {
        rotation = (rotation + 90) % 360
        width = height.also { height = width }
        writeThumb()
        storeLines(null)
    }

    private fun writeThumb() {
        val longest = maxOf(width, height)
        val raw = BitmapFactory.decodeFile(photo.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(maxOf(1, longest / 320)) })
            ?: error("Bild nicht lesbar")
        val up = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        thumb.outputStream().use { up.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    fun delete() = dir.deleteRecursively()

    fun exportPhoto(context: Context) {
        val uri = newGalleryImage(context, "Karte-$created")
        try {
            context.contentResolver.openOutputStream(uri)!!.use { out -> photo.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw e
        }
    }

    /** Karte mit allen Linien und [text] darunter als Bild in der Galerie. */
    fun exportResult(context: Context, m: Measurement, text: String) {
        val src = openPhoto()
        val w = 1500
        val h = w * src.height / src.width
        val rows = text.lines()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 52f }
        val b = Bitmap.createBitmap(w, h + 70 * rows.size + 50, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(context.designColor(R.attr.cgBackground))
        drawOverview(c, src, m, w.toFloat(), h.toFloat(), linePaint(context, R.attr.cgOuter, 3f), linePaint(context, R.attr.cgInner, 3f))
        rows.forEachIndexed { i, r -> c.drawText(r, 40f, h + 70f * (i + 1), paint) }

        fun writeTo(uri: Uri) = context.contentResolver.openOutputStream(uri, "wt")!!.use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        // Das alte Bild kann inzwischen aus der Galerie gelöscht sein.
        if (resultUri?.let { runCatching { writeTo(Uri.parse(it)) }.isSuccess } == true) return
        val uri = newGalleryImage(context, "Karte-$created-Ergebnis")
        try {
            writeTo(uri)
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw e
        }
        synchronized(this) {
            resultUri = uri.toString()
            write()
        }
    }

    private fun newGalleryImage(context: Context, name: String): Uri {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Card PreGrader")
        }
        return context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: error("Galerie nicht beschreibbar")
    }

    companion object {
        private fun root(context: Context) = File(context.filesDir, "sessions")

        /** Neueste zuerst; unvollständig angelegte Ordner werden übergangen. */
        fun list(context: Context): List<Session> = root(context).listFiles().orEmpty()
            .filter { it.name.toLongOrNull() != null }
            .mapNotNull { runCatching { Session(it).apply { read() } }.getOrNull() }
            .sortedByDescending { it.created }

        /** Legt das Foto unverändert ab. */
        fun create(context: Context, jpeg: ByteArray, rotation: Int): Session {
            var id = System.currentTimeMillis()
            while (!File(root(context), "$id").let { it.mkdirs() }) {
                check(File(root(context), "$id").exists()) { "Speicher nicht beschreibbar" }
                id++
            }
            val s = Session(File(root(context), "$id"))
            try {
                s.photo.writeBytes(jpeg)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
                check(o.outWidth > 0) { "Bild nicht lesbar" }
                val turned = rotation % 180 != 0
                s.rotation = rotation
                s.width = if (turned) o.outHeight else o.outWidth
                s.height = if (turned) o.outWidth else o.outHeight
                s.writeThumb()
                s.write()
                return s
            } catch (e: Throwable) {
                s.delete()
                throw e
            }
        }

        fun fromUri(context: Context, uri: Uri): Session {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Bild nicht lesbar")
            val isJpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
            if (isJpeg) return create(context, bytes, exifRotation(bytes))
            // HEIC, PNG und WebP einmalig umwandeln; der Decoder dreht dabei selbst aufrecht.
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            return fromBitmap(context, bitmap)
        }

        fun fromBitmap(context: Context, upright: Bitmap): Session {
            val out = ByteArrayOutputStream()
            upright.compress(Bitmap.CompressFormat.JPEG, 100, out)
            return create(context, out.toByteArray(), 0)
        }

        private fun exifRotation(jpeg: ByteArray) =
            when (runCatching { ExifInterface(jpeg.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }.getOrDefault(0)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
    }
}
