package sh.hnet.watch.launcher.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class UnlockGateTest {
    /** A keyguard that records dismissal requests; the test answers them. */
    private class FakeKeyguard(var showing: Boolean) {
        val requests = mutableListOf<Pair<() -> Unit, () -> Unit>>()
        val gate = UnlockGate({ showing }) { ok, notOk -> requests += ok to notOk }
        fun succeed(i: Int = requests.lastIndex) {
            showing = false
            requests[i].first()
        }
        fun cancel(i: Int = requests.lastIndex) = requests[i].second()
    }

    @Test
    fun unlockedRunsAtOnce() {
        val keyguard = FakeKeyguard(showing = false)
        var ran = 0
        keyguard.gate.run { ran++ }
        assertEquals(1, ran)
        assertEquals(0, keyguard.requests.size)
    }

    @Test
    fun lockedRunsAfterDismissal() {
        val keyguard = FakeKeyguard(showing = true)
        var ran = 0
        keyguard.gate.run { ran++ }
        assertEquals(0, ran)
        assertEquals(1, keyguard.requests.size)
        keyguard.succeed()
        assertEquals(1, ran)
    }

    @Test
    fun cancelledRunsNothingButTheCancelHook() {
        val keyguard = FakeKeyguard(showing = true)
        var ran = 0
        var cancelled = 0
        keyguard.gate.run(onCancelled = { cancelled++ }) { ran++ }
        keyguard.cancel()
        assertEquals(0, ran)
        assertEquals(1, cancelled)
        // A late success of the same request changes nothing
        keyguard.succeed()
        assertEquals(0, ran)
    }

    @Test
    fun newerRequestReplacesTheWaitingOne() {
        val keyguard = FakeKeyguard(showing = true)
        val ran = mutableListOf<String>()
        var firstCancelled = 0
        keyguard.gate.run(onCancelled = { firstCancelled++ }) { ran += "first" }
        keyguard.gate.run { ran += "second" }
        assertEquals(1, firstCancelled)
        // SystemUI reports success to every waiting callback
        keyguard.succeed(0)
        keyguard.succeed(1)
        assertEquals(listOf("second"), ran)
    }

    @Test
    fun eachActionRunsOnce() {
        val keyguard = FakeKeyguard(showing = true)
        var ran = 0
        keyguard.gate.run { ran++ }
        keyguard.succeed()
        keyguard.succeed()
        assertEquals(1, ran)
    }
}
