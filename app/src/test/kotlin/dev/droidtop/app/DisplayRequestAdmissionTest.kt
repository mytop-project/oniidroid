package dev.droidtop.app

import org.junit.Assert.*
import org.junit.Test

class DisplayRequestAdmissionTest {
    @Test fun staleLaunchAfterHideCannotConsumeNewRequest() {
        val bridge = Any()
        val pending = DisplayRequestAdmission<Any>()
        val old = pending.begin(9, bridge)
        pending.invalidate(9)
        val current = pending.begin(9, bridge)
        assertNull(pending.consume(9, old.token, bridge))
        assertSame(current, pending[9])
        assertSame(current, pending.consume(9, current.token, bridge))
        assertNull(pending.consume(9, current.token, bridge))
    }

    @Test fun previousSessionOrWrongDisplayCannotConsumeEvenMatchingToken() {
        val bridge = Any()
        val next = Any()
        val pending = DisplayRequestAdmission<Any>()
        val old = pending.begin(9, bridge)
        assertNull(pending.consume(9, old.token, next))
        assertNull(pending.consume(10, old.token, bridge))
        val current = pending.begin(9, next)
        assertNull(pending.consume(9, old.token, next))
        assertNull(pending.consume(9, current.token, bridge))
        assertSame(current, pending.consume(9, current.token, next))
    }

    @Test fun hideThenShowRemainInArrivalOrderAndOldSessionCannotQueue() {
        val bridge = Any()
        val old = Any()
        val commands = SessionDisplayQueue<Any, String>(bridge)
        assertTrue(commands.offer(bridge, "hide"))
        assertFalse(commands.offer(old, "old display"))
        assertTrue(commands.offer(bridge, "show"))
        assertEquals("hide", commands.queue.tryReceive().getOrThrow())
        assertEquals("show", commands.queue.tryReceive().getOrThrow())
        assertTrue(commands.queue.tryReceive().isFailure)
        commands.queue.close()
        assertFalse(commands.offer(bridge, "late"))
    }
}
