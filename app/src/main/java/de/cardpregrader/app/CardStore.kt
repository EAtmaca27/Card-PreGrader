package de.cardpregrader.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import de.cardpregrader.measure.CardFiles
import de.cardpregrader.measure.CardState
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.FaceState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

class Card(
    val name: String,
    val finished: Boolean,
    val images: Map<Face, Entry>,
    val state: CardState,
    val result: Entry? = null,
    /** Es gibt einen noch nicht abgelegten Zwischenstand. */
    val pending: Boolean = false,
) {
    val modified get() = if (finished && state.finishedAt > 0) state.finishedAt else images.values.maxOf { it.modified }
}

/**
 * Karten liegen als normale Dateien im Kartenordner: unbearbeitete in „Pregrader“, benotete in
 * „Centered Cards“. Zwischenstände liegen im App-Speicher, fertige Werte neben den Bildern.
 * Alle Aufrufe gehören in einen Hintergrund-Thread.
 */
class CardStore(private val context: Context) {
    private val prefs = Prefs(context)
    private val resolver = context.contentResolver
    private val states = File(context.filesDir, "states").apply { mkdirs() }

    private fun folderFor(uri: Uri?): Folder =
        if (uri == null) FileFolder(File(context.getExternalFilesDir(null) ?: context.filesDir, "cards"), "App-Speicher")
        else TreeFolder(resolver, uri)

    fun location() = folderFor(prefs.folder).label

    private fun root(): Folder {
        val uri = prefs.folder
        check(uri == null || resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) {
            "Kein Zugriff auf den Kartenordner. Bitte in den Einstellungen neu wählen."
        }
        return folderFor(uri)
    }

    private fun inbox() = root().child(INBOX)
    private fun done() = root().child(DONE)

    private fun stateFile(name: String, finished: Boolean) =
        File(states, Uri.encode(name) + if (finished) ".done" else ".open")

    private fun workingState(name: String, finished: Boolean) =
        stateFile(name, finished).takeIf { it.exists() }?.let { runCatching { CardState.decode(it.readText()) }.getOrNull() }

    fun saveState(name: String, finished: Boolean, state: CardState) {
        // Erst vollständig schreiben, dann austauschen: ein Abbruch zerstört den alten Stand nicht.
        val tmp = File.createTempFile("state", ".tmp", states)
        tmp.outputStream().use { it.write(state.encode().toByteArray()); it.fd.sync() }
        check(tmp.renameTo(stateFile(name, finished))) { "Zwischenstand nicht gespeichert" }
    }

    /** Unbearbeitete Karten, auch von außen in den Ordner gelegte Bilder. */
    fun open(): List<Card> {
        adoptOldSessions()
        return group(inbox().list()).map { (n, images) -> Card(n, false, images, workingState(n, false) ?: CardState()) }
    }

    fun finished(): List<Card> {
        val all = done().list()
        val byName = all.associateBy { it.name }
        return group(all).map { (n, images) ->
            val state = byName["$n.txt"]?.let { runCatching { CardState.decode(readText(it.uri)) }.getOrNull() }
            Card(n, true, images, state ?: CardState(), byName[n + CardFiles.RESULT])
        }
    }

    fun find(name: String, finished: Boolean): Card {
        val c = (if (finished) finished() else open()).firstOrNull { it.name == name } ?: error("Karte nicht gefunden")
        return workingState(name, finished)?.let { Card(c.name, c.finished, c.images, it, c.result, pending = true) } ?: c
    }

    private fun group(files: List<Entry>): Map<String, Map<Face, Entry>> {
        val out = LinkedHashMap<String, MutableMap<Face, Entry>>()
        for (f in files) {
            if (f.isFolder) continue
            val (name, face) = CardFiles.parse(f.name) ?: continue
            out.getOrPut(name) { LinkedHashMap() }.putIfAbsent(face, f)
        }
        return out
    }

    fun newName(at: Long = System.currentTimeMillis()): String {
        val base = "Karte_" + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date(at))
        return unique(base, inbox())
    }

    private fun unique(base: String, folder: Folder): String {
        val taken = group(folder.list()).keys
        return if (base !in taken) base else generateSequence(2) { it + 1 }.map { "${base}_$it" }.first { it !in taken }
    }

    /** Legt ein Foto ab; ein vorhandenes derselben Seite wird ersetzt. */
    fun putPhoto(name: String, face: Face, photo: Photo) {
        val f = inbox()
        val old = group(f.list())[name]?.get(face)
        val uri = f.createFile(if (old == null) CardFiles.photo(name, face) else "neu-${System.nanoTime()}.part", if (old == null) "image/jpeg" else "application/octet-stream")
        try {
            write(uri, photo.jpeg)
        } catch (e: Exception) {
            f.list().firstOrNull { it.uri == uri }?.let(f::delete)
            throw e
        }
        if (old != null) {
            // Neues Bild liegt sicher; erst jetzt das alte entfernen.
            f.delete(old)
            write(f.createFile(CardFiles.photo(name, face), "image/jpeg"), photo.jpeg)
            f.list().firstOrNull { it.uri == uri }?.let(f::delete)
        }
        workingState(name, false)?.let { saveState(name, false, it.copy(faces = it.faces - face)) }
    }

    fun import(uri: Uri): String {
        val photo = Photo.read(context, uri)
        val name = newName()
        putPhoto(name, Face.FRONT, photo)
        saveState(name, false, CardState().with(Face.FRONT, sizeOf(photo)))
        return name
    }

    private fun sizeOf(p: Photo) = PhotoSource.size(p.jpeg, p.rotation).let { FaceState(p.rotation, it.width, it.height) }

    /** Bild und Messstand einer Seite; unbekannte Bilder beginnen von vorn. */
    fun load(card: Card, face: Face): Pair<PhotoSource, FaceState> {
        val p = Photo.read(context, (card.images[face] ?: error("Bild fehlt")).uri)
        val fresh = sizeOf(p)
        // Passt die Größe nicht mehr, wurde das Bild ausgetauscht.
        val s = card.state.faces[face]?.takeIf {
            (if ((it.rotation - p.rotation) % 180 == 0) it.width to it.height else it.height to it.width) == fresh.width to fresh.height
        } ?: fresh
        return PhotoSource.decode(p.jpeg, s.rotation) to s
    }

    /** Verschiebt die Karte nach „Centered Cards“ und legt Werte und Ergebnisbild daneben. Liefert den neuen Namen. */
    fun finish(card: Card, state: CardState, result: Bitmap): String {
        val to = done()
        val name = if (card.finished) card.name else unique(card.name, to)
        val existing = to.list().associateBy { it.name }
        fun target(file: String, mime: String) = existing[file]?.uri ?: to.createFile(file, mime)
        val from = if (card.finished) null else inbox()
        if (from != null) for ((face, e) in card.images) {
            val ext = e.name.substringAfterLast('.')
            write(to.createFile("${name}_${face.suffix}.$ext", resolver.getType(e.uri) ?: "image/jpeg")) { out ->
                resolver.openInputStream(e.uri)!!.use { it.copyTo(out) }
            }
        }
        write(target(name + CardFiles.RESULT, "image/jpeg")) { result.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        write(target("$name.txt", "text/plain"), state.copy(finishedAt = System.currentTimeMillis()).encode().toByteArray())
        // Originale erst löschen, wenn alles andere liegt.
        if (from != null) card.images.values.forEach(from::delete)
        stateFile(card.name, card.finished).delete()
        return name
    }

    fun delete(card: Card) {
        val f = if (card.finished) done() else inbox()
        val extra = setOf("${card.name}.txt", card.name + CardFiles.RESULT)
        f.list().filter { !it.isFolder && (CardFiles.parse(it.name)?.first == card.name || card.finished && it.name in extra) }.forEach(f::delete)
        stateFile(card.name, card.finished).delete()
    }

    /** Wechselt den Kartenordner und nimmt alle Karten mit. */
    fun moveTo(tree: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(tree, flags)
        val old = prefs.folder
        if (old == tree) return
        val target = TreeFolder(resolver, tree)
        // Ist der bisherige Ordner nicht mehr erreichbar, gibt es nichts mitzunehmen.
        val source = runCatching { root().also { it.list() } }.getOrNull()
        val moved = ArrayList<Pair<Folder, Entry>>()
        if (source != null) for (n in listOf(INBOX, DONE)) {
            val from = source.child(n)
            val files = from.list().filter { !it.isFolder }
            if (files.isEmpty()) continue
            val to = target.child(n)
            val taken = to.list().associateBy { it.name }
            for (e in files) {
                val there = taken[e.name]
                if (there == null) {
                    write(to.createFile(e.name, resolver.getType(e.uri) ?: if (e.name.endsWith(".txt")) "text/plain" else "image/jpeg")) { out ->
                        resolver.openInputStream(e.uri)!!.use { it.copyTo(out) }
                    }
                } else {
                    // Gleicher Inhalt stammt von einem abgebrochenen Umzug.
                    check(bytes(there.uri).contentEquals(bytes(e.uri))) { "${e.name} gibt es im neuen Ordner schon. Es wurde nichts umgestellt." }
                }
                moved += from to e
            }
        }
        target.child(INBOX)
        target.child(DONE)
        prefs.folder = tree
        moved.forEach { (f, e) -> runCatching { f.delete(e) } }
        if (old != null) runCatching { resolver.releasePersistableUriPermission(old, flags) }
    }

    /** Messungen aus Version 0.2 übernehmen. */
    private fun adoptOldSessions() {
        val dirs = File(context.filesDir, "sessions").listFiles().orEmpty()
        for (d in dirs) {
            val photo = File(d, "photo.jpg")
            val state = File(d, "state.properties")
            if (!photo.exists() || !state.exists()) {
                d.deleteRecursively()
                continue
            }
            val p = Properties().apply { state.inputStream().use(::load) }
            val name = newName(d.name.toLongOrNull() ?: photo.lastModified())
            val rotation = p.getProperty("rotation").toInt()
            putPhoto(name, Face.FRONT, Photo(photo.readBytes(), rotation))
            saveState(name, false, CardState().with(Face.FRONT, FaceState(rotation, p.getProperty("width").toInt(), p.getProperty("height").toInt(), p.getProperty("lines"))))
            d.deleteRecursively()
        }
    }

    private fun readText(uri: Uri) = bytes(uri).decodeToString()

    private fun bytes(uri: Uri) = resolver.openInputStream(uri)!!.use { it.readBytes() }

    private fun write(uri: Uri, bytes: ByteArray) = write(uri) { it.write(bytes) }

    private fun write(uri: Uri, block: (java.io.OutputStream) -> Unit) =
        (resolver.openOutputStream(uri, "wt") ?: error("Datei nicht beschreibbar")).use(block)

    companion object {
        const val INBOX = "Pregrader"
        const val DONE = "Centered Cards"

        /** Startpunkt der Ordnerauswahl; die oberste Ebene gibt Android nicht frei. */
        val PICTURES: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Pictures")
    }
}
