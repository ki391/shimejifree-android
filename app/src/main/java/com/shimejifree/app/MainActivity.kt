package com.shimejifree.app

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var btnToggle: Button
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var statusBadge: LinearLayout
    private lateinit var rosterTitle: TextView
    private lateinit var rosterContainer: LinearLayout
    private lateinit var toastBanner: ToastBannerController

    private val selectedPackIds = linkedSetOf<String>()
    private var maxMascots = 3

    private val importPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importPackAsync(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences(ShimejiOverlayService.PREFS_NAME, MODE_PRIVATE)
        loadSelectedRoster()

        val dp = { v: Int -> ThemeUi.dp(this, v) }
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Palette.bgCanvas)
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(40))
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(
                dp(20) + bars.left,
                dp(16) + bars.top,
                dp(20) + bars.right,
                dp(40) + bars.bottom
            )
            insets
        }

        content.addView(buildHeader(dp))
        content.addView(buildHeroControls(dp))
        content.addView(buildRosterCard(dp))
        content.addView(buildImportCard(dp))
        content.addView(buildTuningCard(dp))

        scroll.addView(content)
        rootFrame.addView(scroll)
        toastBanner = ToastBannerController(this, lifecycleScope, rootFrame)
        setContentView(rootFrame)

        rebuildRosterViews()
        observeServiceState()
        requestNotifPermissionIfNeeded()
        handleIncomingImportIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingImportIntent(intent)
    }

    private fun handleIncomingImportIntent(incoming: Intent?) {
        if (incoming == null) return
        val uri: Uri? = when (incoming.action) {
            Intent.ACTION_VIEW -> incoming.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) {
            incoming.data = null
            incoming.action = Intent.ACTION_MAIN
            importPackAsync(uri)
        }
    }

    private fun loadSelectedRoster() {
        maxMascots = prefs.getInt("max_mascots", 3).coerceIn(1, 8)
        val raw = prefs.getString("selected_packs", ShimejiPackStore.ID_AOI) ?: ShimejiPackStore.ID_AOI
        selectedPackIds.clear()
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { id ->
            if (selectedPackIds.size < maxMascots) selectedPackIds.add(id)
        }
        if (selectedPackIds.isEmpty()) {
            selectedPackIds.add(ShimejiPackStore.ID_AOI)
        }
    }

    private fun saveSelectedRoster() {
        prefs.edit { putString("selected_packs", selectedPackIds.joinToString(",")) }
    }

    private fun buildHeader(dp: (Int) -> Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(14))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(
                TextView(this@MainActivity).apply {
                    setText(R.string.app_name)
                    textSize = 28f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Palette.textPrimary)
                }
            )
            addView(
                TextView(this@MainActivity).apply {
                    setText(R.string.app_subtitle)
                    textSize = 13.5f
                    setTextColor(Palette.textSecondary)
                }
            )
        }

        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) }
        }
        statusLabel = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        statusBadge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = getString(R.string.status_desc)
            setPadding(dp(12), dp(6), dp(13), dp(6))
            addView(statusDot)
            addView(statusLabel)
        }

        row.addView(titleCol)
        row.addView(statusBadge)
        return row
    }

    private fun buildHeroControls(dp: (Int) -> Int): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }

        btnToggle = Button(this).apply {
            isAllCaps = false
            textSize = 15.5f
            minimumHeight = dp(52)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    showOverlayDialog()
                    return@setOnClickListener
                }
                if (ShimejiOverlayService.isRunning) {
                    stopService(Intent(this@MainActivity, ShimejiOverlayService::class.java))
                } else {
                    startForegroundService(Intent(this@MainActivity, ShimejiOverlayService::class.java))
                }
            }
        }

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val btnSpawn = Button(this).apply {
            setText(R.string.btn_spawn_one)
            isAllCaps = false
            textSize = 13.5f
            minimumHeight = dp(48)
            setTextColor(Palette.textPrimary)
            background = ThemeUi.createPillDrawable(this@MainActivity, Palette.pillIdle)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    showOverlayDialog()
                    return@setOnClickListener
                }
                if (!ShimejiOverlayService.isRunning) {
                    startForegroundService(Intent(this@MainActivity, ShimejiOverlayService::class.java))
                } else if (ShimejiOverlayService.stateFlow.value.activeCount >= maxMascots) {
                    toastBanner.show(getString(R.string.msg_max_slots, maxMascots))
                } else {
                    sendServiceAction(ShimejiOverlayService.ACTION_SPAWN_ONE)
                    toastBanner.show(R.string.msg_cloned)
                }
            }
        }

        val btnRecall = Button(this).apply {
            setText(R.string.btn_recall_all)
            isAllCaps = false
            textSize = 13.5f
            minimumHeight = dp(48)
            setTextColor(Palette.textPrimary)
            background = ThemeUi.createPillDrawable(this@MainActivity, Palette.pillIdle)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (ShimejiOverlayService.isRunning) {
                    sendServiceAction(ShimejiOverlayService.ACTION_RECALL_ALL)
                    toastBanner.show(R.string.msg_recalled)
                } else if (!Settings.canDrawOverlays(this@MainActivity)) {
                    showOverlayDialog()
                } else {
                    startForegroundService(Intent(this@MainActivity, ShimejiOverlayService::class.java))
                }
            }
        }

        quickRow.addView(btnSpawn)
        quickRow.addView(btnRecall)
        box.addView(btnToggle)
        box.addView(quickRow)
        return box
    }

    private fun buildRosterCard(dp: (Int) -> Int): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.createCardBackground(this@MainActivity)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }

        rosterTitle = TextView(this).apply {
            text = getString(R.string.card_roster_title, selectedPackIds.size, maxMascots)
            textSize = 16.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ImageView(this@MainActivity).apply {
                    setImageDrawable(ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_tile_mascot))
                    imageTintList = ColorStateList.valueOf(Palette.accentMint)
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(9) }
                }
            )
            addView(rosterTitle)
        }

        val sub = TextView(this).apply {
            setText(R.string.card_roster_sub)
            textSize = 12.5f
            setTextColor(Palette.textSecondary)
            setPadding(0, dp(4), 0, dp(12))
        }

        rosterContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        card.addView(header)
        card.addView(sub)
        card.addView(rosterContainer)
        return card
    }

    private fun rebuildRosterViews() {
        val dp = { v: Int -> ThemeUi.dp(this, v) }
        rosterTitle.text = getString(R.string.card_roster_title, selectedPackIds.size, maxMascots)
        rosterContainer.removeAllViews()

        val allPacks = ShimejiPackStore.getBuiltInPreviews(this) +
            ShimejiPackStore.getCustomPackSummaries(this)

        allPacks.forEachIndexed { idx, summary ->
            val selected = selectedPackIds.contains(summary.id)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(58)
                setPadding(dp(12), dp(8), dp(10), dp(8))
                background = ThemeUi.createPillDrawable(
                    context = this@MainActivity,
                    fillColor = if (selected) Palette.pillSelected else Palette.pillIdle,
                    strokeColor = if (selected) Palette.accentMint else Palette.cardBorder
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (idx < allPacks.lastIndex) bottomMargin = dp(8) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (selected) {
                        if (selectedPackIds.size <= 1) {
                            toastBanner.show(R.string.msg_need_one_pet)
                            return@setOnClickListener
                        }
                        selectedPackIds.remove(summary.id)
                    } else {
                        if (selectedPackIds.size >= maxMascots) {
                            toastBanner.show(getString(R.string.msg_max_slots, maxMascots))
                            return@setOnClickListener
                        }
                        selectedPackIds.add(summary.id)
                    }
                    saveSelectedRoster()
                    rebuildRosterViews()
                    notifyServiceUpdate()
                }
            }

            row.addView(
                ImageView(this).apply {
                    setImageBitmap(summary.preview)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
                }
            )

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(this@MainActivity).apply {
                        text = summary.displayName
                        textSize = 14f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(Palette.textPrimary)
                    }
                )
                addView(
                    TextView(this@MainActivity).apply {
                        text = if (summary.isBuiltIn) {
                            getString(R.string.badge_builtin)
                        } else {
                            getString(R.string.badge_custom, summary.frameCount)
                        }
                        textSize = 12f
                        setTextColor(if (selected) Palette.accentMint else Palette.textMuted)
                    }
                )
            }
            row.addView(infoCol)

            if (!summary.isBuiltIn) {
                row.addView(
                    ImageButton(this).apply {
                        setImageResource(R.drawable.ic_delete)
                        background = ThemeUi.createPillDrawable(this@MainActivity, Palette.cardSurface, Palette.cardBorder, 99)
                        contentDescription = getString(R.string.btn_delete_pack_desc, summary.displayName)
                        minimumWidth = dp(48)
                        minimumHeight = dp(48)
                        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            ShimejiPackStore.deleteCustomPack(this@MainActivity, summary.id)
                            selectedPackIds.remove(summary.id)
                            if (selectedPackIds.isEmpty()) selectedPackIds.add(ShimejiPackStore.ID_AOI)
                            saveSelectedRoster()
                            rebuildRosterViews()
                            notifyServiceUpdate()
                            toastBanner.show(getString(R.string.msg_pack_deleted, summary.displayName))
                        }
                    }
                )
            }

            row.addView(
                View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (selected) Palette.accentMint else Palette.cardBorder)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(4) }
                }
            )
            rosterContainer.addView(row)
        }
    }

    private fun buildImportCard(dp: (Int) -> Int): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.createCardBackground(this@MainActivity)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }

        card.addView(ThemeUi.createSectionHeader(this, getString(R.string.card_import_title), R.drawable.ic_import))
        card.addView(
            TextView(this).apply {
                setText(R.string.card_import_sub)
                textSize = 12.5f
                setTextColor(Palette.textSecondary)
                setPadding(0, dp(6), 0, dp(12))
            }
        )
        card.addView(
            Button(this).apply {
                setText(R.string.btn_import_pack)
                isAllCaps = false
                textSize = 14f
                minimumHeight = dp(48)
                setTextColor(Palette.textPrimary)
                background = ThemeUi.createPillDrawable(this@MainActivity, Palette.pillIdle)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    importPicker.launch(
                        arrayOf(
                            "application/zip",
                            "application/x-zip-compressed",
                            "application/vnd.shimeji+zip",
                            "application/x-shimeji",
                            "application/octet-stream",
                            "*/*"
                        )
                    )
                }
            }
        )
        return card
    }

    private fun buildTuningCard(dp: (Int) -> Int): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.createCardBackground(this@MainActivity)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }

        card.addView(ThemeUi.createSectionHeader(this, getString(R.string.card_tuning_title), R.drawable.ic_tune))

        card.addView(
            ThemeUi.createSliderBlock(
                context = this,
                titleRes = R.string.slider_max_mascots,
                max = 7,
                initial = (maxMascots - 1).coerceIn(0, 7),
                defaultVal = 2,
                formatValue = { p -> getString(R.string.format_count, p + 1) },
                onCommit = { p ->
                    maxMascots = p + 1
                    prefs.edit { putInt("max_mascots", maxMascots) }
                    trimRosterToMax()
                    rebuildRosterViews()
                    notifyServiceUpdate()
                },
                onReset = { toastBanner.show(R.string.msg_reset_done) }
            )
        )

        val sizeInitial = prefs.getInt("size_dp", 76).coerceIn(48, 128)
        card.addView(
            ThemeUi.createSliderBlock(
                context = this,
                titleRes = R.string.slider_size,
                max = 80,
                initial = (sizeInitial - 48).coerceIn(0, 80),
                defaultVal = 28,
                formatValue = { p -> getString(R.string.format_dp, p + 48) },
                onCommit = { p ->
                    prefs.edit { putInt("size_dp", p + 48) }
                    notifyServiceUpdate()
                },
                onReset = { toastBanner.show(R.string.msg_reset_done) }
            )
        )

        val speedInitial = prefs.getInt("speed", 38).coerceIn(0, 100)
        card.addView(
            ThemeUi.createSliderBlock(
                context = this,
                titleRes = R.string.slider_speed,
                max = 100,
                initial = speedInitial,
                defaultVal = 38,
                formatValue = { p ->
                    val mult = 0.40f + (p / 100f) * 1.60f
                    String.format(Locale.US, getString(R.string.format_speed), mult)
                },
                onCommit = { p ->
                    prefs.edit { putInt("speed", p) }
                    notifyServiceUpdate()
                },
                onReset = { toastBanner.show(R.string.msg_reset_done) }
            )
        )

        val opacityInitial = prefs.getInt("opacity_pct", 96).coerceIn(45, 100)
        card.addView(
            ThemeUi.createSliderBlock(
                context = this,
                titleRes = R.string.slider_opacity,
                max = 55,
                initial = (opacityInitial - 45).coerceIn(0, 55),
                defaultVal = 51,
                formatValue = { p -> getString(R.string.format_pct, p + 45) },
                onCommit = { p ->
                    prefs.edit { putInt("opacity_pct", p + 45) }
                    notifyServiceUpdate()
                },
                onReset = { toastBanner.show(R.string.msg_reset_done) }
            )
        )

        card.addView(createToggle("allow_climb", true, R.string.toggle_climb_title, R.string.toggle_climb_sub))
        card.addView(createToggle("allow_multiply", false, R.string.toggle_multiply_title, R.string.toggle_multiply_sub))
        card.addView(createToggle("allow_interact", true, R.string.toggle_interact_title, R.string.toggle_interact_sub))
        card.addView(createToggle("keyboard_safe_guard", true, R.string.toggle_kbd_title, R.string.toggle_kbd_sub))
        card.addView(createToggle("ghost_mode", false, R.string.toggle_ghost_title, R.string.toggle_ghost_sub))
        card.addView(createToggle("auto_boot", false, R.string.toggle_boot_title, R.string.toggle_boot_sub, notify = false))

        card.addView(
            Button(this).apply {
                setText(R.string.btn_battery)
                isAllCaps = false
                textSize = 14f
                minimumHeight = dp(48)
                setTextColor(Palette.textSecondary)
                background = ThemeUi.createPillDrawable(this@MainActivity, Palette.pillIdle)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
                setOnClickListener { requestIgnoreBattery() }
            }
        )
        return card
    }

    private fun createToggle(
        key: String,
        defaultVal: Boolean,
        titleRes: Int,
        subRes: Int,
        notify: Boolean = true
    ): LinearLayout {
        return ThemeUi.createToggleRow(
            context = this,
            titleRes = titleRes,
            subRes = subRes,
            initialChecked = prefs.getBoolean(key, defaultVal)
        ) { checked ->
            prefs.edit { putBoolean(key, checked) }
            if (notify) notifyServiceUpdate()
        }
    }

    private fun trimRosterToMax() {
        while (selectedPackIds.size > maxMascots && selectedPackIds.size > 1) {
            selectedPackIds.remove(selectedPackIds.last())
        }
        saveSelectedRoster()
    }

    private fun importPackAsync(uri: Uri) {
        toastBanner.show(R.string.msg_importing)
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                ShimejiPackStore.importArchivePack(this@MainActivity, uri)
            }
            if (summary != null) {
                if (selectedPackIds.size < maxMascots) {
                    selectedPackIds.add(summary.id)
                    saveSelectedRoster()
                }
                rebuildRosterViews()
                notifyServiceUpdate()
                toastBanner.show(getString(R.string.msg_import_ok, summary.displayName, summary.frameCount))
            } else {
                toastBanner.show(R.string.msg_import_fail)
            }
        }
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ShimejiOverlayService.stateFlow.collect { state ->
                    refreshStatusUi(state)
                }
            }
        }
    }

    private fun refreshStatusUi(state: ShimejiOverlayService.OverlayState) {
        val active = state.isRunning
        val paused = state.isPaused

        if (active) {
            btnToggle.setText(R.string.btn_stop)
            btnToggle.setTextColor(Palette.textPrimary)
            btnToggle.background = ThemeUi.createPillDrawable(this, Palette.pillIdle, Palette.accentMint, 20)
        } else {
            btnToggle.setText(R.string.btn_launch)
            btnToggle.setTextColor(Palette.accentMintInk)
            btnToggle.background = ThemeUi.createPillDrawable(this, Palette.accentMint, Palette.accentMint, 20)
        }

        statusLabel.text = when {
            active && paused -> getString(R.string.status_hidden)
            active -> getString(R.string.status_live_count, state.activeCount)
            else -> getString(R.string.status_idle)
        }
        statusLabel.setTextColor(if (active) Palette.textPrimary else Palette.textMuted)

        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when {
                    active && paused -> Palette.accentAmber
                    active -> Palette.accentMint
                    else -> Palette.textMuted
                }
            )
        }
        statusBadge.background = ThemeUi.createPillDrawable(this, Palette.pillIdle, Palette.cardBorder, 99, false)
    }

    private fun notifyServiceUpdate() {
        if (ShimejiOverlayService.isRunning) {
            sendServiceAction(ShimejiOverlayService.ACTION_UPDATE_PREFS)
        }
    }

    private fun sendServiceAction(actionName: String) {
        startService(Intent(this, ShimejiOverlayService::class.java).apply { action = actionName })
    }

    private fun showOverlayDialog() {
        ThemeUi.showOverlayPermissionDialog(this) { requestOverlayPermission() }
    }

    private fun requestOverlayPermission() {
        val direct = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri())
        runCatching { startActivity(direct) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                .onFailure { toastBanner.show(R.string.msg_enable_overlay_settings) }
        }
    }

    private fun requestIgnoreBattery() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                .onFailure { toastBanner.show(R.string.msg_battery_open_settings) }
        } else {
            toastBanner.show(R.string.msg_battery_already_exempt)
        }
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
    }
}
