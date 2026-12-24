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
}
