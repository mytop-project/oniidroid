package dev.droidtop.app

import dev.droidtop.input.EvdevKeys
import dev.droidtop.input.FocusNavTrackpadSink
import dev.droidtop.input.GestureRunner
import dev.droidtop.input.NavKey
import dev.droidtop.input.PointerGestureQueue
import dev.droidtop.input.PointerOp
import dev.droidtop.input.PointerTrackpadSink
import dev.droidtop.input.RoutedTrackpadOutput
import dev.droidtop.input.TrackpadRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandheldTrackpadRoutingTest {
    @Test
    fun `foreground change finishes the handheld drag before the next gesture navigates focus`() {
        val accessibility = mutableListOf<PointerOp>()
        val fallback = mutableListOf<PointerOp>()
        val focusKeys = mutableListOf<NavKey>()
        var shellOnTarget = false
        var accessibilityReachable = true

        fun record(ops: MutableList<PointerOp>) = GestureRunner { op, completed ->
            ops += op
            completed(true)
        }

        val runner = RoutedPointerRunner(record(accessibility), record(fallback)) { accessibilityReachable }
        val queue = PointerGestureQueue(runner) { _, _ -> }
        val pointer = PointerTrackpadSink(queue, screenPx = { 1_000 to 500 })
        val focus = FocusNavTrackpadSink(emit = { focusKeys += it })
        val output = RoutedTrackpadOutput {
            when (TrackpadRoute.of(shellOnTarget, pointerReachable = true)) {
                TrackpadRoute.FOCUS -> focus
                TrackpadRoute.POINTER -> pointer
                TrackpadRoute.GAME, TrackpadRoute.UNAVAILABLE -> null
            }
        }

        output.onButton(EvdevKeys.BTN_LEFT, pressed = true)
        output.onMove(1f, 0f, 1f)
        shellOnTarget = true
        accessibilityReachable = false
        output.onMove(1f, 0f, 1f)
        output.onButton(EvdevKeys.BTN_LEFT, pressed = false)

        assertEquals(4, accessibility.size)
        assertEquals(PointerOp.DragStart(500f, 250f), accessibility.first())
        assertTrue(accessibility.subList(1, 3).all { it is PointerOp.DragMove })
        val lastMove = accessibility[2] as PointerOp.DragMove
        assertEquals(PointerOp.DragEnd(lastMove.x, lastMove.y), accessibility.last())
        assertTrue(fallback.isEmpty())
        assertTrue(focusKeys.isEmpty())

        output.onButton(EvdevKeys.BTN_LEFT, pressed = true)
        output.onButton(EvdevKeys.BTN_LEFT, pressed = false)
        assertEquals(listOf(NavKey.CONFIRM), focusKeys)

        shellOnTarget = false
        output.onButton(EvdevKeys.BTN_LEFT, pressed = true)
        output.onButton(EvdevKeys.BTN_LEFT, pressed = false)
        assertEquals(listOf(PointerOp.Tap(lastMove.x, lastMove.y)), fallback)
        assertEquals(4, accessibility.size)
        assertEquals(listOf(NavKey.CONFIRM), focusKeys)
    }
}
