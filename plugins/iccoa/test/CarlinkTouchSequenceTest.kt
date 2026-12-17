package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarlinkTouchSequenceTest {
    private val sequence = CarlinkTouchSequence()
    private val video = IccoaVideoConfig("127.0.0.1", 2560, 1184)
    private fun read(body: String) = sequence.next(JSONObject(body), video)
    private fun down() = read("""{"action":0,"x0":710,"y0":321}""")!!

    @Test fun emptyReleaseUsesLastContactExactlyOnce() {
        for (up in listOf("""{"action":1,"count":0}""", """{"action":1}""",
            """{"action":1,"x0":0,"y0":0}""", """{"action":1,"x0":-1,"y0":-1}""")) {
            val start = down()
            assertEquals(1f, start.pressureFor(0))
            val end = read(up)!!
            assertEquals(start.copy(action = 1), end)
            assertEquals(0f, end.pressureFor(0))
            assertNull(read(up))
        }
    }

    @Test fun dragReleasesAtLastMoveAndNormalReleaseKeepsItsOwnPosition() {
        down()
        val move = read("""{"action":2,"x0":900,"y0":808}""")!!
        assertEquals(move.copy(action = 1), read("""{"action":1,"count":0}"""))
        down()
        assertEquals(711, read("""{"action":1,"x0":711,"y0":321}""")!!.x)
    }

    @Test fun cancelResetAndMalformedPacketsNeverSynthesizeTap() {
        val up = """{"action":1,"count":0}"""
        for (packet in listOf("""{"action":3}""", """{"action":1,"x0":4}""",
            """{"action":2,"count":0}""", """{"action":1,"count":3}""")) {
            down()
            assertNull(read(packet))
            assertNull(read(up))
        }
        down()
        sequence.reset()
        assertNull(read(up))
    }

    @Test fun scaledCoordinatesRemainStableAcrossRelease() {
        val start = read("""{"action":0,"width":1280,"height":592,"x0":350,"y0":200}""")!!
        assertEquals(CarTouch(0,700,400,-1,-1,0), start)
        assertEquals(start.copy(action = 1), read("""{"action":1,"count":0,"x0":0,"y0":0}"""))
        assertNull(read("""{"action":1,"x0":700,"y0":400}"""))
    }

    @Test fun pointerLiftKeepsOnlyTheRemainingFinger() {
        down()
        read("""{"action":261,"count":2,"x0":710,"y0":321,"x1":810,"y1":500}""")!!
        val lift = read("""{"action":6,"count":2,"x0":710,"y0":321,"x1":810,"y1":500}""")!!
        assertEquals(0f, lift.pressureFor(0))
        assertEquals(1f, lift.pressureFor(1))
        assertEquals(CarTouch(1,810,500,-1,-1,0), read("""{"action":1,"count":0}"""))
    }
}
