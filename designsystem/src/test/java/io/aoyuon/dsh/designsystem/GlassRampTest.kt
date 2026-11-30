package io.aoyuon.dsh.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The scroll hook is the only arithmetic in the glass layer, and it is what decides how thick the
 * bar looks. It runs on a JVM here so a wrong ramp is caught without an emulator.
 */
class GlassRampTest {

    private val tolerance = 1e-6f

    @Test
    fun theEndpointsAreExact() {
        assertEquals(10f, glassRamp(10f, 24f, 0f), tolerance)
        assertEquals(24f, glassRamp(10f, 24f, 1f), tolerance)
    }

    @Test
    fun theMiddleIsTheMiddle() {
        assertEquals(17f, glassRamp(10f, 24f, 0.5f), tolerance)
    }

    @Test
    fun aFractionPastEitherEndIsClampedInsteadOfProducingANegativeRadius() {
        assertEquals(10f, glassRamp(10f, 24f, -3f), tolerance)
        assertEquals(24f, glassRamp(10f, 24f, 7f), tolerance)
    }

    @Test
    fun aNotANumberFractionFallsBackToTheRestState() {
        // A list that has not been laid out yet reports 0/0; that must read as "at the top".
        assertEquals(10f, glassRamp(10f, 24f, Float.NaN), tolerance)
    }

    @Test
    fun aRisingRampNeverGoesBackwards() {
        var previous = glassRamp(0f, 1f, 0f)
        var step = 0
        while (step <= 20) {
            val value = glassRamp(0f, 1f, step / 20f)
            assert(value >= previous) { "ramp went backwards at $step/20" }
            previous = value
            step++
        }
    }
}
