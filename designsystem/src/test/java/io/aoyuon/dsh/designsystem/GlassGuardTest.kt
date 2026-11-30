package io.aoyuon.dsh.designsystem

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the self-reference guard.
 *
 * The device died on this: a glass node composed inside the layer it sampled made hwui build a
 * `RenderNode` that referenced its own `SkiaDisplayList`, and `prepareTreeImpl` /
 * `prepareListAndChildren` recursed 512 frames until the stack was gone (SIGSEGV in RenderThread).
 * The guard has to answer `false` for exactly that layout — and it has to be able to answer `false`
 * at all, which is why the empty-layer case is checked here too: a predicate that is always true
 * would pass the first three tests and still be worthless.
 */
class GlassGuardTest {

    private val layer = Any()
    private val otherLayer = Any()

    @Test
    fun glassOutsideAnyLayerMaySample() {
        assertTrue(glassMaySample(null, layer))
    }

    @Test
    fun glassComposedInsideItsOwnLayerIsRefused() {
        assertFalse(glassMaySample(layer, layer))
    }

    @Test
    fun glassInsideAnotherLayerMayStillSampleTheOneBehindIt() {
        // Nested layers are a chain, not a cycle: the inner layer records content that reads the
        // outer one, and nothing reads itself.
        assertTrue(glassMaySample(otherLayer, layer))
    }

    @Test
    fun withoutALayerThereIsNothingToSample() {
        assertFalse(glassMaySample(null, null))
        assertFalse(glassMaySample(layer, null))
    }
}
