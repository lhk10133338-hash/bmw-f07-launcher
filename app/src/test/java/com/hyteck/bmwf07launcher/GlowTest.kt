package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.Glow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v5.15 (2026-12-06) — the glow is a gradient, not an edge.
 *
 * v5.14 gave up the software layer (it was rasterising the whole 2560×720 cluster on the CPU on
 * every frame) and drew the two soft lights as plain shapes instead: the needle's bloom became
 * three red bands with a crisp line along each, and every lit shift-light LED sat in a visible
 * box — both plain to see on the preview of 2026-12-06, and neither acceptable on the car screen.
 *
 * The lights are now blurred once into little pictures ([Glow]) and drawn as textured quads. This
 * test reads those pictures back: a cross-section through one must climb through many alpha levels
 * (a blur) rather than jump from nothing to full (a shape), and it must reach nothing at the
 * picture's own border (or the border would be a line of its own).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class GlowTest {

    /** A column through the middle of one needle layer: a soft ramp with nothing at either end. */
    @Test
    fun theSabreLayerHasASoftCrossSection() {
        val layer = Glow.sabre(52f, 18f)
        val bitmap = layer.bitmap
        val x = (layer.padX + 40f).toInt()
        val alphas = IntArray(bitmap.height) { (bitmap.getPixel(x, it) ushr 24) and 0xFF }

        assertEquals("the picture's own top edge must be empty", 0, alphas.first())
        assertEquals("the picture's own bottom edge must be empty", 0, alphas.last())
        val middle = alphas.max()
        assertTrue("the blade's light must reach the middle of the picture ($middle)", middle > 200)
        val steps = alphas.count { it in 8..(middle - 8) }
        assertTrue(
            "the cross-section must be a blur, not an edge: only $steps levels between the dark " +
                "and the light",
            steps >= 10
        )
    }

    /** A row across one shift light: the same soft ramp outwards, ending at nothing. */
    @Test
    fun theShiftLightGlowHasASoftEdge() {
        val led = Glow.led(23.83f, 14f)
        val bitmap = led.bitmap
        val y = bitmap.height / 2
        val alphas = IntArray(bitmap.width) { (bitmap.getPixel(it, y) ushr 24) and 0xFF }

        assertEquals("the picture's own left edge must be empty", 0, alphas.first())
        assertEquals("the picture's own right edge must be empty", 0, alphas.last())
        // `0xAA` over `0x3F` — the two alphas v5.4 drew — composite to about 190 of 255.
        assertTrue("the sliver's own light must be strong (${alphas.max()})", alphas.max() > 180)
        val steps = alphas.count { it in 8..(alphas.max() - 8) }
        assertTrue(
            "the halo must fade out, not stop at a box edge: only $steps levels",
            steps >= 10
        )
    }

    /** The pictures are made once and kept, whatever the frame count. */
    @Test
    fun theGlowPicturesAreMadeOnce() {
        val first = Glow.sabre(52f, 18f)
        val again = Glow.sabre(52f, 18f)
        assertTrue("the sabre layer must be cached", first === again)
    }
}
