package io.github.lengsukq.opaldesk.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ManualPeerEndpointTest {
    @Test fun manualCastAndStandaloneUseTheSameDestinationsAsTheReceiver() {
        val path = "shared/opalcast/test-vectors/cast-ports.tsv"
        val file = File(path).takeIf { it.isFile } ?: File("..", path)
        file.readLines().filterNot { it.startsWith("#") }.forEach { row ->
            val (input, expected) = row.split('\t')
            for (host in listOf("phone.local", "[2001:db8::1]")) {
                val value = if (input == "absent") host else "$host:$input"
                assertEquals(value, expected.toIntOrNull(), parseManualPeerEndpoint(value)?.second)
            }
        }
    }
}
