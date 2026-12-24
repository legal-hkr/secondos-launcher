package sh.hnet.watch.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.launcher.cards.CardOrder

class CardOrderTest {
    private val all = listOf("a", "b", "c", "d")

    @Test
    fun aCardMovesOnePlace() {
        assertEquals(listOf("b", "a", "c", "d"), CardOrder.moved(all, "a", 1, all))
        assertEquals(listOf("a", "b", "d", "c"), CardOrder.moved(all, "d", -1, all))
    }

    @Test
    fun atAnEndItStays() {
        assertEquals(all, CardOrder.moved(all, "a", -1, all))
        assertEquals(all, CardOrder.moved(all, "d", 1, all))
        assertEquals(all, CardOrder.moved(all, "x", 1, all))
    }

    @Test
    fun aCardWhoseAppIsAwayIsPassedAndKeepsItsPlace() {
        val shown = listOf("a", "c", "d")
        assertEquals(listOf("c", "b", "a", "d"), CardOrder.moved(all, "a", 1, shown))
        assertEquals(listOf("c", "b", "a", "d"), CardOrder.moved(all, "c", -1, shown))
    }

    @Test
    fun removedAndAdded() {
        assertEquals(listOf("a", "c", "d"), CardOrder.without(all, "b"))
        assertEquals(all, CardOrder.without(all, "x"))
        assertEquals(listOf("a", "b", "c", "d", "x"), CardOrder.with(all, "x"))
        assertEquals(all, CardOrder.with(all, "b"))
    }

    @Test
    fun allChosenAtOnce() {
        assertEquals(listOf("c", "a"), CardOrder.chosen(all, listOf("c", "a"), all))
        assertEquals(listOf("d", "x", "a"), CardOrder.chosen(listOf("a"), listOf("d", "x", "a"), all + "x"))
        assertEquals(emptyList<String>(), CardOrder.chosen(all, emptyList(), all))
        // Each once, and none the watch doesn't have
        assertEquals(listOf("b", "a"), CardOrder.chosen(all, listOf("b", "gone", "a", "b"), all))
    }

    @Test
    fun chosenElsewhereACardWhoseAppIsAwayStaysWhereItWas() {
        val there = listOf("a", "c", "d", "e")
        // As the same change made on the watch
        assertEquals(CardOrder.moved(all, "a", 1, listOf("a", "c", "d")), CardOrder.chosen(all, listOf("c", "a", "d"), there))
        assertEquals(CardOrder.without(all, "a"), CardOrder.chosen(all, listOf("c", "d"), there))
        assertEquals(CardOrder.with(all, "e"), CardOrder.chosen(all, listOf("a", "c", "d", "e"), there))
        // One put between the others
        assertEquals(listOf("a", "b", "e", "c", "d"), CardOrder.chosen(all, listOf("a", "e", "c", "d"), there))
        assertEquals(listOf("b"), CardOrder.chosen(all, emptyList(), there))
    }
}
