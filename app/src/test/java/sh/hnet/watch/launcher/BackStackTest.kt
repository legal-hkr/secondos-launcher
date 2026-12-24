package sh.hnet.watch.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.launcher.ui.Route
import sh.hnet.watch.launcher.ui.open

class BackStackTest {
    private val one = Route.Notification("one")
    private val two = Route.Notification("two")

    @Test
    fun `a screen opened twice is there once`() {
        val stack = mutableListOf<Route>(Route.Face)
        stack.open(one)
        stack.open(one)
        assertEquals(listOf(Route.Face, one), stack)
    }

    @Test
    fun `one that lies under others comes to the top`() {
        val stack = mutableListOf(Route.Face, one, two)
        stack.open(one)
        assertEquals(listOf(Route.Face, two, one), stack)
    }
}
