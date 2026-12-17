package io.github.lengsukq.opaldesk.plugins

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class OfficialPluginImportTest {
    private fun fixture(id: String = "ipv6", signatureLength: Int = 70): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                fun field(s: String) { out.writeByte(s.length); out.writeBytes(s) }
                out.writeBytes("OPL1")
                field(id)
                out.writeLong(1000001)
                out.writeInt(1)
                field("any")
                out.writeLong(12)
                field("a".repeat(64))
                out.writeShort(signatureLength)
                out.write(ByteArray(signatureLength))
            }
        }.toByteArray()

    @Test fun extractsOnlyOriginalHeader() {
        val header = fixture()
        val input = (header + ByteArray(12)).inputStream()
        assertArrayEquals(header, OfficialPluginImport.header(input, "ipv6"))
        assertEquals(12, input.available())
    }

    @Test fun rejectsWrongIdentity() {
        assertThrows(IOException::class.java) { OfficialPluginImport.header(fixture("moonlight").inputStream(), "ipv6") }
    }

    @Test fun rejectsEveryTruncatedHeader() {
        val header = fixture()
        for (n in header.indices) {
            assertThrows(IOException::class.java) { OfficialPluginImport.header(header.copyOf(n).inputStream(), "ipv6") }
        }
    }

    @Test fun rejectsInvalidSignatureLengthsAndMagic() {
        for (n in listOf(0, 1025)) {
            assertThrows(IOException::class.java) { OfficialPluginImport.header(fixture(signatureLength = n).inputStream(), "ipv6") }
        }
        val wrong = fixture().also { it[0] = 0 }
        assertThrows(IOException::class.java) { OfficialPluginImport.header(wrong.inputStream(), "ipv6") }
    }
}
