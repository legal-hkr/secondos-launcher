package sh.hnet.watch.launcher

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.launcher.cards.CardRow

class CardRowTest {
    @Test
    fun withoutCardsEveryPageIsTheFace() {
        for (along in -2..2) {
            assertEquals(0, CardRow.place(along, 0))
            assertEquals(0f, CardRow.fromFace(along, 0f, 0), 0f)
        }
    }

    @Test
    fun theRowIsALoop() {
        assertEquals(listOf(1, 2, 0, 1, 2, 0, 1, 2, 0), (-5..3).map { CardRow.place(it, 2) })
        assertEquals(listOf(1, 0, 1, 0, 1), (-1..3).map { CardRow.place(it, 1) })
    }

    @Test
    fun theNearerFaceCounts() {
        for (round in listOf(-3, 0, 3)) {
            assertEquals(0.25f, CardRow.fromFace(round, 0.25f, 2), 0f)
            assertEquals(-0.25f, CardRow.fromFace(round, -0.25f, 2), 0f)
            // The first card, turned back to the face; the last one, turned on to it
            assertEquals(0.75f, CardRow.fromFace(round + 1, -0.25f, 2), 0f)
            assertEquals(-0.75f, CardRow.fromFace(round + 2, 0.25f, 2), 0f)
            assertEquals(1f, CardRow.fromFace(round + 1, 0f, 2), 0f)
            assertEquals(-1f, CardRow.fromFace(round + 2, 0f, 2), 0f)
        }
    }

    @Test
    fun aSingleCardHasTheFaceOnBothSides() {
        assertEquals(0.75f, CardRow.fromFace(1, -0.25f, 1), 0f)
        assertEquals(-0.75f, CardRow.fromFace(1, 0.25f, 1), 0f)
    }

    @Test
    fun theMiddleOneOfThreeCardsIsFarFromTheFace() {
        for (offset in listOf(-0.5f, 0f, 0.5f)) assertTrue(abs(CardRow.fromFace(2, offset, 3)) >= 1f)
    }

    @Test
    fun theIndicatorCountsTheFaceToo() {
        for (round in listOf(-4, 0, 4)) {
            assertEquals(0f, CardRow.inRound(round, 0f, 3), 0f)
            assertEquals(0.25f, CardRow.inRound(round, 0.25f, 3), 0f)
            assertEquals(1.5f, CardRow.inRound(round + 1, 0.5f, 3), 0f)
            assertEquals(3f, CardRow.inRound(round + 3, 0f, 3), 0f)
        }
        // Between the last card and the face: at the nearer one
        assertEquals(3f, CardRow.inRound(3, 0.25f, 3), 0f)
        assertEquals(0f, CardRow.inRound(0, -0.25f, 3), 0f)
    }
}
