package com.shimejifree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MascotPhysicsTest {

    private val defaultBounds = MascotPhysics.Bounds(
        screenW = 1080,
        screenH = 2400,
        sizePx = 200,
        topSafeY = 80f,
        floorY = 2100f
    )

    @Test
    fun fallingMascotLandsOnFloorAndBecomesGrounded() {
        val entity = MascotPhysics.MascotEntity(
            id = 1,
            packId = ShimejiPackStore.ID_AOI,
            x = 400f,
            y = 1900f,
            state = MascotPhysics.State.FALLING
        )
        val config = MascotPhysics.Config()
        val rng = Random(42)

        repeat(60) {
            MascotPhysics.step(entity, defaultBounds, config, currentCount = 1, dtRaw = 0.016f, rng = rng)
        }

        assertEquals(defaultBounds.floorY, entity.y, 0.5f)
        assertTrue(entity.isGrounded())
    }

    @Test
    fun climbingMascotTransitionsToCeilingAtTopSafeY() {
        val entity = MascotPhysics.MascotEntity(
            id = 2,
            packId = ShimejiPackStore.ID_KUMO,
            x = 0f,
            y = 110f,
            state = MascotPhysics.State.CLIMBING_LEFT,
            stateTimer = 5f
        )
        val config = MascotPhysics.Config(allowClimb = true)
        val rng = Random(7)

        repeat(40) {
            MascotPhysics.step(entity, defaultBounds, config, currentCount = 1, dtRaw = 0.016f, rng = rng)
        }

        assertEquals(defaultBounds.topSafeY, entity.y, 0.5f)
        assertEquals(MascotPhysics.State.CEILING_CRAWL, entity.state)
    }

    @Test
    fun keyboardSafeFloorRaisesMascotsAboveIme() {
        val normalFloor = MascotPhysics.computeFloorY(2400, 200, 3f, true, 0)
        val imeFloor = MascotPhysics.computeFloorY(2400, 200, 3f, true, 900)

        assertTrue(imeFloor < normalFloor)
        assertEquals(2400f - 900f - 200f - 24f, imeFloor, 0.5f)
    }

    @Test
    fun ghostModeClampsAlphaToMaxObscuringLimit() {
        val clamped = MascotPhysics.computeGhostAlpha(0.98f, isNotTouchable = true, maxObscuringAlpha = 0.8f)
        val untouched = MascotPhysics.computeGhostAlpha(0.98f, isNotTouchable = false, maxObscuringAlpha = 0.8f)

        assertEquals(0.8f, clamped, 0.001f)
        assertEquals(0.98f, untouched, 0.001f)
    }

    @Test
    fun nearbyGroundedMascotsTriggerInteraction() {
        val a = MascotPhysics.MascotEntity(
            id = 1,
            packId = ShimejiPackStore.ID_AOI,
            x = 300f,
            y = 2100f,
            state = MascotPhysics.State.WALKING
        )
        val b = MascotPhysics.MascotEntity(
            id = 2,
            packId = ShimejiPackStore.ID_MAME,
            x = 360f,
            y = 2100f,
            state = MascotPhysics.State.SITTING
        )
        MascotPhysics.resolveInteractions(listOf(a, b), sizePx = 200, config = MascotPhysics.Config(allowInteract = true))

        assertEquals(MascotPhysics.State.PLAYING, a.state)
        assertEquals(MascotPhysics.State.PLAYING, b.state)
    }

    @Test
    fun parseFrameNumberHandlesNestedShimejiArchivesAndRejectsUnsafePaths() {
        assertEquals(1, ShimejiPackStore.parseFrameNumber("img/shime1.png"))
        assertEquals(7, ShimejiPackStore.parseFrameNumber("MyChar/img/shime07.PNG"))
        assertEquals(24, ShimejiPackStore.parseFrameNumber("pack\\24.png"))
        assertNull(ShimejiPackStore.parseFrameNumber("__MACOSX/img/shime1.png"))
        assertNull(ShimejiPackStore.parseFrameNumber("../evil/shime1.png"))
        assertNull(ShimejiPackStore.parseFrameNumber("img/.shime1.png"))
        assertNull(ShimejiPackStore.parseFrameNumber("img/shime99.png"))
    }
}
