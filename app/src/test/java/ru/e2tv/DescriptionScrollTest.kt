package ru.e2tv

import org.junit.Assert.*
import org.junit.Test

class DescriptionScrollTest {
    private val reader = DescriptionScroll()

    private fun frame(time: Long, key: String = "current", height: Int = 300, bar: Boolean = false): DescriptionScroll.Motion {
        reader.beginFrame()
        return reader.show(key, 390, height, bar, time)!!
    }

    @Test fun noAnimationWhenTextFitsOrPanelIsHidden() {
        for (height in listOf(400, 390, 0)) assertNull(reader.show("text", 390, height, false, 0))
    }

    @Test fun listAndGuideWaitFiveSecondsThenStopAtTheBottom() {
        val motion = frame(100)
        assertEquals(0, motion.offset(5100))
        assertEquals(15, motion.offset(7100))
        assertEquals(50, motion.offset(9100))
        assertEquals(100, motion.offset(13100))
        assertEquals(100, motion.offset(50000))
        assertEquals(0L, motion.nextDelay(50000, 100))
    }

    @Test fun infoBarWaitsTenSecondsWithoutExtraBottomSpace() {
        val motion = frame(0, bar = true)
        assertEquals(0, motion.offset(10000))
        assertEquals(45, motion.offset(13600))
        assertEquals(90, motion.offset(17200))
    }

    @Test fun repaintKeepsPositionButSelectionChangeAndReopenResetIt() {
        val initial = frame(0)
        assertSame(initial, frame(9000))
        assertEquals(50, initial.offset(9000))
        assertEquals(0, frame(9001, "other").offset(9001))
        assertEquals(0, frame(9002).offset(9002))
        reader.beginFrame() // no visible description
        assertEquals(0, frame(21000).offset(21000))
    }

    @Test fun reflowAndShortReplacementRestartTheDelay() {
        frame(0)
        assertEquals(0, frame(11000, height = 275).offset(11000))
        reader.beginFrame()
        assertNull(reader.show("current", 50, 275, false, 20000))
        assertEquals(0, frame(20001, height = 275).offset(20001))
    }

    @Test fun oneWakeupPerPixelAndNoneAfterTheLast() {
        val motion = frame(0)
        var time = 0L
        for (pixel in 0 until motion.distance) {
            val delay = motion.nextDelay(time, pixel)
            assertTrue(delay > 0)
            time += delay
            assertEquals(pixel, motion.offset(time - 1))
            assertEquals(pixel + 1, motion.offset(time))
        }
        assertEquals(0L, motion.nextDelay(time, motion.distance))
    }
}
