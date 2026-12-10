package sk.firesport.cam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Aktualizácia cez GitHub Releases.
 *
 * Zostavenie na GitHube (Actions) pri každej novej verzii zverejní v Releases súbor version.json a APK.
 * Aplikácia si version.json pozrie, ponúkne novú verziu, stiahne APK, overí SHA-256 a otvorí inštaláciu.
 * Nič sa neinštaluje bez potvrdenia a počas nahrávania sa nič neponúka.
 */
object Updater {
    const val REPO = "richardgogola12/firesportCAM"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    private const val INFO_URL = "https://github.com/$REPO/releases/latest/download/version.json"
    private const val CHECK_EVERY_MS = 6L * 3600 * 1000

    class Info(
        val versionCode: Long,
        val versionName: String,
        val apkUrl: String,
        val sha256: String,
        val size: Long,
        val notes: String
    )

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    fun currentVersionCode(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (_: Exception) {
        0L
    }

    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun open(url: String, timeoutMs: Int): HttpURLConnection {
        var u = URL(url)
        // GitHub presmeruje na úložisko súborov – presmerovania sledujeme sami (aj medzi doménami)
        repeat(6) {
            val c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", "FiresportCam-Updater")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IllegalStateException("presmerovanie bez adresy")
                c.disconnect()
                u = URL(u, loc)
            } else {
                if (code != 200) {
                    c.disconnect()
                    throw IllegalStateException(if (code == 404) "na GitHube zatiaľ nie je žiadna verzia" else "HTTP $code")
                }
                return c
            }
        }
        throw IllegalStateException("priveľa presmerovaní")
    }

    /** Stiahne version.json (volať mimo hlavného vlákna). */
    fun fetchInfo(): Info {
        val c = open(INFO_URL, 8000)
        val text = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        c.disconnect()
        val o = JSONObject(text)
        return Info(
            versionCode = o.getLong("versionCode"),
            versionName = o.optString("versionName"),
            apkUrl = o.getString("apkUrl"),
            sha256 = o.optString("sha256").lowercase(),
            size = o.optLong("size"),
            notes = o.optString("notes")
        )
    }

    /** Automatická kontrola pri spustení (najviac raz za 6 h, nie počas nahrávania). */
    fun autoCheck(act: Activity, canPrompt: () -> Boolean) {
        val p = PreferenceManager.getDefaultSharedPreferences(act)
        if (!p.getBoolean("update_auto", true) || busy) return
        val now = System.currentTimeMillis()
        if (now - p.getLong("update_last_check", 0L) < CHECK_EVERY_MS) return
        busy = true
        Thread {
            val info = try {
                fetchInfo()
            } catch (_: Exception) {
                null // bez internetu (napr. na Wi-Fi časomiery) – potichu, skúsi sa nabudúce
            }
            busy = false
            if (info == null) return@Thread
            p.edit().putLong("update_last_check", now).apply()
            val skip = p.getLong("update_skip", 0L)
            if (info.versionCode > currentVersionCode(act) && info.versionCode != skip) {
                main.post { if (!act.isFinishing && canPrompt()) offer(act, info, manual = false) }
            }
        }.start()
    }

    /** Ručná kontrola z nastavení – vždy ukáže výsledok. */
    fun manualCheck(act: Activity) {
        if (busy) return
        busy = true
        Toast.makeText(act, "Hľadám novú verziu…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = try {
                Result.success(fetchInfo())
            } catch (e: Exception) {
                Result.failure(e)
            }
            busy = false
            main.post {
                if (act.isFinishing) return@post
                r.onSuccess { info ->
                    PreferenceManager.getDefaultSharedPreferences(act).edit().putLong("update_last_check", System.currentTimeMillis()).apply()
                    if (info.versionCode > currentVersionCode(act)) offer(act, info, manual = true)
                    else AlertDialog.Builder(act)
                        .setTitle("Máš najnovšiu verziu")
                        .setMessage("Firesport Cam ${currentVersionName(act)} je aktuálna (na GitHube ${info.versionName}).")
                        .setPositiveButton("OK", null)
                        .show()
                }.onFailure { e ->
                    AlertDialog.Builder(act)
                        .setTitle("Kontrola sa nepodarila")
                        .setMessage("${e.message ?: "chyba siete"}\n\nTelefón musí mať internet (na Wi-Fi časomiery internet nie je).")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }

    private fun offer(act: Activity, info: Info, manual: Boolean) {
        val mb = if (info.size > 0) " (%.1f MB)".format(info.size / 1_048_576.0) else ""
        val b = AlertDialog.Builder(act)
            .setTitle("Nová verzia ${info.versionName}")
            .setMessage(
                "Máš verziu ${currentVersionName(act)}.\n\n" +
                    info.notes.take(1500).ifEmpty { "Nová verzia Firesport Cam." } +
                    "\n\nStiahnuť a nainštalovať$mb? Nastavenia a videá ostanú."
            )
            .setPositiveButton("Aktualizovať") { _, _ -> download(act, info) }
            .setNegativeButton("Neskôr", null)
        if (!manual) b.setNeutralButton("Preskočiť túto verziu") { _, _ ->
            PreferenceManager.getDefaultSharedPreferences(act).edit().putLong("update_skip", info.versionCode).apply()
        }
        b.show()
    }

    private fun download(act: Activity, info: Info) {
        val dp = act.resources.displayMetrics.density
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val label = TextView(act).apply { text = "Sťahujem…" }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * dp).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(label)
            addView(bar)
        }
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = AlertDialog.Builder(act)
            .setTitle("Aktualizácia ${info.versionName}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Zrušiť") { _, _ -> cancelled.set(true) }
            .show()
        Thread {
            val dir = File(act.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "FiresportCam-${info.versionName}.apk")
            val err = try {
                val c = open(info.apkUrl, 20000)
                val total = c.contentLengthLong.takeIf { it > 0 } ?: info.size
                val md = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPct = -1
                c.inputStream.use { inp ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (cancelled.get()) throw InterruptedException()
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            md.update(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != lastPct) {
                                lastPct = pct
                                main.post {
                                    bar.progress = pct
                                    label.text = "Sťahujem… %.1f MB".format(done / 1_048_576.0)
                                }
                            }
                        }
                    }
                }
                c.disconnect()
                val sha = md.digest().joinToString("") { "%02x".format(it) }
                if (info.sha256.isNotEmpty() && sha != info.sha256) "Stiahnutý súbor je poškodený (kontrolný súčet nesedí). Skús znova."
                else null
            } catch (_: InterruptedException) {
                file.delete()
                return@Thread
            } catch (e: Exception) {
                "Sťahovanie zlyhalo: ${e.message}"
            }
            main.post {
                try {
                    dlg.dismiss()
                } catch (_: Exception) {
                }
                if (act.isFinishing) return@post
                if (err != null) {
                    file.delete()
                    AlertDialog.Builder(act).setTitle("Aktualizácia").setMessage(err).setPositiveButton("OK", null).show()
                } else install(act, file)
            }
        }.start()
    }

    /** Otvorí inštaláciu; ak chýba povolenie „Inštalovať neznáme aplikácie“, najprv o neho požiada. */
    fun install(act: Activity, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.packageManager.canRequestPackageInstalls()) {
            pendingApk = file
            AlertDialog.Builder(act)
                .setTitle("Povoliť inštaláciu")
                .setMessage("Android potrebuje povolenie, aby Firesport Cam mohla nainštalovať svoju novú verziu.\n\nV ďalšom okne zapni „Povoliť z tohto zdroja“ a vráť sa späť – inštalácia sa otvorí sama.")
                .setPositiveButton("Otvoriť nastavenie") { _, _ ->
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                }
                .setNegativeButton("Zrušiť", null)
                .show()
            return
        }
        pendingApk = null
        val uri = FileProvider.getUriForFile(act, act.packageName + ".fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            act.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(act, "Inštaláciu sa nepodarilo otvoriť: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** APK čakajúce na povolenie inštalácie – po návrate z nastavení sa inštalácia otvorí. */
    @Volatile private var pendingApk: File? = null

    fun resumePending(act: Activity) {
        val f = pendingApk ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.packageManager.canRequestPackageInstalls()) return
        if (f.isFile) install(act, f) else pendingApk = null
    }

    fun openReleases(ctx: Context) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }
}
