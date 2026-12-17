package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class CarPlayRelayTest {
    @Test fun commandFailureThenReaderEofEndsOnceAndRejectsLateDescriptors() {
        val lifetime = RelayLifetime()
        val events = mutableListOf<String>()
        assertTrue(lifetime.attach { events.add("attached") })
        repeat(2) {
            lifetime.finish(true, { events.add("released") }, { events.add("ended") })
        }
        assertFalse(lifetime.attach { events.add("late") })
        assertEquals(listOf("attached", "released", "ended"), events)
    }

    @Test fun normalCancellationDoesNotReportSocketRevocationAsFailure() {
        val lifetime = RelayLifetime()
        lifetime.finish(false, {}, { fail() })
        lifetime.finish(true, { fail() }, { fail() })
        assertTrue(lifetime.closed)
    }

    @Test fun preservesBoundariesAndRejectsInvalidSizesBeforeAllocation() {
        val bytes = ByteArrayOutputStream()
        val output = DataOutputStream(bytes)
        Relay.Frame(true,true,37,byteArrayOf(1,2,3)).write(output)
        Relay.Frame(false,false,0,byteArrayOf(9,8)).write(output)
        output.writeByte(2)
        output.writeLong(0)
        output.writeInt(Int.MAX_VALUE)
        val input = DataInputStream(bytes.toByteArray().inputStream())
        val frame = Relay.read(input)
        assertTrue(frame.key && frame.video)
        assertEquals(37L,frame.pts)
        assertArrayEquals(byteArrayOf(1,2,3),frame.data)
        assertFalse(Relay.read(input).video)
        assertThrows(IllegalArgumentException::class.java) { Relay.read(input) }
    }

    @Test fun touchRejectsDuplicateAndNonFiniteSlots() {
        fun contacts(x:Float,slot:Int):List<CarPlayMediaEndpoint.Contact> {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use {
                it.writeByte(2)
                for (id in listOf(0,slot)) {
                    it.writeByte(id)
                    it.writeFloat(x)
                    it.writeFloat(0.5f)
                }
            }
            return Relay.contacts(DataInputStream(bytes.toByteArray().inputStream()))
        }
        assertEquals(2,contacts(1f,1).size)
        assertThrows(IllegalArgumentException::class.java) { contacts(1f,0) }
        assertThrows(IllegalArgumentException::class.java) { contacts(Float.NaN,1) }
    }
    @Test fun onlyExactInvitationCanSignalReadiness() {
        fun invite(line:String) = CarPlayInvite.answer(
            "$line HTTP/1.1\r\nContent-Length: 0\r\n\r\n".byteInputStream(), ByteArrayOutputStream())
        assertTrue(invite("GET /ctrl-int/1/connect?session=1"))
        assertFalse(invite("POST /ctrl-int/1/connect"))
        assertFalse(invite("GET /ctrl-int/1/connected"))
        assertFalse(invite("GET /ctrl-int/1/status"))
    }
    @Test fun provisionedTrustAndStoredKeysAreBounded() {
        assertEquals(32,AirPlayCredentials.fingerprint("aa:".repeat(31)+"bb").size)
        assertThrows(IllegalArgumentException::class.java) { AirPlayCredentials.fingerprint("1234") }
        val stored = ByteArray(68) { it.toByte() }
        val keys = AirPlayCredentials.load(stored)
        assertArrayEquals(ByteArray(68),stored)
        assertArrayEquals(byteArrayOf(64,65,66,67),keys.peer!!.id())
        assertThrows(IllegalArgumentException::class.java) { AirPlayCredentials.load(ByteArray(64)) }
    }
}
