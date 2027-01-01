package de.cardpregrader.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import de.cardpregrader.measure.isNewerVersion
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** Sucht neue Versionen in den GitHub-Releases. Android installiert nur, wenn die Signatur zur App passt. */
class Updater(private val context: Context) {
    class Release(val version: String, val notes: String, val apk: URL)

    private val installed = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    private fun connect(url: URL) = (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Card-PreGrader")
    }

    /** Neuere Version oder null. Gehört in einen Hintergrund-Thread. */
    fun check(): Release? {
        val c = connect(URL(LATEST))
        try {
            // Noch kein Release veröffentlicht.
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IOException("GitHub antwortet mit ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val version = j.getString("tag_name").removePrefix("v")
            if (!isNewerVersion(version, installed)) return null
            val assets = j.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            val url = URL(apk.getString("browser_download_url"))
            check(url.protocol == "https") { "Unsicherer Download" }
            return Release(version, j.optString("body"), url)
        } finally {
            c.disconnect()
        }
    }

    /** Lädt das Update und übergibt es Android. Gehört in einen Hintergrund-Thread. */
    fun install(r: Release) {
        val file = File(context.cacheDir, "update.apk")
        val c = connect(r.apk)
        try {
            if (c.responseCode != 200) throw IOException("Download fehlgeschlagen (${c.responseCode})")
            c.inputStream.use { i -> file.outputStream().use { i.copyTo(it) } }
        } finally {
            c.disconnect()
        }
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        check(info?.packageName == context.packageName) { "Die Datei ist kein Update dieser App" }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        // Ab Android 12 ohne Rückfrage, sobald die App sich schon einmal selbst aktualisiert hat.
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("update", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
        }
        file.delete()
    }

    private companion object {
        const val LATEST = "https://api.github.com/repos/EAtmaca27/Card-PreGrader/releases/latest"
    }
}

/** Zeigt die Rückfrage von Android an oder meldet, warum die Installation nicht ging. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, context.getString(R.string.error, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installation"), Toast.LENGTH_LONG).show()
        }
    }
}
