package sh.hnet.watch.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.launcher.cards.isSign

class CardIconTest {
    private val none = 0
    private val green = 0xFF3DDC84.toInt()

    @Test fun oneColorOnNothingIsASign() {
        assertTrue(isSign(intArrayOf(none, green, green, none)))
        // Its edges: the same color a hair off, and next to nothing of it
        assertTrue(isSign(intArrayOf(none, 0x803EDD85.toInt(), green, 0x1040FF80)))
    }

    @Test fun anythingElseIsAPicture() {
        // A symbol on a ground of its own, in any two colors
        assertFalse(isSign(intArrayOf(none, green, 0xFFFFFFFF.toInt(), none)))
        assertFalse(isSign(intArrayOf(none, 0xFFFF0000.toInt(), 0xFFFF0040.toInt())))
        // A whole square: tinted it would be nothing but a square
        assertFalse(isSign(intArrayOf(green, green, green)))
        assertFalse(isSign(intArrayOf(none, none)))
    }
}
