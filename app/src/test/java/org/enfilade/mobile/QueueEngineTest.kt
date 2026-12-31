package org.enfilade.mobile.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEngineTest {
    @Test
    fun loadsAndAdvancesQueue() {
        val engine = QueueEngine()
        engine.load(
            listOf(
                QueueItem("t1", "So What", "Miles Davis", 545_000),
                QueueItem("t2", "Freddie Freeloader", "Miles Davis", 586_000),
            ),
            startIndex = 0,
        )
        assertEquals("t1", engine.current()?.id)
        assertTrue(engine.next())
        assertEquals("t2", engine.current()?.id)
        assertFalse(engine.next())
        assertFalse(engine.previous(positionMs = 5_000))
        assertTrue(engine.previous(positionMs = 1_000))
        assertEquals("t1", engine.current()?.id)
    }

    @Test
    fun supportsRepeatAllAndOneModes() {
        val engine = QueueEngine()
        engine.load(
            listOf(
                QueueItem("t1", "So What", "Miles Davis", 545_000),
                QueueItem("t2", "Freddie Freeloader", "Miles Davis", 586_000),
            ),
            startIndex = 1,
        )
        assertEquals(RepeatMode.Off, engine.repeatMode)
        assertFalse(engine.next(fromTrackEnd = true))

        assertEquals(RepeatMode.All, engine.cycleRepeatMode())
        assertTrue(engine.next(fromTrackEnd = true))
        assertEquals("t1", engine.current()?.id)

        assertEquals(RepeatMode.One, engine.cycleRepeatMode())
        assertTrue(engine.next(fromTrackEnd = true))
        assertEquals("t1", engine.current()?.id)
    }
}
