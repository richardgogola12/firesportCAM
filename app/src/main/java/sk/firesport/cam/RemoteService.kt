package sk.firesport.cam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Webové ovládanie pre server: keď kamera beží, príkazy idú do nej (CameraActivity),
 * keď aplikácia spí (je zatvorená, beží len služba), vie ju prebudiť a spustiť nahrávanie.
 */
object RemoteHub : RemoteServer.Handler {
    const val EXTRA_WAKE = "remote_wake"
    const val EXTRA_CMD = "remote_cmd"

    /** Bežiaca kamera, inak null = aplikácia spí. */
    @Volatile var delegate: RemoteServer.Handler? = null
    @Volatile private var app: Context? = null

    fun init(ctx: Context) {
        if (app == null) app = ctx.applicationContext
    }

    private val ctx get() = app!!
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(ctx)

    override fun statusJson(): String {
        delegate?.let { return it.statusJson() }
        val p = prefs
        return JSONObject()
            .put("sleeping", true)
            .put("state", "spí")
            .put("recording", false)
            .put("duration", "00:00")
            .put("info", "Aplikácia je zatvorená, beží len služba diaľkového ovládania. Prebuď ju tlačidlom ⏻ alebo spusti nahrávanie.")
            .put("camera", Prefs.str(p, "camera_name", ""))
            .put("team", Prefs.str(p, "team_name", ""))
            .put("attempt", 0)
            .put("teams", JSONArray(Teams.list(p)))
            .put("overlays", JSONArray(listOf("", "", "")))
            .put("lastUdp", "")
            .put("udpAgeMs", -1)
            .put("lastAttempt", "")
            .put("lastVerdict", "")
            .put("screenDark", false)
            .put("cmds", JSONObject()
                .put("start", Prefs.str(p, "cmd_start", "START")).put("stop", Prefs.str(p, "cmd_stop", "STOP"))
                .put("mark", Prefs.str(p, "cmd_mark", "MARK")).put("clear", Prefs.str(p, "cmd_clear", "CLEAR"))
                .put("team", Prefs.str(p, "cmd_team", "TEAM")).put("reset", Prefs.str(p, "cmd_reset", "RESET"))
                .put("verdict", Prefs.str(p, "cmd_verdict", "VERDIKT")))
            .toString()
    }

    override fun cameraAvailable(): Boolean = delegate != null
    override fun snapshot(): ByteArray? = delegate?.snapshot()
    override fun streamFps(): Int = delegate?.streamFps() ?: 5
    override fun streamMode(): String = delegate?.streamMode() ?: (prefs.getString("remote_stream", "h264") ?: "h264")
    override fun liveEncoder(): LiveEncoder? = delegate?.liveEncoder()
    override fun liveFps(): Int = delegate?.liveFps() ?: 30

    override fun asset(path: String): ByteArray? = delegate?.asset(path) ?: try {
        ctx.assets.open("web/" + path.substringAfterLast('/')).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    override fun command(cmd: String, arg: String): String {
        delegate?.let { return it.command(cmd, arg) }
        return when (cmd) {
            "wake" -> wake(null)
            "rec", "toggle" -> wake("rec")
            "stop" -> "Nenahráva sa – aplikácia spí"
            "sleep" -> "Aplikácia už spí"
            "team" -> {
                prefs.edit().putString("team_name", arg.trim()).apply()
                if (arg.isNotBlank()) Teams.add(prefs, arg.trim())
                "Družstvo: ${arg.ifBlank { "—" }}"
            }
            "reset" -> {
                Teams.resetCounter(prefs, arg.ifBlank { null })
                if (arg.isBlank()) "Pokusy všetkých družstiev od 1" else "Pokusy „$arg“ od 1"
            }
            else -> "Aplikácia spí – najprv ju prebuď (⏻)"
        }
    }

    /** Otvorí kameru z pozadia; [cmd] = "rec" hneď spustí nahrávanie. */
    fun wake(cmd: String?): String {
        val c = ctx
        val i = Intent(c, CameraActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_WAKE, true)
            .putExtra(EXTRA_CMD, cmd ?: "")
        // záloha: upozornenie s celoobrazovkovým otvorením (keď Android nedovolí otvoriť aplikáciu z pozadia)
        RemoteService.showWakeNotification(c, i)
        val canStart = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(c)
        try {
            c.startActivity(i)
        } catch (_: Exception) {
        }
        val what = if (cmd == "rec") "Prebúdzam aplikáciu a spúšťam nahrávanie…" else "Prebúdzam aplikáciu…"
        return if (canStart) what
        else "$what Ak sa neotvorí, povoľ v Nastavenia → Kamery a OBS → „Prebúdzanie z pozadia“ (na telefóne je zatiaľ upozornenie – ťukni naň)."
    }
}

/** Popredná služba: webový server beží, aj keď je aplikácia zatvorená. */
class RemoteService : Service() {

    companion object {
        private const val CHANNEL = "remote"
        private const val WAKE_CHANNEL = "remote_wake"
        private const val NOTIF_ID = 43
        private const val WAKE_ID = 44
        private const val ACTION_STOP = "sk.firesport.cam.REMOTE_STOP"

        fun isEnabled(ctx: Context): Boolean {
            val p = PreferenceManager.getDefaultSharedPreferences(ctx)
            return p.getBoolean("remote_enabled", false) && p.getBoolean("remote_service", false)
        }

        /** Spustí službu alebo načíta zmenené nastavenia (port, PIN). */
        fun start(ctx: Context): Boolean = try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RemoteService::class.java))
            true
        } catch (e: Exception) {
            log(ctx, "služba sa nedala spustiť: ${e.javaClass.simpleName} ${e.message ?: ""}")
            false
        }

        /** Krátky záznam (posledných 8 udalostí) – zobrazí sa v nastaveniach, aby bolo vidno, čo sa stalo po zapnutí telefónu. */
        fun log(ctx: Context, msg: String) {
            try {
                val p = PreferenceManager.getDefaultSharedPreferences(ctx)
                val t = java.text.SimpleDateFormat("d.M. HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                val lines = (listOf("$t  $msg") + (p.getString("service_log", "") ?: "").lines().filter { it.isNotBlank() }).take(8)
                p.edit().putString("service_log", lines.joinToString("\n")).apply()
            } catch (_: Exception) {
            }
        }

        fun logText(ctx: Context): String =
            PreferenceManager.getDefaultSharedPreferences(ctx).getString("service_log", "").orEmpty()

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, RemoteService::class.java))
            } catch (_: Exception) {
            }
        }

        fun showWakeNotification(ctx: Context, open: Intent) {
            val nm = ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel(WAKE_CHANNEL, "Prebudenie kamery", NotificationManager.IMPORTANCE_HIGH))
            }
            val pi = PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(ctx, WAKE_CHANNEL)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Firesport Cam – prebudenie na diaľku")
                .setContentText("Ťukni pre otvorenie kamery")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .build()
            try {
                nm.notify(WAKE_ID, n)
            } catch (_: Exception) {
            }
        }

        fun cancelWakeNotification(ctx: Context) {
            try {
                (ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(WAKE_ID)
            } catch (_: Exception) {
            }
        }
    }

    private var server: RemoteServer? = null
    private var serverKey = ""
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        RemoteHub.init(applicationContext)
        val p = PreferenceManager.getDefaultSharedPreferences(this)
        val port = Prefs.int(p, "remote_port", 8080).takeIf { it in 1024..65535 } ?: 8080
        val pin = Prefs.str(p, "remote_pin", "")
        startForegroundNow(port)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val key = "$port|$pin"
        if (server == null || key != serverKey) {
            server?.stop()
            server = RemoteServer(port, pin, RemoteHub).also { it.start() }
            serverKey = key
            log(this, "služba beží (port $port)" + if (intent == null) " – obnovená systémom" else "")
        }
        acquireLocks()
        return START_STICKY
    }

    private fun startForegroundNow(port: Int) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Diaľkové ovládanie", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, CameraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, RemoteService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val ips = NetUtil.ipAddresses()
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_online)
            .setContentTitle("Firesport Cam – diaľkové ovládanie beží")
            .setContentText(if (ips.isEmpty()) "Port $port (bez siete)" else ips.joinToString("  ") { "http://$it:$port" })
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Zastaviť", stop)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) {
            log(this, "upozornenie služby zlyhalo: ${e.javaClass.simpleName} ${e.message ?: ""}")
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FiresportCam:remote").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            }
            if (wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                    .createWifiLock(mode, "FiresportCam:remote").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        try {
            wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            wifiLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }
}

/** Po zapnutí telefónu alebo po aktualizácii aplikácie spustí službu (ak je zapnutá). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val p = PreferenceManager.getDefaultSharedPreferences(context)
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON" ||
            intent.action == "com.htc.intent.action.QUICKBOOT_POWERON"
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!boot && !updated) return
        val what = if (boot) "telefón zapnutý" else "aplikácia aktualizovaná"
        if (!RemoteService.isEnabled(context)) return
        if (boot && !p.getBoolean("remote_service_boot", false)) {
            RemoteService.log(context, "$what – spúšťanie po zapnutí je vypnuté")
            return
        }
        RemoteService.log(context, "$what – spúšťam službu")
        RemoteService.start(context)
    }
}
