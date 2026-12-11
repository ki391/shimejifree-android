package com.shimejifree.app

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure Kotlin Shimeji multi-mascot physics and behavior state machine.
 */
object MascotPhysics {

    enum class State {
        FALLING,
        WALKING,
        RUNNING,
        SITTING,
        SLEEPING,
        CLIMBING_LEFT,
        CLIMBING_RIGHT,
        CEILING_CRAWL,
        DRAGGED,
        FLUNG,
        PLAYING,
        SPLITTING
    }

    data class Bounds(
        val screenW: Int,
        val screenH: Int,
        val sizePx: Int,
        val topSafeY: Float,
        val floorY: Float
    ) {
        val maxX: Float get() = (screenW - sizePx).coerceAtLeast(0).toFloat()
    }

    data class Config(
        val speedMultiplier: Float = 1.0f,
        val allowClimb: Boolean = true,
        val allowMultiply: Boolean = false,
        val allowInteract: Boolean = true,
        val maxMascots: Int = 3
    )

    data class MascotEntity(
        val id: Int,
        var packId: String,
        var x: Float,
        var y: Float,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var facingRight: Boolean = true,
        var state: State = State.FALLING,
        var stateTimer: Float = 2.0f,
        var animClock: Float = 0f,
        var dangleAngle: Float = 0f,
        var squashX: Float = 1f,
        var squashY: Float = 1f,
        var interactCooldown: Float = 0f,
        var multiplyCooldown: Float = 10f,
        var spawnCloneRequested: Boolean = false
    ) {
        fun isGrounded(): Boolean = state == State.WALKING ||
            state == State.RUNNING ||
            state == State.SITTING ||
            state == State.SLEEPING ||
            state == State.PLAYING ||
            state == State.SPLITTING
    }

    private const val GRAVITY = 1700f
    private const val MAX_FALL_SPEED = 1500f
    private const val WALK_SPEED = 115f
    private const val RUN_SPEED = 240f
    private const val CLIMB_SPEED = 95f
    private const val CEILING_SPEED = 90f

    fun damp(current: Float, target: Float, lambda: Float, dt: Float): Float {
        if (dt <= 0f) return current
        return current + (target - current) * (1f - exp(-lambda * dt))
    }

    fun decay(value: Float, lambda: Float, dt: Float): Float {
        if (dt <= 0f) return value
        return value * exp(-lambda * dt)
    }

    fun computeFloorY(
        screenHeight: Int,
        sizePx: Int,
        density: Float,
        keyboardSafeGuard: Boolean,
        imeHeightPx: Int
    ): Float {
        val navMargin = (34f * density).toInt()
        val normalFloor = (screenHeight - sizePx - navMargin).coerceAtLeast(100).toFloat()
        if (!keyboardSafeGuard || imeHeightPx <= 0) return normalFloor
        val padPx = (8f * density).toInt()
        val aboveIme = (screenHeight - imeHeightPx - sizePx - padPx).coerceAtLeast(64).toFloat()
        return minOf(normalFloor, aboveIme)
    }

    fun computeGhostAlpha(
        requestedAlpha: Float,
        isNotTouchable: Boolean,
        maxObscuringAlpha: Float
    ): Float {
        return if (isNotTouchable) minOf(requestedAlpha, maxObscuringAlpha) else requestedAlpha
    }

    fun step(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        currentCount: Int,
        dtRaw: Float,
        rng: Random = Random.Default
    ) {
        val dt = dtRaw.coerceIn(0f, 0.06f)
        if (dt <= 0f) return

        entity.squashX = damp(entity.squashX, 1f, 12f, dt)
        entity.squashY = damp(entity.squashY, 1f, 12f, dt)

        if (entity.state == State.DRAGGED) {
            entity.animClock += dt
            return
        }

        entity.dangleAngle = decay(entity.dangleAngle, 10f, dt)
        entity.animClock += dt * (0.75f + config.speedMultiplier * 0.35f)
        if (entity.interactCooldown > 0f) {
            entity.interactCooldown = (entity.interactCooldown - dt).coerceAtLeast(0f)
        }
        if (entity.multiplyCooldown > 0f) {
            entity.multiplyCooldown = (entity.multiplyCooldown - dt).coerceAtLeast(0f)
        }

        when (entity.state) {
            State.FALLING, State.FLUNG -> stepAirborne(entity, bounds, config, dt, rng)
            State.WALKING -> stepFloorMove(entity, bounds, config, WALK_SPEED, dt, rng)
            State.RUNNING -> stepFloorMove(entity, bounds, config, RUN_SPEED, dt, rng)
            State.SITTING, State.SLEEPING, State.PLAYING -> stepFloorRest(entity, bounds, config, currentCount, dt, rng)
            State.SPLITTING -> stepSplitting(entity, bounds, config, currentCount, dt, rng)
            State.CLIMBING_LEFT -> stepClimb(entity, bounds, config, isLeft = true, dt = dt, rng = rng)
            State.CLIMBING_RIGHT -> stepClimb(entity, bounds, config, isLeft = false, dt = dt, rng = rng)
            State.CEILING_CRAWL -> stepCeiling(entity, bounds, config, dt, rng)
            State.DRAGGED -> Unit
        }
    }

    private fun stepAirborne(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        dt: Float,
        rng: Random
    ) {
        entity.vy = (entity.vy + GRAVITY * dt).coerceAtMost(MAX_FALL_SPEED)
        entity.vx = decay(entity.vx, if (entity.state == State.FLUNG) 1.4f else 2.2f, dt)

        entity.x += entity.vx * dt
        entity.y += entity.vy * dt

        if (entity.x <= 0f) {
            entity.x = 0f
            if (config.allowClimb && entity.state == State.FLUNG && abs(entity.vx) > 220f && rng.nextFloat() < 0.45f) {
                entity.state = State.CLIMBING_LEFT
                entity.vx = 0f
                entity.vy = 0f
                entity.facingRight = false
                entity.stateTimer = rng.nextFloat() * 3f + 2f
                return
            }
            entity.vx = abs(entity.vx) * 0.55f
            entity.facingRight = true
        } else if (entity.x >= bounds.maxX) {
            entity.x = bounds.maxX
            if (config.allowClimb && entity.state == State.FLUNG && abs(entity.vx) > 220f && rng.nextFloat() < 0.45f) {
                entity.state = State.CLIMBING_RIGHT
                entity.vx = 0f
                entity.vy = 0f
                entity.facingRight = true
                entity.stateTimer = rng.nextFloat() * 3f + 2f
                return
            }
            entity.vx = -abs(entity.vx) * 0.55f
            entity.facingRight = false
        }

        if (entity.y < bounds.topSafeY) {
            entity.y = bounds.topSafeY
            if (config.allowClimb && entity.vy < -280f && rng.nextFloat() < 0.5f) {
                entity.state = State.CEILING_CRAWL
                entity.vy = 0f
                entity.stateTimer = rng.nextFloat() * 3f + 2.5f
                return
            }
            entity.vy = abs(entity.vy) * 0.35f
        }

        if (entity.y >= bounds.floorY) {
            val impact = entity.vy
            entity.y = bounds.floorY
            entity.vy = 0f
            entity.vx = 0f
            if (impact > 420f) {
                entity.squashX = 1.22f
                entity.squashY = 0.80f
            }
            chooseNextFloorState(entity, config, currentCount = config.maxMascots, rng = rng)
        }
    }

    private fun stepFloorMove(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        baseSpeed: Float,
        dt: Float,
        rng: Random
    ) {
        if (entity.y < bounds.floorY - 4f) {
            entity.state = State.FALLING
            return
        }
        entity.y = bounds.floorY

        val dir = if (entity.facingRight) 1f else -1f
        entity.x += dir * baseSpeed * config.speedMultiplier * dt
        entity.stateTimer -= dt

        if (entity.x <= 0f) {
            entity.x = 0f
            if (config.allowClimb && rng.nextFloat() < 0.55f) {
                entity.state = State.CLIMBING_LEFT
                entity.facingRight = false
                entity.stateTimer = rng.nextFloat() * 3.5f + 2.0f
                return
            }
            entity.facingRight = true
        } else if (entity.x >= bounds.maxX) {
            entity.x = bounds.maxX
            if (config.allowClimb && rng.nextFloat() < 0.55f) {
                entity.state = State.CLIMBING_RIGHT
                entity.facingRight = true
                entity.stateTimer = rng.nextFloat() * 3.5f + 2.0f
                return
            }
            entity.facingRight = false
        }

        if (entity.stateTimer <= 0f) {
            chooseNextFloorState(entity, config, currentCount = config.maxMascots, rng = rng)
        }
    }

    private fun stepFloorRest(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        currentCount: Int,
        dt: Float,
        rng: Random
    ) {
        if (entity.y < bounds.floorY - 4f) {
            entity.state = State.FALLING
            return
        }
        entity.y = bounds.floorY
        entity.stateTimer -= dt

        if (entity.state == State.PLAYING) {
            val bounce = abs(sin(entity.animClock * 9.0)).toFloat()
            entity.squashY = 0.92f + bounce * 0.14f
            entity.squashX = 1f / entity.squashY
        }

        if (entity.stateTimer <= 0f) {
            chooseNextFloorState(entity, config, currentCount, rng)
        }
    }

    private fun stepSplitting(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        currentCount: Int,
        dt: Float,
        rng: Random
    ) {
        entity.y = bounds.floorY
        entity.stateTimer -= dt
        entity.squashX = 1.15f
        entity.squashY = 0.87f
        if (entity.stateTimer <= 0f) {
            if (config.allowMultiply && currentCount < config.maxMascots) {
                entity.spawnCloneRequested = true
            }
            entity.multiplyCooldown = 20f + rng.nextFloat() * 14f
            entity.state = State.PLAYING
            entity.stateTimer = 1.4f
        }
    }

    private fun stepClimb(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        isLeft: Boolean,
        dt: Float,
        rng: Random
    ) {
        if (!config.allowClimb) {
            entity.state = State.FALLING
            return
        }
        entity.x = if (isLeft) 0f else bounds.maxX
        entity.facingRight = !isLeft
        entity.y -= CLIMB_SPEED * config.speedMultiplier * dt
        entity.stateTimer -= dt

        if (entity.y <= bounds.topSafeY) {
            entity.y = bounds.topSafeY
            entity.state = State.CEILING_CRAWL
            entity.facingRight = isLeft
            entity.stateTimer = rng.nextFloat() * 4.0f + 2.0f
            return
        }

        if (entity.stateTimer <= 0f) {
            if (rng.nextFloat() < 0.35f) {
                entity.state = State.FALLING
                entity.vx = if (isLeft) 160f else -160f
                entity.vy = -120f
                entity.facingRight = isLeft
            } else {
                entity.stateTimer = rng.nextFloat() * 2.5f + 1.5f
            }
        }
    }

    private fun stepCeiling(
        entity: MascotEntity,
        bounds: Bounds,
        config: Config,
        dt: Float,
        rng: Random
    ) {
        if (!config.allowClimb) {
            entity.state = State.FALLING
            return
        }
        entity.y = bounds.topSafeY
        val dir = if (entity.facingRight) 1f else -1f
        entity.x += dir * CEILING_SPEED * config.speedMultiplier * dt
        entity.stateTimer -= dt

        if (entity.x <= 0f) {
            entity.x = 0f
            entity.facingRight = true
        } else if (entity.x >= bounds.maxX) {
            entity.x = bounds.maxX
            entity.facingRight = false
        }

        if (entity.stateTimer <= 0f) {
            entity.state = State.FALLING
            entity.vx = dir * 60f
            entity.vy = 20f
        }
    }

    private fun chooseNextFloorState(
        entity: MascotEntity,
        config: Config,
        currentCount: Int,
        rng: Random
    ) {
        if (config.allowMultiply && currentCount < config.maxMascots && entity.multiplyCooldown <= 0f && rng.nextFloat() < 0.16f) {
            entity.state = State.SPLITTING
            entity.stateTimer = 1.1f
            return
        }

        val roll = rng.nextFloat()
        when {
            roll < 0.42f -> {
                entity.state = State.WALKING
                if (rng.nextFloat() < 0.35f) entity.facingRight = !entity.facingRight
                entity.stateTimer = rng.nextFloat() * 4.0f + 2.2f
            }
            roll < 0.58f -> {
                entity.state = State.RUNNING
                if (rng.nextFloat() < 0.35f) entity.facingRight = !entity.facingRight
                entity.stateTimer = rng.nextFloat() * 2.4f + 1.2f
            }
            roll < 0.80f -> {
                entity.state = State.SITTING
                entity.stateTimer = rng.nextFloat() * 3.2f + 1.8f
            }
            roll < 0.92f -> {
                entity.state = State.SLEEPING
                entity.stateTimer = rng.nextFloat() * 4.5f + 2.5f
            }
            else -> {
                entity.state = State.PLAYING
                entity.stateTimer = 1.6f
            }
        }
    }

    fun resolveInteractions(
        entities: List<MascotEntity>,
        sizePx: Int,
        config: Config
    ) {
        if (!config.allowInteract || entities.size < 2) return
        val threshold = sizePx * 0.72f
        for (i in 0 until entities.size) {
            val a = entities[i]
            if (!a.isGrounded() || a.interactCooldown > 0f || a.state == State.SLEEPING) continue
            for (j in i + 1 until entities.size) {
                val b = entities[j]
                if (!b.isGrounded() || b.interactCooldown > 0f || b.state == State.SLEEPING) continue
                if (abs(a.x - b.x) < threshold && abs(a.y - b.y) < sizePx * 0.4f) {
                    a.state = State.PLAYING
                    b.state = State.PLAYING
                    a.stateTimer = 1.4f
                    b.stateTimer = 1.4f
                    a.interactCooldown = 9f
                    b.interactCooldown = 9f
                    a.facingRight = a.x < b.x
                    b.facingRight = b.x < a.x
                }
            }
        }
    }

    /**
     * Maps current state + animation clock to standard Shimeji-ee sprite frame numbers (1..46).
     */
    fun resolveFrameIndex(entity: MascotEntity): Int {
        val tick = (entity.animClock * 6f).toInt()
        return when (entity.state) {
            State.FALLING, State.FLUNG -> 4
            State.DRAGGED -> when {
                entity.dangleAngle > 18f -> 7
                entity.dangleAngle < -18f -> 8
                else -> if (tick % 2 == 0) 5 else 6
            }
            State.WALKING -> when (tick % 4) {
                0 -> 1
                1 -> 2
                2 -> 1
                else -> 3
            }
            State.RUNNING -> when (tick % 3) {
                0 -> 20
                1 -> 21
                else -> 22
            }
            State.SITTING -> if ((tick / 6) % 2 == 0) 11 else 15
            State.SLEEPING -> 34
            State.PLAYING -> if (tick % 2 == 0) 30 else 31
            State.SPLITTING -> 18
            State.CLIMBING_LEFT, State.CLIMBING_RIGHT -> when (tick % 3) {
                0 -> 12
                1 -> 13
                else -> 14
            }
            State.CEILING_CRAWL -> when (tick % 3) {
                0 -> 23
                1 -> 24
                else -> 25
            }
        }
    }
}
