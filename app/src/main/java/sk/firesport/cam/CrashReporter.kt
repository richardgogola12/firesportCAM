package sk.firesport.cam

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/** Aplikácia – zachytí pád a ukáže chybové okno namiesto tichého zatvorenia. */
class FiresportApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        RemoteHub.init(this)
    }
}

object CrashReporter {
    const val EXTRA = "report"

    fun install(app: Application) {
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val report = build(app, thread, e)
                try {
                    File(app.filesDir, "posledna_chyba.txt").writeText(report)
                } catch (_: Throwable) {
                }
                val i = Intent(app, CrashActivity::class.java)
                    .putExtra(EXTRA, report)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                app.startActivity(i)
            } catch (_: Throwable) {
            }
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    private fun build(ctx: Context, thread: Thread, e: Throwable): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val ver = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()})"
        } catch (_: Throwable) {
            "?"
        }
        return "Firesport Cam $ver\n" +
            "Čas: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n" +
            "Telefón: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Vlákno: ${thread.name}\n\n" + sw.toString()
    }
}

/** Chybové okno po páde (beží v samostatnom procese). */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(CrashReporter.EXTRA)
            ?: try {
                File(filesDir, "posledna_chyba.txt").readText()
            } catch (_: Throwable) {
                "Chyba nie je k dispozícii."
            }
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 18, 22))
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Firesport Cam spadla"
            textSize = 22f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Pošli tento výpis (tlačidlo Zdieľať alebo Kopírovať) – podľa neho sa chyba dá opraviť."
            textSize = 14f
            setTextColor(Color.rgb(180, 180, 190))
            setPadding(0, pad / 2, 0, pad / 2)
        })
        val scroll = ScrollView(this)
        scroll.addView(TextView(this).apply {
            text = report
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(255, 205, 210))
            setTextIsSelectable(true)
        })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String, click: () -> Unit) = row.addView(Button(this).apply {
            text = label
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btn("Zdieľať") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Firesport Cam – chyba")
                putExtra(Intent.EXTRA_TEXT, report)
            }, "Poslať výpis chyby"))
        }
        btn("Kopírovať") {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Firesport Cam chyba", report))
            Toast.makeText(this, "Skopírované", Toast.LENGTH_SHORT).show()
        }
        btn("Znova spustiť") {
            startActivity(Intent(this, CameraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        }
        root.addView(row)
        setContentView(root)
    }
}
