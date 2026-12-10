package sk.firesport.cam

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.io.FileOutputStream

/** Nastavenia rozdelené na karty. */
class SettingsActivity : AppCompatActivity() {

    companion object {
        /** (názov karty, stránka) */
        val TABS = listOf(
            "🎬 Video" to SettingsPageFragment.PAGE_VIDEO,
            "📷 Kamera" to SettingsPageFragment.PAGE_CAMERA,
            "🏆 Súťaž" to SettingsPageFragment.PAGE_COMPETITION,
            "🅰 Overlay 1" to SettingsPageFragment.PAGE_OVERLAY1,
            "🅱 Overlay 2" to SettingsPageFragment.PAGE_OVERLAY2,
            "ℹ Overlay 3" to SettingsPageFragment.PAGE_OVERLAY3,
            "🖼 Logo" to SettingsPageFragment.PAGE_LOGO,
            "📡 UDP" to SettingsPageFragment.PAGE_UDP,
            "🔌 RS232" to SettingsPageFragment.PAGE_SERIAL,
            "⚡ Automatika" to SettingsPageFragment.PAGE_AUTO,
            "🎥 Kamery a OBS" to SettingsPageFragment.PAGE_REMOTE,
            "⚙ Ostatné" to SettingsPageFragment.PAGE_OTHER
        )
        private const val M_HELP = 1
    }

    private lateinit var tabs: TabLayout
    private var currentPage = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = "Nastavenia"

        tabs = findViewById(R.id.tabs)
        for (t in TABS) tabs.addTab(tabs.newTab().setText(t.first))

        currentPage = savedInstanceState?.getInt("page", 0) ?: 0
        tabs.getTabAt(currentPage)?.select()
        if (savedInstanceState == null) showPage(currentPage)

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                showPage(tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", currentPage)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, M_HELP, 0, "Návod").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == M_HELP) {
            startActivity(Intent(this, HelpActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showPage(page: Int) {
        currentPage = page
        supportFragmentManager.beginTransaction()
            .replace(R.id.settings_container, SettingsPageFragment.newInstance(TABS.getOrNull(page)?.second ?: 0))
            .commit()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}

class SettingsPageFragment : PreferenceFragmentCompat() {

    companion object {
        const val PAGE_VIDEO = 0
        const val PAGE_CAMERA = 1
        const val PAGE_OVERLAY1 = 2
        const val PAGE_OVERLAY2 = 3
        const val PAGE_OVERLAY3 = 4
        const val PAGE_LOGO = 5
        const val PAGE_UDP = 6
        const val PAGE_AUTO = 7
        const val PAGE_REMOTE = 8
        const val PAGE_OTHER = 9
        const val PAGE_COMPETITION = 10
        const val PAGE_SERIAL = 11

        fun newInstance(page: Int) = SettingsPageFragment().apply {
            arguments = bundleOf("page" to page)
        }
    }

    private val prefs: SharedPreferences by lazy { PreferenceManager.getDefaultSharedPreferences(requireContext()) }

    /** null = aktuálne nastavenia, inak názov uloženého profilu */
    private var exportName: String? = null
    private val exportProfile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) doExport(uri)
    }
    private val importProfile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) doImport(uri)
    }

    private val pickLogo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importLogo(uri)
    }

    /** Keď sa prvok posunie v náhľade, aktualizujú sa aj posuvníky X/Y. */
    private val posListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key != null && (key.endsWith("_pos_x") || key.endsWith("_pos_y"))) {
            val p = findPreference<SeekBarPreference>(key) ?: return@OnSharedPreferenceChangeListener
            val v = sp.getInt(key, p.value)
            if (p.value != v) p.value = v
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        when (arguments?.getInt("page") ?: 0) {
            PAGE_VIDEO -> {
                setPreferencesFromResource(R.xml.prefs_video, rootKey)
                numberInput("preroll_seconds")
            }
            PAGE_CAMERA -> {
                setPreferencesFromResource(R.xml.prefs_camera, rootKey)
                findPreference<Preference>("reset_camera")?.setOnPreferenceClickListener {
                    val ed = prefs.edit()
                    Keys.CAMERA_STATE.forEach { ed.remove(it) }
                    ed.apply()
                    toast("Nastavenia kamery resetované")
                    true
                }
            }
            PAGE_COMPETITION -> {
                setPreferencesFromResource(R.xml.prefs_competition, rootKey)
                findPreference<EditTextPreference>("teams_list")?.apply {
                    setOnBindEditTextListener {
                        it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_CAP_WORDS
                        it.minLines = 4
                        it.isSingleLine = false
                    }
                    summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                        val n = (p.text ?: "").lines().count { it.isNotBlank() }
                        if (n == 0) "Jedno družstvo na riadok – zatiaľ prázdne" else "$n družstiev (jedno na riadok)"
                    }
                }
                findPreference<EditTextPreference>("team_name")?.summaryProvider =
                    Preference.SummaryProvider<EditTextPreference> { p -> p.text?.ifEmpty { null } ?: "(žiadne)" }
                findPreference<Preference>("attempt_reset")?.apply {
                    fun refresh() {
                        val at = preferenceManager.sharedPreferences?.getLong("attempt_reset_at", 0L) ?: 0L
                        summary = "Ďalší pokus každého družstva bude opäť 1." +
                            if (at > 0) "\nPosledné vynulovanie: " +
                                java.text.SimpleDateFormat("d.M.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
                            else ""
                    }
                    refresh()
                    setOnPreferenceClickListener {
                        androidx.appcompat.app.AlertDialog.Builder(requireContext())
                            .setTitle("Vynulovať počítadlo pokusov?")
                            .setMessage("Pokusy všetkých družstiev sa budú rátať znova od 1. Nahrané videá ostanú zachované.")
                            .setPositiveButton("Vynulovať") { _, _ ->
                                preferenceManager.sharedPreferences?.let { Teams.resetCounter(it, null) }
                                refresh()
                                android.widget.Toast.makeText(requireContext(), "Počítadlo pokusov vynulované", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Zrušiť", null)
                            .show()
                        true
                    }
                }
                val cat = category(preferenceScreen, "Výsledky")
                cat.add(Preference(preferenceManager.context).apply {
                    title = "📊 Otvoriť výsledkovú tabuľku"
                    summary = "Poradie družstiev z nahraných pokusov, export do Excelu"
                    setOnPreferenceClickListener {
                        startActivity(Intent(requireContext(), ResultsActivity::class.java))
                        true
                    }
                })
            }
            PAGE_OVERLAY1 -> buildOverlayPage(1)
            PAGE_OVERLAY2 -> buildOverlayPage(2)
            PAGE_OVERLAY3 -> buildOverlayPage(3)
            PAGE_LOGO -> buildLogoPage()
            PAGE_SERIAL -> buildSerialPage(rootKey)
            PAGE_UDP -> {
                setPreferencesFromResource(R.xml.prefs_udp, rootKey)
                numberInput("udp_port")
                numberInput("udp_timeout")
                numberInput("udp_max_len")
                numberInput("udp_announce_port")
                addUdpInfo()
            }
            PAGE_AUTO -> {
                setPreferencesFromResource(R.xml.prefs_auto, rootKey)
                numberInput("auto_stop_after_final")
                numberInput("auto_stop_after")
                numberInput("marker_stable_ms")
                numberInput("replay_before_s")
            }
            PAGE_REMOTE -> {
                setPreferencesFromResource(R.xml.prefs_remote, rootKey)
                numberInput("remote_port")
                addServiceCategory()
                addRemoteInfo()
            }
            else -> {
                setPreferencesFromResource(R.xml.prefs_other, rootKey)
                addProfilesCategory(preferenceScreen)
                addCleanupCategory(preferenceScreen)
                addInfoCategory(preferenceScreen)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.resumePending(requireActivity())
        prefs.registerOnSharedPreferenceChangeListener(posListener)
        if (serialStatusPref != null) uiHandler.post(serialTicker)
        refreshServicePerms()
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(posListener)
        uiHandler.removeCallbacks(serialTicker)
        super.onPause()
    }

    // ------------------------------------------------------------------ RS232

    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var serialStatusPref: Preference? = null
    private var serialStatsPref: Preference? = null
    private val serialTicker = object : Runnable {
        override fun run() {
            serialStatusPref?.summary = SerialHub.status + (if (SerialHub.deviceName.isNotEmpty()) "\n" + SerialHub.deviceName else "")
            serialStatsPref?.summary =
                "${SerialHub.rxRate} správ/s prijatých • ${SerialHub.txRate}/s odoslaných cez UDP\n" +
                    "spolu: prijaté ${SerialHub.rxCount.get()}, odoslané ${SerialHub.txCount.get()}, " +
                    "ignorované ${SerialHub.ignoredCount.get()}, zahodené ${SerialHub.droppedCount.get()}, chyby ${SerialHub.errorCount.get()}\n" +
                    "posledná: " + SerialHub.lastLine.take(60).ifEmpty { "–" }
            uiHandler.postDelayed(this, 1000)
        }
    }

    private fun buildSerialPage(rootKey: String?) {
        SerialHub.init(requireContext())
        setPreferencesFromResource(R.xml.prefs_serial, rootKey)
        val ctx = preferenceManager.context
        for (k in listOf("rs_port_index", "rs_gap_ms", "rs_max_len", "rs_udp_port")) numberInput(k)
        findPreference<ListPreference>("rs_device")?.apply {
            val devs = SerialHub.devices(requireContext())
            val cur = prefs.getString("rs_device", "auto") ?: "auto"
            val labels = arrayListOf("Automaticky – prvý nájdený")
            val values = arrayListOf("auto")
            devs.forEach { labels.add(it.second); values.add(it.first) }
            if (cur !in values) {
                labels.add("$cur (teraz nepripojený)")
                values.add(cur)
            }
            entries = labels.toTypedArray()
            entryValues = values.toTypedArray()
            summaryProvider = Preference.SummaryProvider<ListPreference> { p ->
                (p.entry?.toString() ?: "Automaticky") + if (devs.isEmpty()) "\nŽiadny prevodník nie je pripojený" else "\nPripojené: ${devs.size}"
            }
        }
        findPreference<EditTextPreference>("rs_ignore")?.apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                it.minLines = 5
                it.isSingleLine = false
                it.hint = "T:00.00\n*ERROR*\nM:*\nre:^PING"
            }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                val n = (p.text ?: "").lines().count { it.isNotBlank() && !it.trim().startsWith("#") }
                if (n == 0) "Zatiaľ nič – všetky správy idú ďalej" else "$n pravidiel (jedno na riadok)"
            }
        }
        findPreference<EditTextPreference>("rs_udp_ips")?.apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                it.minLines = 3
                it.isSingleLine = false
                it.hint = "192.168.1.50\n192.168.1.51"
            }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                val l = (p.text ?: "").split(',', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                if (l.isEmpty()) "Pre režim „Len zadané IP adresy“ – jedna na riadok" else l.joinToString(", ")
            }
        }
        // nápoveda k ignorovaným textom pod zoznam
        (findPreference<EditTextPreference>("rs_ignore")?.parent)?.add(info(
            "Ako písať pravidlá",
            "Jeden text na riadok:\n" +
                "T:00.00 – presne tento text\n" +
                "*ERROR* – obsahuje\n" +
                "M:* – začína\n" +
                "*;; – končí\n" +
                "re:^PING – regulárny výraz\n" +
                "# poznámka – riadok sa preskočí"
        ))

        val screen = preferenceScreen
        val cat = PreferenceCategory(ctx).apply {
            title = "Stav a test"
            isIconSpaceReserved = false
            order = -1
        }
        screen.addPreference(cat)
        serialStatusPref = info("Stav", SerialHub.status).also { cat.add(it) }
        serialStatsPref = info("Počítadlá", "–").also { cat.add(it) }
        cat.add(Preference(ctx).apply {
            title = "🔌 Pripojiť znova / povoliť USB"
            summary = "Po pripojení prevodníka alebo ak si odmietol povolenie"
            setOnPreferenceClickListener {
                SerialHub.reconnect()
                toast("Hľadám prevodník…")
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "⚡ Test výkonu: 250 správ/s počas 10 s"
            summary = "Pošle skúšobné časy celou cestou (filter → UDP → aplikácia) aj bez prevodníka. Prijaté a odoslané musia byť 250/s."
            setOnPreferenceClickListener {
                if (!SerialHub.isRunning()) toast("Najprv zapni „Prijímať RS232“")
                else {
                    SerialHub.resetCounters()
                    SerialHub.runTest(250, 10)
                    toast("Test beží 10 s…")
                }
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "Vynulovať počítadlá"
            setOnPreferenceClickListener {
                SerialHub.resetCounters()
                true
            }
        })
        uiHandler.removeCallbacks(serialTicker)
        uiHandler.post(serialTicker)
    }

    // ------------------------------------------------------------------ export / import profilu

    private fun doExport(uri: Uri) {
        val c = requireContext()
        try {
            val json = ProfileStore.exportJson(c, prefs, exportName)
            c.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toString(2).toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("súbor sa nedá zapísať")
            toast("Profil exportovaný")
        } catch (e: Exception) {
            toast("Export zlyhal: ${e.message}")
        }
    }

    private fun doImport(uri: Uri) {
        val c = requireContext()
        val parsed = try {
            val text = c.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw IllegalStateException("súbor sa nedá čítať")
            ProfileStore.parseImport(text)
        } catch (e: Exception) {
            toast("Import zlyhal: ${e.message}")
            return
        }
        textDialog("Názov importovaného profilu", parsed.name.ifEmpty { "Import" }) { name ->
            if (name.isEmpty()) return@textDialog
            if (!ProfileStore.saveImported(c, name, parsed)) {
                toast("Profil sa nepodarilo uložiť")
                return@textDialog
            }
            AlertDialog.Builder(c)
                .setTitle("Profil „$name“ importovaný")
                .setMessage("Načítať ho hneď? Aktuálne nastavenia sa nahradia nastaveniami z profilu (${parsed.count} položiek).")
                .setPositiveButton("Načítať") { _, _ ->
                    if (ProfileStore.load(c, prefs, name)) {
                        toast("Profil „$name“ načítaný")
                        requireActivity().recreate()
                    } else toast("Načítanie zlyhalo")
                }
                .setNegativeButton("Neskôr") { _, _ -> requireActivity().recreate() }
                .show()
        }
    }

    private fun toast(s: String) = Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()

    private fun numberInput(key: String) {
        findPreference<EditTextPreference>(key)?.setOnBindEditTextListener {
            it.inputType = InputType.TYPE_CLASS_NUMBER
            it.setSelection(it.text.length)
        }
    }

    private fun category(group: PreferenceGroup, title: String): PreferenceCategory {
        val cat = PreferenceCategory(preferenceManager.context).apply {
            this.title = title
            isIconSpaceReserved = false
        }
        group.addPreference(cat)
        return cat
    }

    private fun PreferenceGroup.add(p: Preference) {
        p.isIconSpaceReserved = false
        addPreference(p)
    }

    private fun info(title: String, summary: String) = Preference(preferenceManager.context).apply {
        this.title = title
        this.summary = summary
        isSelectable = false
    }

    // ------------------------------------------------------------------ overlay

    private fun buildOverlayPage(n: Int) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen
        val d = Defaults.overlay(n)
        fun k(s: String) = Keys.ov(n, s)

        screen.add(OverlayPreviewPreference(ctx, n - 1))

        screen.add(SwitchPreferenceCompat(ctx).apply {
            key = k("enabled"); title = "Zobraziť overlay $n"
            summary = if (n == 3) "Informačný riadok – napr. súťaž, dátum a čas" else "Kreslí sa do náhľadu aj do nahraného videa"
            setDefaultValue(d.enabled)
        })

        val text = category(screen, "Text")
        text.add(textPref(ctx, k("prefix"), "Prefix – text pred hodnotou z UDP", d.prefix))
        text.add(textPref(ctx, k("suffix"), "Sufix – text za hodnotou z UDP", d.suffix))
        text.add(textPref(ctx, k("default"), "Predvolený text (kým nepríde UDP)", d.defaultText))
        text.add(info(
            "Zástupné texty",
            "{datum}  dnešný dátum\n{cas}  aktuálny čas (s sekundami)\n{hhmm}  čas bez sekúnd\n" +
                "{sutaz}  názov súťaže\n{profil}  názov profilu\n{rec}  dĺžka nahrávania\n\\n  nový riadok"
        ))

        val look = category(screen, "Písmo")
        look.add(seekPref(ctx, k("text_size"), "Veľkosť textu (% výšky videa)", 1, 30, d.textSize))
        look.add(ColorPreference(ctx).apply {
            key = k("text_color"); title = "Farba textu"; setDefaultValue(d.textColor)
        })
        look.add(ListPreference(ctx).apply {
            key = k("font"); title = "Typ písma"; dialogTitle = "Typ písma"
            entries = arrayOf<CharSequence>("Bezpätkové", "Neproporcionálne (vhodné na čísla)", "Pätkové", "Zúžené")
            entryValues = arrayOf<CharSequence>("sans", "mono", "serif", "condensed")
            setDefaultValue(d.font)
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        })
        look.add(SwitchPreferenceCompat(ctx).apply {
            key = k("bold"); title = "Tučné písmo"; setDefaultValue(d.bold)
        })
        look.add(SwitchPreferenceCompat(ctx).apply {
            key = k("outline"); title = "Obrys textu"
            summary = "Obrys vo farbe pozadia – čitateľné aj bez pozadia"
            setDefaultValue(d.outline)
        })

        val bg = category(screen, "Pozadie")
        bg.add(ColorPreference(ctx).apply {
            key = k("bg_color"); title = "Farba pozadia"; setDefaultValue(d.bgColor)
        })
        bg.add(seekPref(ctx, k("bg_opacity"), "Krytie pozadia % (0 = priehľadné, 100 = plné)", 0, 100, d.bgOpacity))
        bg.add(seekPref(ctx, k("padding"), "Okraj okolo textu (% veľkosti textu)", 0, 150, d.padding))
        bg.add(seekPref(ctx, k("corner"), "Zaoblenie rohov (% veľkosti textu)", 0, 100, d.corner))

        val pos = category(screen, "Pozícia")
        pos.add(seekPref(ctx, k("pos_x"), "Vodorovne % (0 = vľavo, 100 = vpravo)", 0, 100, d.posX))
        pos.add(seekPref(ctx, k("pos_y"), "Zvisle % (0 = hore, 100 = dole)", 0, 100, d.posY))
    }

    private fun buildLogoPage() {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen

        screen.add(OverlayPreviewPreference(ctx, LOGO_INDEX))
        screen.add(SwitchPreferenceCompat(ctx).apply {
            key = "logo_enabled"; title = "Zobraziť logo"
            summary = "Obrázok (napr. logo klubu) vpálený do videa"
            setDefaultValue(false)
        })
        screen.add(Preference(ctx).apply {
            title = "Vybrať obrázok…"
            summary = if (File(prefs.getString("logo_path", "") ?: "").exists()) "Obrázok je nastavený – ťukni pre zmenu"
            else "Najlepšie PNG s priehľadným pozadím"
            setOnPreferenceClickListener {
                pickLogo.launch("image/*")
                true
            }
        })
        screen.add(seekPref(ctx, "logo_size", "Veľkosť (% výšky videa)", 2, 60, 12))
        screen.add(seekPref(ctx, "logo_opacity", "Krytie %", 5, 100, 90))
        screen.add(seekPref(ctx, "logo_pos_x", "Vodorovne % (0 = vľavo, 100 = vpravo)", 0, 100, 97))
        screen.add(seekPref(ctx, "logo_pos_y", "Zvisle % (0 = hore, 100 = dole)", 0, 100, 4))
    }

    private fun importLogo(uri: Uri) {
        val ctx = requireContext()
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: throw IllegalStateException("Obrázok sa nedá načítať")
            val max = 1024
            val scaled = if (bmp.width > max || bmp.height > max) {
                val k = max.toFloat() / maxOf(bmp.width, bmp.height)
                Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
            } else bmp
            val out = File(ctx.filesDir, "logo.png")
            FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            prefs.edit()
                .putString("logo_path", out.absolutePath)
                .putBoolean("logo_enabled", true)
                .putLong("logo_ver", System.currentTimeMillis())
                .apply()
            findPreference<SwitchPreferenceCompat>("logo_enabled")?.isChecked = true
            toast("Logo nastavené")
        } catch (e: Exception) {
            toast("Logo sa nepodarilo načítať: ${e.message}")
        }
    }

    private fun textPref(ctx: Context, key: String, title: String, def: String) =
        EditTextPreference(ctx).apply {
            this.key = key
            this.title = title
            dialogTitle = title
            dialogMessage = "Tip: \\n = nový riadok, {datum} {cas} {sutaz} …"
            setDefaultValue(def)
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                val t = p.text
                if (t.isNullOrEmpty()) "(prázdne)" else "„$t“"
            }
        }

    private fun seekPref(ctx: Context, key: String, title: String, min: Int, max: Int, def: Int) =
        SeekBarPreference(ctx).apply {
            this.key = key
            this.title = title
            this.max = max
            this.min = min
            showSeekBarValue = true
            updatesContinuously = true
            setDefaultValue(def)
        }

    // ------------------------------------------------------------------ info

    private fun addUdpInfo() {
        val ips = NetUtil.ipAddresses()
        val port = prefs.getString("udp_port", "5000") ?: "5000"
        val cat = category(preferenceScreen, "Kam posielať")
        cat.add(info(
            "Adresa telefónu",
            if (ips.isEmpty()) "Nie je pripojená sieť (Wi-Fi / hotspot)" else ips.joinToString("\n") { "$it : $port" }
        ))
        cat.add(info(
            "Príklady správ",
            "Rovnaký text:  12.34\n" +
                "Rozdelenie:  L 12.34;P 13.01;Družstvo A\n" +
                "Podľa predpony:  1:12.34  alebo  2:13.01\n" +
                "Príkazy:  START  STOP  MARK  MARK:text  CLEAR  CLEAR:1  TEAM:názov"
        ))
    }

    // ------------------------------------------------------------------ služba na pozadí

    private var overlayPermPref: Preference? = null
    private var batteryPermPref: Preference? = null
    private var serviceLogPref: Preference? = null

    private fun addServiceCategory() {
        val ctx = preferenceManager.context
        val apply = Preference.OnPreferenceChangeListener { _, _ ->
            // nová hodnota sa uloží až po návrate z listenera – službu prepni o chvíľu
            uiHandler.post {
                if (RemoteService.isEnabled(ctx)) RemoteService.start(ctx) else RemoteService.stop(ctx)
            }
            true
        }
        findPreference<Preference>("remote_enabled")?.onPreferenceChangeListener = apply
        findPreference<Preference>("remote_service")?.onPreferenceChangeListener = apply
        findPreference<Preference>("remote_pin")?.onPreferenceChangeListener = apply
        findPreference<Preference>("remote_port")?.onPreferenceChangeListener = apply

        val cat = category(preferenceScreen, "Prebúdzanie z pozadia")
        overlayPermPref = Preference(ctx).apply {
            title = "Povoliť otváranie aplikácie z pozadia"
            setOnPreferenceClickListener {
                openSafe(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                true
            }
        }
        cat.add(overlayPermPref!!)
        batteryPermPref = Preference(ctx).apply {
            title = "Vypnúť šetrenie batérie pre aplikáciu"
            setOnPreferenceClickListener {
                @Suppress("BatteryLife")
                val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                if (!openSafe(i)) openSafe(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                true
            }
        }
        cat.add(batteryPermPref!!)
        cat.add(Preference(ctx).apply {
            title = "Autoštart (Xiaomi, Huawei, Oppo, Vivo…)"
            summary = "Bez Autoštartu systém po zapnutí telefónu aplikáciu nespustí – služba nenabehne sama. Ťukni a zapni Firesport Cam."
            setOnPreferenceClickListener {
                val tries = listOf(
                    android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    android.content.ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                    android.content.ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    android.content.ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                    android.content.ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    android.content.ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
                )
                if (tries.none { openSafe(Intent().setComponent(it)) })
                    openSafe(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "Ďalšie povolenia aplikácie (Xiaomi / MIUI)"
            summary = "Xiaomi: Ďalšie povolenia → „Zobrazovať vyskakovacie okná pri behu na pozadí“ a „Zobraziť na uzamknutej obrazovke“ zapni, " +
                "Autoštart zapni, Šetrič batérie → Bez obmedzení. Inak sa aplikácia z webu neotvorí."
            setOnPreferenceClickListener {
                val miui = Intent("miui.intent.action.APP_PERM_EDITOR")
                    .putExtra("extra_pkgname", ctx.packageName)
                if (!openSafe(miui)) openSafe(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                true
            }
        })
        serviceLogPref = info("Záznam služby", "")
        cat.add(serviceLogPref!!)
        cat.add(info(
            "Ako to funguje",
            "Keď je zapnutá služba, webová stránka beží stále – aj keď aplikáciu zatvoríš alebo zhasneš telefón. " +
                "Na stránke sa zobrazí „Aplikácia spí“ a tlačidlo ⏻ Prebudiť; tlačidlo ● REC ju prebudí a hneď spustí nahrávanie. " +
                "Tlačidlo 💤 Uspať aplikáciu zatvorí (kamera sa vypne, šetrí batériu). Kamera nahráva len pri otvorenej aplikácii – preto sa pri nahrávaní prebúdza."
        ))
        refreshServicePerms()
    }

    private fun openSafe(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    private fun refreshServicePerms() {
        val ctx = context ?: return
        overlayPermPref?.summary =
            if (android.os.Build.VERSION.SDK_INT < 29 || android.provider.Settings.canDrawOverlays(ctx)) "✅ Povolené"
            else "❌ Nepovolené – bez toho sa aplikácia z webu neotvorí (zobrazí sa len upozornenie). Ťukni a zapni „Zobrazovať cez iné aplikácie“."
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        serviceLogPref?.summary = RemoteService.logText(ctx).ifBlank {
            "Zatiaľ nič. Ak po reštarte telefónu nepribudne riadok „telefón zapnutý“, systém aplikáciu nespustil – zapni Autoštart."
        }
        batteryPermPref?.summary =
            if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) "✅ Bez obmedzení"
            else "⚠ Systém môže službu po čase uspať. Ťukni a povoľ."
    }

    private fun addRemoteInfo() {
        val ips = NetUtil.ipAddresses()
        val port = Prefs.int(prefs, "remote_port", 8080)
        val cat = category(preferenceScreen, "Ako sa pripojiť")
        cat.add(info(
            "Adresa v prehliadači",
            if (ips.isEmpty()) "Telefón nie je pripojený k sieti" else ips.joinToString("\n") { "http://$it:$port" }
        ))
        cat.add(info(
            "OBS – najlepšia kvalita (Full HD, 30/60 fps)",
            if (ips.isEmpty()) "Telefón nie je pripojený k sieti"
            else "Zdroj → Zdroj médií (Media Source) → zruš „Lokálny súbor“, Vstup:\n" +
                ips.joinToString("\n") { "http://$it:$port/stream.ts" } +
                "\nFormát vstupu nechaj prázdny, Sieťové vyrovnávanie 0–1 MB. Oneskorenie cca 0,5–1 s."
        ))
        cat.add(info(
            "OBS – cez prehliadač",
            if (ips.isEmpty()) "Telefón nie je pripojený k sieti"
            else "Zdroj → Prehliadač (Browser Source), URL:\n" + ips.joinToString("\n") { "http://$it:$port/obs" } +
                "\nŠírka 1920, výška 1080. Iba obraz – zvuk pridaj v OBS z mikrofónu."
        ))
        cat.add(info(
            "60 fps",
            "Živý obraz má 60 fps len vtedy, keď kamera beží na 60 fps (🎬 Video → Snímky za sekundu: 60). " +
                "Full HD 60 potrebuje silnejší telefón a dobrú Wi-Fi (5 GHz alebo hotspot)."
        ))
        cat.add(info(
            "Postup",
            "1. Druhý mobil alebo PC pripoj na rovnakú Wi-Fi (alebo na hotspot tohto telefónu).\n" +
                "2. V prehliadači otvor adresu vyššie.\n" +
                "3. Ovládanie funguje, kým je Firesport Cam otvorená – alebo stále, ak je zapnutá „Beží na pozadí ako služba“."
        ))
    }

    private fun addProfilesCategory(screen: PreferenceScreen) {
        val ctx = preferenceManager.context
        val cat = category(screen, "Profily nastavení")
        val current = prefs.getString("profile_name", "") ?: ""
        cat.add(info("Aktívny profil", current.ifEmpty { "(žiadny)" }))
        cat.add(Preference(ctx).apply {
            title = "Uložiť aktuálne nastavenia ako profil…"
            setOnPreferenceClickListener {
                textDialog("Názov profilu", current) { name ->
                    if (name.isEmpty()) return@textDialog
                    if (ProfileStore.save(requireContext(), prefs, name)) {
                        toast("Profil „$name“ uložený")
                        requireActivity().recreate()
                    } else toast("Uloženie zlyhalo")
                }
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "Načítať profil…"
            setOnPreferenceClickListener {
                val list = ProfileStore.list(requireContext())
                if (list.isEmpty()) toast("Zatiaľ nemáš uložené žiadne profily")
                else AlertDialog.Builder(requireContext())
                    .setTitle("Načítať profil")
                    .setItems(list.toTypedArray()) { _, w ->
                        if (ProfileStore.load(requireContext(), prefs, list[w])) {
                            toast("Profil „${list[w]}“ načítaný")
                            requireActivity().recreate()
                        } else toast("Načítanie zlyhalo")
                    }
                    .show()
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "📤 Exportovať do súboru…"
            summary = "Uloží nastavenia (aj logo) do súboru .json – na zálohu alebo do iného telefónu"
            setOnPreferenceClickListener {
                val list = ProfileStore.list(requireContext())
                val labels = arrayOf("Aktuálne nastavenia") + list.map { "Profil „$it“" }
                AlertDialog.Builder(requireContext())
                    .setTitle("Čo exportovať")
                    .setItems(labels) { _, w ->
                        exportName = if (w == 0) null else list[w - 1]
                        val base = VideoStore.safeName(exportName ?: current.ifEmpty { "nastavenia" }).replace(' ', '_')
                        exportProfile.launch("FiresportCam_$base.json")
                    }
                    .show()
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "📥 Importovať zo súboru…"
            summary = "Načíta profil zo súboru .json (export z tejto alebo inej Firesport Cam)"
            setOnPreferenceClickListener {
                importProfile.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "Vymazať profil…"
            setOnPreferenceClickListener {
                val list = ProfileStore.list(requireContext())
                if (list.isEmpty()) toast("Žiadne profily")
                else AlertDialog.Builder(requireContext())
                    .setTitle("Vymazať profil")
                    .setItems(list.toTypedArray()) { _, w ->
                        ProfileStore.delete(requireContext(), list[w])
                        if (current == list[w]) prefs.edit().putString("profile_name", "").apply()
                        toast("Profil vymazaný")
                        requireActivity().recreate()
                    }
                    .show()
                true
            }
        })
    }

    private fun textDialog(title: String, initial: String, onOk: (String) -> Unit) {
        val input = EditText(requireContext()).apply {
            setText(initial)
            inputType = InputType.TYPE_CLASS_TEXT
            setSelectAllOnFocus(true)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(requireContext()).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setView(box)
            .setPositiveButton("OK") { _, _ -> onOk(input.text.toString().trim()) }
            .setNegativeButton("Zrušiť", null)
            .show()
    }

    private fun addCleanupCategory(screen: PreferenceScreen) {
        val ctx = preferenceManager.context
        val cat = category(screen, "🧹 Upratovanie")
        cat.add(Preference(ctx).apply {
            title = "Upratať aplikáciu…"
            summary = Cleanup.summary(ctx) + "\nDočasné súbory, staré alebo neúspešné videá, družstvá, nastavenia – bez odinštalovania."
            setOnPreferenceClickListener {
                Cleanup.showDialog(requireActivity()) { requireActivity().recreate() }
                true
            }
        })
    }

    private fun addInfoCategory(screen: PreferenceScreen) {
        val ctx = preferenceManager.context
        val cat = category(screen, "Informácie")

        cat.add(Preference(ctx).apply {
            title = "📖 Návod"
            summary = "Ako aplikáciu používať"
            setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), HelpActivity::class.java))
                true
            }
        })
        cat.add(info("Priečinok s videami", VideoStore.root(ctx).absolutePath))
        val version = try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        cat.add(info("Verzia", "Firesport Cam $version (${Updater.currentVersionCode(ctx)})"))
        addUpdateCategory(screen)
    }

    private fun addUpdateCategory(screen: PreferenceScreen) {
        val ctx = preferenceManager.context
        val cat = category(screen, "Aktualizácie")
        cat.add(SwitchPreferenceCompat(ctx).apply {
            key = "update_auto"
            setDefaultValue(true)
            isIconSpaceReserved = false
            title = "Automaticky hľadať novú verziu"
            summary = "Pri spustení (najviac raz za 6 h, keď je internet) sa pozrie na GitHub a ponúkne novú verziu. Bez potvrdenia sa nič neinštaluje, počas nahrávania sa nič neponúka."
        })
        cat.add(Preference(ctx).apply {
            title = "🔄 Skontrolovať aktualizácie teraz"
            summary = "Verzia ${Updater.currentVersionName(ctx)} – hľadať novšiu na GitHube"
            setOnPreferenceClickListener {
                prefs.edit().remove("update_skip").apply()
                Updater.manualCheck(requireActivity())
                true
            }
        })
        cat.add(Preference(ctx).apply {
            title = "Všetky verzie na GitHube"
            summary = Updater.RELEASES_PAGE
            setOnPreferenceClickListener {
                Updater.openReleases(requireContext())
                true
            }
        })
    }
}
