package app.pulsecoach.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.DatePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AlertDialog
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.lifecycle.lifecycleScope
import app.pulsecoach.R
import app.pulsecoach.core.ExportSelection
import app.pulsecoach.core.HealthExporter
import app.pulsecoach.core.Profile
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

class MainActivity : AppCompatActivity() {

    private var hcHeightCm = 0.0

    private val permissions = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(HeightRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
    )

    private lateinit var exporter: HealthExporter
    private var startDate: LocalDate = LocalDate.now()
    private var endDate: LocalDate = LocalDate.now()
    private var currentPage: View? = null

    private val requestPermissions =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            if (granted.containsAll(permissions)) onPermissionsReady()
            else findViewById<TextView>(R.id.statusText).text = "Some permissions were not granted. Tap again to allow them."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        exporter = HealthExporter(this)

        setupSetupPage()
        setupProfilePage()
        setupDatesPage()
        setupDataPage()
        setupSettingsPage()
        setupTabs()

        // Launch straight into the app if permissions were already granted; otherwise show setup.
        lifecycleScope.launch {
            if (healthConnectReady() && checkGranted()) {
                onPermissionsReady()
            } else {
                showPage(R.id.pageSetup)
            }
        }
    }

    // ---- Setup ---------------------------------------------------------------

    private fun setupSetupPage() {
        val statusText = findViewById<TextView>(R.id.statusText)
        val btnOpenHc = findViewById<Button>(R.id.btnOpenHealthConnect)
        val btnGrant = findViewById<Button>(R.id.btnGrantPermissions)
        attachPressFeedback(R.id.btnGrantPermissions)

        when (HealthConnectClient.getSdkStatus(this)) {
            HealthConnectClient.SDK_UNAVAILABLE ->
                statusText.text = "Health Connect isn't available on this device."
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                statusText.text = "Health Connect needs to be installed or updated from the Play Store."
                btnOpenHc.visibility = View.VISIBLE
                btnOpenHc.setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.parse("market://details?id=com.google.android.apps.healthdata")
                    })
                }
            }
            else -> statusText.text = "Health Connect is ready. Allow access to continue."
        }

        btnGrant.setOnClickListener { requestPermissions.launch(permissions) }
    }

    private fun healthConnectReady(): Boolean =
        HealthConnectClient.getSdkStatus(this) == HealthConnectClient.SDK_AVAILABLE

    private suspend fun checkGranted(): Boolean = runCatching {
        HealthConnectClient.getOrCreate(this).permissionController.getGrantedPermissions()
            .containsAll(permissions)
    }.getOrDefault(false)

    /** Hides the setup page and its permission button for good, then opens the profile page. */
    private fun onPermissionsReady() {
        findViewById<Button>(R.id.btnGrantPermissions).visibility = View.GONE
        findViewById<Button>(R.id.btnOpenHealthConnect).visibility = View.GONE
        findViewById<TextView>(R.id.statusText).text = "Permissions granted. Ready to export."
        findViewById<View>(R.id.tabBar).visibility = View.VISIBLE
        prefillProfile()
        showPage(R.id.pageProfile)
    }

    private fun prefillProfile() {
        lifecycleScope.launch {
            val (h, w) = runCatching { exporter.prefillHeightWeight() }.getOrDefault(0.0 to 0.0)
            hcHeightCm = h
            val savedH = Profile.getHeightCm(this@MainActivity)
            val savedW = Profile.getWeightKg(this@MainActivity)
            showHeight(if (savedH > 0) savedH else h)
            showWeight(if (savedW > 0) savedW else w)
        }
    }

    // ---- Units (storage is always cm / kg) -----------------------------------

    private val unitPrefs by lazy { getSharedPreferences("pulse_coach_units", MODE_PRIVATE) }
    private var heightFtIn = false
    private var weightLb = false

    private fun readCm(): Double =
        if (heightFtIn) {
            val ft = findViewById<EditText>(R.id.heightFt).text.toString().toDoubleOrNull() ?: 0.0
            val inch = findViewById<EditText>(R.id.heightIn).text.toString().toDoubleOrNull() ?: 0.0
            (ft * 12 + inch) * 2.54
        } else {
            findViewById<EditText>(R.id.heightInput).text.toString().toDoubleOrNull() ?: 0.0
        }

    private fun readKg(): Double {
        val v = findViewById<EditText>(R.id.weightInput).text.toString().toDoubleOrNull() ?: 0.0
        return if (weightLb) v * 0.45359237 else v
    }

    private fun showHeight(cm: Double) {
        if (cm <= 0) return
        findViewById<EditText>(R.id.heightInput).setText("%.1f".format(cm))
        var totalIn = Math.round(cm / 2.54).toInt()
        val ft = totalIn / 12
        totalIn -= ft * 12
        findViewById<EditText>(R.id.heightFt).setText(ft.toString())
        findViewById<EditText>(R.id.heightIn).setText(totalIn.toString())
    }

    private fun showWeight(kg: Double) {
        if (kg <= 0) return
        val shown = if (weightLb) kg / 0.45359237 else kg
        findViewById<EditText>(R.id.weightInput).setText("%.1f".format(shown))
    }

    private fun applyUnitViews() {
        fun pill(id: Int, selected: Boolean) {
            val v = findViewById<TextView>(id)
            v.setBackgroundResource(if (selected) R.drawable.bg_pill_teal else R.drawable.bg_pill_outline)
            v.setTextColor(getColor(if (selected) R.color.amoled_black else R.color.text_primary))
        }
        pill(R.id.tvHeightCm, !heightFtIn)
        pill(R.id.tvHeightFtIn, heightFtIn)
        pill(R.id.tvWeightKg, !weightLb)
        pill(R.id.tvWeightLb, weightLb)
        findViewById<View>(R.id.heightCmRow).visibility = if (heightFtIn) View.GONE else View.VISIBLE
        findViewById<View>(R.id.heightFtInRow).visibility = if (heightFtIn) View.VISIBLE else View.GONE
        findViewById<EditText>(R.id.weightInput).hint = if (weightLb) "Weight (lb)" else "Weight (kg)"
    }

    private fun setHeightUnit(ftIn: Boolean) {
        if (ftIn == heightFtIn) return
        val cm = readCm()
        heightFtIn = ftIn
        showHeight(cm)
        applyUnitViews()
        unitPrefs.edit().putBoolean("height_ftin", ftIn).apply()
    }

    private fun setWeightUnit(lb: Boolean) {
        if (lb == weightLb) return
        val kg = readKg()
        weightLb = lb
        showWeight(kg)
        applyUnitViews()
        unitPrefs.edit().putBoolean("weight_lb", lb).apply()
    }

    /** Reads the inputs in whatever units are shown, stores metric values, and returns them. */
    private fun saveProfileFromInputs(): Pair<Double, Double> {
        val cm = readCm()
        val kg = readKg()
        Profile.save(this, cm, kg)
        return cm to kg
    }

    // ---- Pages & tabs --------------------------------------------------------

    private fun setupTabs() {
        findViewById<View>(R.id.tabProfile).setOnClickListener { showPage(R.id.pageProfile) }
        findViewById<View>(R.id.tabDates).setOnClickListener { showPage(R.id.pageDates) }
        findViewById<View>(R.id.tabData).setOnClickListener { showPage(R.id.pageData) }
    }

    private fun showPage(pageId: Int) {
        val next = findViewById<View>(pageId)
        val prev = currentPage
        if (prev === next) return
        currentPage = next

        prev?.animate()?.alpha(0f)?.translationX(-40f)?.setDuration(160)?.withEndAction {
            prev.visibility = View.GONE
            prev.translationX = 0f
        }?.start()

        next.alpha = 0f
        next.translationX = 40f
        next.visibility = View.VISIBLE
        next.animate().alpha(1f).translationX(0f).setDuration(260)
            .setInterpolator(DecelerateInterpolator()).start()

        if (pageId == R.id.pageData) staggerDataRows()
        updateTabs(pageId)
    }

    private fun updateTabs(pageId: Int) {
        val tabs = mapOf(
            R.id.tabProfile to R.id.pageProfile,
            R.id.tabDates to R.id.pageDates,
            R.id.tabData to R.id.pageData,
        )
        tabs.forEach { (tabId, target) ->
            val tab = findViewById<TextView>(tabId)
            val selected = target == pageId
            tab.setBackgroundResource(if (selected) R.drawable.bg_pill_teal else R.drawable.bg_pill_outline)
            tab.setTextColor(getColor(if (selected) R.color.amoled_black else R.color.text_primary))
        }
    }

    // ---- Profile page --------------------------------------------------------

    private fun setupProfilePage() {
        heightFtIn = unitPrefs.getBoolean("height_ftin", false)
        weightLb = unitPrefs.getBoolean("weight_lb", false)
        useShareSheet = unitPrefs.getBoolean("use_share_sheet", false)
        applyUnitViews()

        findViewById<View>(R.id.tvHeightCm).setOnClickListener { setHeightUnit(false) }
        findViewById<View>(R.id.tvHeightFtIn).setOnClickListener { setHeightUnit(true) }
        findViewById<View>(R.id.tvWeightKg).setOnClickListener { setWeightUnit(false) }
        findViewById<View>(R.id.tvWeightLb).setOnClickListener { setWeightUnit(true) }

        attachPressFeedback(R.id.btnProfileNext)
        findViewById<Button>(R.id.btnProfileNext).setOnClickListener {
            saveProfileFromInputs()
            showPage(R.id.pageDates)
        }
    }

    // ---- Dates page ----------------------------------------------------------

    private fun setupDatesPage() {
        setRange(LocalDate.now(), LocalDate.now())

        findViewById<View>(R.id.btnToday).setOnClickListener { setRange(LocalDate.now(), LocalDate.now()) }
        findViewById<View>(R.id.btnWeek).setOnClickListener { setRange(LocalDate.now().minusDays(6), LocalDate.now()) }
        findViewById<View>(R.id.btnTwoWeeks).setOnClickListener { setRange(LocalDate.now().minusDays(13), LocalDate.now()) }
        findViewById<View>(R.id.btnMonth).setOnClickListener { setRange(LocalDate.now().minusDays(29), LocalDate.now()) }
        findViewById<View>(R.id.btnYear).setOnClickListener { setRange(LocalDate.now().minusDays(364), LocalDate.now()) }

        findViewById<View>(R.id.tvStart).setOnClickListener {
            DatePickerDialog(this, { _, y, m, d -> setRange(LocalDate.of(y, m + 1, d), endDate) },
                startDate.year, startDate.monthValue - 1, startDate.dayOfMonth).show()
        }
        findViewById<View>(R.id.tvEnd).setOnClickListener {
            DatePickerDialog(this, { _, y, m, d -> setRange(startDate, LocalDate.of(y, m + 1, d)) },
                endDate.year, endDate.monthValue - 1, endDate.dayOfMonth).show()
        }

        listOf(R.id.btnToday, R.id.btnWeek, R.id.btnTwoWeeks, R.id.btnMonth, R.id.btnYear).forEach { attachPressFeedback(it) }
        findViewById<Button>(R.id.btnDatesNext).setOnClickListener { showPage(R.id.pageData) }
    }

    private fun setRange(s: LocalDate, e: LocalDate) {
        startDate = s
        endDate = e
        fun short(d: LocalDate) = d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + " " + "%02d".format(d.dayOfMonth)
        findViewById<TextView>(R.id.tvStart).text = short(s)
        findViewById<TextView>(R.id.tvStartYear).text = s.year.toString()
        findViewById<TextView>(R.id.tvEnd).text = short(e)
        findViewById<TextView>(R.id.tvEndYear).text = e.year.toString()
        findViewById<TextView>(R.id.rangeText).text = "Range: $s to $e"
    }

    // ---- Data page -----------------------------------------------------------

    private fun setupDataPage() {
        loadGif(R.id.gifSteps, "anim_steps")
        loadGif(R.id.gifSleep, "anim_sleep")
        loadGif(R.id.gifHeart, "anim_heart")
        startWorkoutBob()

        attachPressFeedback(R.id.btnExport)
        attachCheckboxPulse(R.id.chkAll)
        attachCheckboxPulse(R.id.chkFitness)
        attachCheckboxPulse(R.id.chkSleep)
        attachCheckboxPulse(R.id.chkHeart)

        val chkAll = findViewById<CheckBox>(R.id.chkAll)
        val chkFitness = findViewById<CheckBox>(R.id.chkFitness)
        val chkWorkouts = findViewById<CheckBox>(R.id.chkWorkouts)
        val chkSleep = findViewById<CheckBox>(R.id.chkSleep)
        val chkHeart = findViewById<CheckBox>(R.id.chkHeart)
        chkAll.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                chkFitness.isChecked = true; chkWorkouts.isChecked = true
                chkSleep.isChecked = true; chkHeart.isChecked = true
            }
        }

        findViewById<Button>(R.id.btnExport).setOnClickListener {
            val (heightCm, weightKg) = saveProfileFromInputs()
            val heightSource = if (hcHeightCm > 0 && Math.abs(heightCm - hcHeightCm) < 0.05) "Health Connect / Google Fit" else "manual entry"

            val selection = if (chkAll.isChecked) ExportSelection(true, true, true, true)
            else ExportSelection(chkFitness.isChecked, chkWorkouts.isChecked, chkSleep.isChecked, chkHeart.isChecked)

            lifecycleScope.launch {
                runCatching {
                    exporter.export(selection, startDate, endDate, heightCm, weightKg, heightSource)
                }.onSuccess { result ->
                    shareCsv(result.csvFile, heightCm, weightKg, result.readiness, result.readinessFormula, heightSource)
                }.onFailure {
                    Toast.makeText(this@MainActivity, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadGif(viewId: Int, rawName: String) {
        val iv = findViewById<ImageView>(viewId)
        runCatching {
            val resId = resources.getIdentifier(rawName, "raw", packageName)
            val src = ImageDecoder.createSource(resources, resId)
            val drawable = ImageDecoder.decodeDrawable(src)
            iv.setImageDrawable(drawable)
            (drawable as? AnimatedImageDrawable)?.start()
        }
    }

    private fun attachPressFeedback(viewId: Int) {
        findViewById<View>(viewId).setOnTouchListener { view, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(100).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    /** Slides the four data rows in one after another, each starting 70ms after the last. */
    private fun staggerDataRows() {
        val rows = listOf(R.id.chkFitness, R.id.chkWorkouts, R.id.chkSleep, R.id.chkHeart)
            .map { findViewById<CheckBox>(it).parent as View }
        rows.forEachIndexed { i, row ->
            row.alpha = 0f
            row.translationX = 60f
            row.animate()
                .alpha(1f)
                .translationX(0f)
                .setStartDelay(120L + 70L * i)
                .setDuration(320)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Up-down bob on the workout icon: slow when idle, quicker once Workouts is ticked. */
    private var workoutBob: ObjectAnimator? = null

    private fun startWorkoutBob() {
        val icon = findViewById<View>(R.id.gifWorkouts)
        val chk = findViewById<CheckBox>(R.id.chkWorkouts)
        fun bob(duration: Long) {
            workoutBob?.cancel()
            workoutBob = ObjectAnimator.ofFloat(icon, View.TRANSLATION_Y, 0f, -10f).apply {
                this.duration = duration
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
        bob(1100L)
        chk.setOnCheckedChangeListener { v, checked ->
            bob(if (checked) 450L else 1100L)
            v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
        }
    }

    private fun attachCheckboxPulse(viewId: Int) {
        findViewById<CheckBox>(viewId).setOnCheckedChangeListener { v, _ ->
            v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
        }
    }

    // ---- Send to AI ----------------------------------------------------------

    private data class AiApp(val label: String, val pkg: String)

    private val aiApps = listOf(
        AiApp("Claude", "com.anthropic.claude"),
        AiApp("ChatGPT", "com.openai.chatgpt"),
        AiApp("Gemini", "com.google.android.apps.bard"),
        AiApp("DeepSeek", "com.deepseek.chat"),
    )

    /** Default: pick an installed AI app. Two-finger triple tap switches to the Android share menu. */
    private var useShareSheet = false

    private fun shareCsv(
        csvFile: File,
        heightCm: Double,
        weightKg: Double,
        readiness: Int,
        readinessFormula: String,
        heightSource: String
    ) {
        val promptText = app.pulsecoach.core.PromptBuilder.build(
            heightCm, weightKg, startDate, endDate, csvFile.name, readiness, readinessFormula, heightSource
        )
        val csvUri = FileProvider.getUriForFile(this, "app.pulsecoach.fileprovider", csvFile)

        fun send(intent: Intent) {
            intent.apply {
                action = Intent.ACTION_SEND
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, csvUri)
                putExtra(Intent.EXTRA_TEXT, promptText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        }

        val installed = installedAiApps()
        val defaultApp = installed.firstOrNull { it.pkg == unitPrefs.getString("default_ai", null) }
        if (defaultApp != null && !useShareSheet) {
            send(Intent(Intent.ACTION_SEND).apply { setPackage(defaultApp.pkg) })
            return
        }
        if (useShareSheet || installed.isEmpty()) {
            if (!useShareSheet) Toast.makeText(this, "No supported AI app installed; opening share menu", Toast.LENGTH_LONG).show()
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, csvUri)
                putExtra(Intent.EXTRA_TEXT, promptText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Share with your AI coach"))
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Send to which AI?")
            .setItems(installed.map { it.label }.toTypedArray()) { _, which ->
                send(Intent(Intent.ACTION_SEND).apply { setPackage(installed[which].pkg) })
            }
            .show()
    }

    private fun installedAiApps(): List<AiApp> =
        aiApps.filter { packageManager.getLaunchIntentForPackage(it.pkg) != null }

    // ---- Settings page: send mode + default AI --------------------------------

    private fun setupSettingsPage() {
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            refreshSettings()
            showPage(R.id.pageSettings)
        }
        findViewById<View>(R.id.btnSettingsDone).setOnClickListener { showPage(R.id.pageData) }
        findViewById<View>(R.id.btnModeChat).setOnClickListener { setSendMode(useShareSheet = false) }
        findViewById<View>(R.id.btnModeShare).setOnClickListener { setSendMode(useShareSheet = true) }
        refreshSettings()
    }

    private fun setSendMode(useShareSheet: Boolean) {
        this.useShareSheet = useShareSheet
        unitPrefs.edit().putBoolean("use_share_sheet", useShareSheet).apply()
        refreshSettings()
    }

    /** Re-draws the send-mode pills and the list of installed AI apps. */
    private fun refreshSettings() {
        fun pill(id: Int, selected: Boolean) {
            val v = findViewById<TextView>(id)
            v.setBackgroundResource(if (selected) R.drawable.bg_pill_teal else R.drawable.bg_pill_outline)
            v.setTextColor(getColor(if (selected) R.color.amoled_black else R.color.text_primary))
        }
        pill(R.id.btnModeChat, !useShareSheet)
        pill(R.id.btnModeShare, useShareSheet)

        val list = findViewById<LinearLayout>(R.id.settingsAiList)
        list.removeAllViews()
        val defaultPkg = unitPrefs.getString("default_ai", null)
        val options = installedAiApps().map { it.label to it.pkg } + ("Ask every time" to null)
        options.forEach { (label, pkg) ->
            val selected = (pkg == defaultPkg) || (pkg == null && installedAiApps().none { it.pkg == defaultPkg })
            val row = TextView(this).apply {
                text = label
                gravity = android.view.Gravity.CENTER
                textSize = 15f
                textStyle()
                setBackgroundResource(if (selected) R.drawable.bg_pill_teal else R.drawable.bg_pill_outline)
                setTextColor(getColor(if (selected) R.color.amoled_black else R.color.text_primary))
                setOnClickListener {
                    val editor = unitPrefs.edit()
                    if (pkg == null) editor.remove("default_ai") else editor.putString("default_ai", pkg)
                    editor.apply()
                    refreshSettings()
                }
            }
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
                topMargin = dp(8)
            })
        }
    }

    private fun TextView.textStyle() = setTypeface(typeface, android.graphics.Typeface.BOLD)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---- Two-finger triple tap: switch between the AI picker and the share menu

    private val twoFingerTaps = ArrayDeque<Long>()
    private var twoFingerGesture = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount == 2) twoFingerGesture = true
            MotionEvent.ACTION_UP -> if (twoFingerGesture) {
                val now = SystemClock.uptimeMillis()
                twoFingerTaps.addLast(now)
                while (twoFingerTaps.isNotEmpty() && now - twoFingerTaps.first() > 900) twoFingerTaps.removeFirst()
                if (twoFingerTaps.size >= 3) {
                    twoFingerTaps.clear()
                    useShareSheet = !useShareSheet
                    unitPrefs.edit().putBoolean("use_share_sheet", useShareSheet).apply()
                    Toast.makeText(
                        this,
                        if (useShareSheet) "Share button: Android share menu" else "Share button: AI picker",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                twoFingerGesture = false
            }
            MotionEvent.ACTION_CANCEL -> twoFingerGesture = false
        }
        return super.dispatchTouchEvent(ev)
    }
}
