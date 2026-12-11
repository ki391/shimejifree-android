package com.shimejifree.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.random.Random

class ShimejiOverlayService : Service() {

    data class OverlayState(
        val isRunning: Boolean = false,
        val isPaused: Boolean = false,
        val activeCount: Int = 0
    )

    private data class MascotNode(
        val entity: MascotPhysics.MascotEntity,
        val view: MascotView,
        val params: WindowManager.LayoutParams,
        var pack: ShimejiPackStore.SpritePack,
        var lastX: Int = Int.MIN_VALUE,
        var lastY: Int = Int.MIN_VALUE,
        var lastSize: Int = -1,
        var lastFlags: Int = 0,
        var lastAlpha: Float = -1f
    )

    companion object {
        const val PREFS_NAME = "shimejifree_prefs"
        const val ACTION_UPDATE_PREFS = "com.shimejifree.app.UPDATE_PREFS"
        const val ACTION_SPAWN_ONE = "com.shimejifree.app.SPAWN_ONE"
        const val ACTION_RECALL_ALL = "com.shimejifree.app.RECALL_ALL"
        const val ACTION_TOGGLE_PAUSE = "com.shimejifree.app.TOGGLE_PAUSE"
        const val ACTION_STOP_SERVICE = "com.shimejifree.app.STOP_SERVICE"

        private const val CHANNEL_ID = "shimejifree_overlay_channel"
        private const val NOTIF_ID = 301

        private val _stateFlow = MutableStateFlow(OverlayState())
        val stateFlow: StateFlow<OverlayState> = _stateFlow.asStateFlow()

        val isRunning: Boolean get() = _stateFlow.value.isRunning
    }

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loopJob: Job? = null

    private val nodes = mutableListOf<MascotNode>()
    private var nextId = 1

    private var isScreenOn = true
    private var isPaused = false

    private var selectedPackIds = listOf(ShimejiPackStore.ID_AOI)
    private var maxMascots = 3
    private var sizePx = 200
    private var opacityAlpha = 0.96f
    private var ghostMode = false
    private var keyboardSafeGuard = true
    private var physicsConfig = MascotPhysics.Config()

    private var cachedImeHeightPx = 0
    private var imeCheckCounter = 0
    private var lastNotifState: Pair<Boolean, Int>? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    loopJob?.cancel()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    if (!isPaused) startPhysicsLoop()
                }
            }
        }
    }

    private val configCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            val bounds = currentBounds()
            nodes.forEach { node ->
                node.entity.x = node.entity.x.coerceIn(0f, bounds.maxX)
                node.entity.y = node.entity.y.coerceIn(bounds.topSafeY, bounds.floorY)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        registerComponentCallbacks(configCallbacks)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                isPaused = !isPaused
                applyPauseVisibility()
                publishState()
                return START_STICKY
            }
            ACTION_SPAWN_ONE -> {
                loadPrefs()
                if (nodes.size < maxMascots) {
                    val packId = selectedPackIds[nodes.size % selectedPackIds.size]
                    spawnMascot(packId)
                    publishState()
                }
                return START_STICKY
            }
            ACTION_RECALL_ALL -> {
                recallAllToCenter()
                return START_STICKY
            }
            ACTION_UPDATE_PREFS -> {
                loadPrefs()
                syncRosterAndParams()
                publishState()
                return START_STICKY
            }
        }

        loadPrefs()
        startForegroundCompat()

        if (nodes.isEmpty()) {
            selectedPackIds.take(maxMascots).forEachIndexed { index, packId ->
                spawnMascot(packId, indexOffset = index)
            }
        } else {
            syncRosterAndParams()
        }

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit {
            putBoolean("was_running", true)
        }

        publishState()
        startPhysicsLoop()
        return START_STICKY
    }

    override fun onDestroy() {
        loopJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(systemReceiver) }
        runCatching { unregisterComponentCallbacks(configCallbacks) }

        nodes.forEach { node ->
            runCatching { windowManager.removeViewImmediate(node.view) }
        }
        nodes.clear()

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit {
            putBoolean("was_running", false)
        }
        _stateFlow.value = OverlayState(isRunning = false, isPaused = false, activeCount = 0)
        ShimejiQuickTileService.requestSync(this)
        super.onDestroy()
    }

    private fun loadPrefs() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        maxMascots = prefs.getInt("max_mascots", 3).coerceIn(1, 8)
        val sizeDp = prefs.getInt("size_dp", 76).coerceIn(48, 128)
        sizePx = (sizeDp * resources.displayMetrics.density).toInt().coerceAtLeast(64)

        val speedProgress = prefs.getInt("speed", 38).coerceIn(0, 100)
        val speedMult = 0.40f + (speedProgress / 100f) * 1.60f

        opacityAlpha = prefs.getInt("opacity_pct", 96).coerceIn(45, 100) / 100f
        ghostMode = prefs.getBoolean("ghost_mode", false)
        keyboardSafeGuard = prefs.getBoolean("keyboard_safe_guard", true)

        physicsConfig = MascotPhysics.Config(
            speedMultiplier = speedMult,
            allowClimb = prefs.getBoolean("allow_climb", true),
            allowMultiply = prefs.getBoolean("allow_multiply", false),
            allowInteract = prefs.getBoolean("allow_interact", true),
            maxMascots = maxMascots
        )

        val rawRoster = prefs.getString("selected_packs", ShimejiPackStore.ID_AOI) ?: ShimejiPackStore.ID_AOI
        val parsed = rawRoster.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        selectedPackIds = parsed.ifEmpty { listOf(ShimejiPackStore.ID_AOI) }
    }

    private fun syncRosterAndParams() {
        while (nodes.size > maxMascots) {
            val removed = nodes.removeAt(nodes.lastIndex)
            runCatching { windowManager.removeViewImmediate(removed.view) }
        }

        val desiredInitial = selectedPackIds.take(maxMascots)
        while (nodes.size < desiredInitial.size) {
            spawnMascot(desiredInitial[nodes.size], indexOffset = nodes.size)
        }

        nodes.forEachIndexed { idx, node ->
            val targetPackId = desiredInitial[idx % desiredInitial.size]
            if (node.entity.packId != targetPackId) {
                node.entity.packId = targetPackId
                node.pack = ShimejiPackStore.getOrLoadPack(this, targetPackId)
            }
        }
        applyWindowParamsToAll()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun spawnMascot(packId: String, indexOffset: Int = 0, spawnX: Float? = null, spawnY: Float? = null) {
        val bounds = currentBounds()
        val pack = ShimejiPackStore.getOrLoadPack(this, packId)

        val startX = (spawnX ?: ((bounds.maxX * (0.2f + 0.18f * (indexOffset % 4))) + Random.nextInt(-24, 25)))
            .coerceIn(0f, bounds.maxX)
        val startY = (spawnY ?: (bounds.topSafeY + 32f + (indexOffset * 18f)))
            .coerceIn(bounds.topSafeY, bounds.floorY)

        val entity = MascotPhysics.MascotEntity(
            id = nextId++,
            packId = packId,
            x = startX,
            y = startY,
            facingRight = Random.nextBoolean(),
            state = MascotPhysics.State.FALLING,
            multiplyCooldown = 14f + Random.nextFloat() * 12f
        )

        val view = MascotView(this).apply {
            currentBitmap = pack.getFrame(4)
            visibility = if (isPaused) View.GONE else View.VISIBLE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            computeWindowFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = entity.x.toInt()
            y = entity.y.toInt()
            alpha = computeEffectiveAlpha()
        }

        val node = MascotNode(entity = entity, view = view, params = params, pack = pack)
        attachDragAndTapHandler(node)

        runCatching {
            windowManager.addView(view, params)
            nodes.add(node)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapHandler(node: MascotNode) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var lastMoveTime = 0L
        var velX = 0f
        var velY = 0f
        var dragging = false
        var lastTapTime = 0L

        node.view.setOnTouchListener { _, event ->
            if (ghostMode) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    startX = node.entity.x
                    startY = node.entity.y
                    lastMoveTime = SystemClock.uptimeMillis()
                    velX = 0f
                    velY = 0f
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        node.entity.state = MascotPhysics.State.DRAGGED
                        node.entity.vx = 0f
                        node.entity.vy = 0f
                        vibrateLight()
                    }
                    if (dragging) {
                        val now = SystemClock.uptimeMillis()
                        val dtSec = ((now - lastMoveTime).coerceAtLeast(1L)) / 1000f
                        val stepDx = event.rawX - lastRawX
                        val stepDy = event.rawY - lastRawY
                        velX = velX * 0.55f + (stepDx / dtSec) * 0.45f
                        velY = velY * 0.55f + (stepDy / dtSec) * 0.45f
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        lastMoveTime = now

                        val bounds = currentBounds()
                        node.entity.x = (startX + dx).coerceIn(0f, bounds.maxX)
                        node.entity.y = (startY + dy).coerceIn(bounds.topSafeY, bounds.floorY)
                        node.entity.dangleAngle = (velX / 24f).coerceIn(-36f, 36f)
                        if (abs(stepDx) > 2f) {
                            node.entity.facingRight = stepDx > 0f
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        node.entity.vx = velX.coerceIn(-1200f, 1200f)
                        node.entity.vy = velY.coerceIn(-1200f, 1200f)
                        node.entity.state = if (abs(node.entity.vx) > 220f || abs(node.entity.vy) > 220f) {
                            MascotPhysics.State.FLUNG
                        } else {
                            MascotPhysics.State.FALLING
                        }
                        dragging = false
                    } else {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTapTime < 340L) {
                            // Double-tap happy jump!
                            node.entity.state = MascotPhysics.State.PLAYING
                            node.entity.stateTimer = 1.6f
                            node.entity.squashX = 1.24f
                            node.entity.squashY = 0.78f
                            vibrateLight()
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startPhysicsLoop() {
        loopJob?.cancel()
        loopJob = serviceScope.launch {
            var lastTime = SystemClock.uptimeMillis()
            while (isActive && isScreenOn && !isPaused) {
                val now = SystemClock.uptimeMillis()
                val dt = ((now - lastTime).coerceIn(8L, 50L)) / 1000f
                lastTime = now

                if (imeCheckCounter++ % 15 == 0) {
                    cachedImeHeightPx = queryImeHeightPx()
                }
                val bounds = currentBounds()

                val clonesToSpawn = mutableListOf<MascotPhysics.MascotEntity>()
                for (node in nodes) {
                    MascotPhysics.step(node.entity, bounds, physicsConfig, nodes.size, dt)
                    if (node.entity.spawnCloneRequested) {
                        node.entity.spawnCloneRequested = false
                        clonesToSpawn.add(node.entity)
                    }
                }

                MascotPhysics.resolveInteractions(nodes.map { it.entity }, sizePx, physicsConfig)

                for (parent in clonesToSpawn) {
                    if (nodes.size < maxMascots) {
                        spawnMascot(
                            packId = parent.packId,
                            spawnX = (parent.x + 28f).coerceIn(0f, bounds.maxX),
                            spawnY = (parent.y - 24f).coerceAtLeast(bounds.topSafeY)
                        )
                        publishState()
                    }
                }

                val targetFlags = computeWindowFlags()
                val targetAlpha = computeEffectiveAlpha()

                for (node in nodes) {
                    val frameIdx = MascotPhysics.resolveFrameIndex(node.entity)
                    node.view.currentBitmap = node.pack.getFrame(frameIdx)
                    node.view.facingRight = node.entity.facingRight
                    node.view.dangleAngle = node.entity.dangleAngle
                    node.view.squashX = node.entity.squashX
                    node.view.squashY = node.entity.squashY
                    node.view.invalidate()

                    val nx = node.entity.x.toInt()
                    val ny = node.entity.y.toInt()
                    if (nx != node.lastX || ny != node.lastY || sizePx != node.lastSize ||
                        targetFlags != node.lastFlags || targetAlpha != node.lastAlpha
                    ) {
                        node.params.x = nx
                        node.params.y = ny
                        node.params.width = sizePx
                        node.params.height = sizePx
                        node.params.flags = targetFlags
                        node.params.alpha = targetAlpha
                        node.lastX = nx
                        node.lastY = ny
                        node.lastSize = sizePx
                        node.lastFlags = targetFlags
                        node.lastAlpha = targetAlpha
                        runCatching { windowManager.updateViewLayout(node.view, node.params) }
                    }
                }
                delay(16L)
            }
        }
    }

    private fun applyPauseVisibility() {
        val vis = if (isPaused) View.GONE else View.VISIBLE
        nodes.forEach { it.view.visibility = vis }
        if (isPaused) {
            loopJob?.cancel()
        } else if (isScreenOn) {
            startPhysicsLoop()
        }
    }

    private fun applyWindowParamsToAll() {
        val flags = computeWindowFlags()
        val alpha = computeEffectiveAlpha()
        nodes.forEach { node ->
            node.params.width = sizePx
            node.params.height = sizePx
            node.params.flags = flags
            node.params.alpha = alpha
            node.lastSize = sizePx
            node.lastFlags = flags
            node.lastAlpha = alpha
            runCatching { windowManager.updateViewLayout(node.view, node.params) }
        }
    }

    private fun recallAllToCenter() {
        val bounds = currentBounds()
        val centerX = bounds.maxX * 0.5f
        nodes.forEachIndexed { idx, node ->
            node.entity.x = (centerX + (idx - nodes.size / 2) * 32f).coerceIn(0f, bounds.maxX)
            node.entity.y = bounds.topSafeY + 60f
            node.entity.vx = 0f
            node.entity.vy = 0f
            node.entity.state = MascotPhysics.State.FALLING
        }
    }

    private fun computeWindowFlags(): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (ghostMode) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun computeEffectiveAlpha(): Float {
        val maxObscuring = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(INPUT_SERVICE) as? InputManager
            im?.maximumObscuringOpacityForTouch ?: 0.8f
        } else {
            0.8f
        }
        return MascotPhysics.computeGhostAlpha(opacityAlpha, ghostMode, maxObscuring)
    }

    private fun currentBounds(): MascotPhysics.Bounds {
        val density = resources.displayMetrics.density
        val (w, h, topInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            )
            Triple(metrics.bounds.width(), metrics.bounds.height(), insets.top)
        } else {
            Triple(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels, (28f * density).toInt())
        }
        val floorY = MascotPhysics.computeFloorY(h, sizePx, density, keyboardSafeGuard, cachedImeHeightPx)
        return MascotPhysics.Bounds(
            screenW = w,
            screenH = h,
            sizePx = sizePx,
            topSafeY = topInset.toFloat(),
            floorY = floorY
        )
    }

    private fun queryImeHeightPx(): Int {
        if (!keyboardSafeGuard) return 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeInsets = windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime())
            return imeInsets.bottom
        }
        return 0
    }

    private fun vibrateLight() {
        val effect = VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator?.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            v?.vibrate(effect)
        }
    }

    private fun publishState() {
        _stateFlow.value = OverlayState(
            isRunning = true,
            isPaused = isPaused,
            activeCount = nodes.size
        )
        val sig = isPaused to nodes.size
        if (sig != lastNotifState) {
            lastNotifState = sig
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        }
        ShimejiQuickTileService.requestSync(this)
    }

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pausePending = PendingIntent.getService(
            this,
            1,
            Intent(this, ShimejiOverlayService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val spawnPending = PendingIntent.getService(
            this,
            2,
            Intent(this, ShimejiOverlayService::class.java).apply { action = ACTION_SPAWN_ONE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPending = PendingIntent.getService(
            this,
            3,
            Intent(this, ShimejiOverlayService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (isPaused) {
            getString(R.string.notif_title_paused)
        } else {
            getString(R.string.notif_title_active, nodes.size)
        }
        val body = if (isPaused) {
            getString(R.string.notif_body_paused)
        } else {
            getString(R.string.notif_body_active)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_mascot)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                0,
                getString(if (isPaused) R.string.notif_action_resume else R.string.notif_action_pause),
                pausePending
            )
            .addAction(0, getString(R.string.notif_action_spawn), spawnPending)
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }
}
