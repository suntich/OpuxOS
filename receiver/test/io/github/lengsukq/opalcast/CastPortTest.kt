package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class CastPortTest {
    @Test fun invalidAuthoritiesCannotTurnIntoAnotherTarget() {
        for (raw in listOf(":80", "[]:80", "[::1]abc", "host]", "[phone.local]:80",
                "host:00000", "host:８０", "host:1e2", "host:80/extra", "https://invalid")) {
            assertEquals(raw, null, ReceiverPolicy.parseHostPort(raw))
        }
        assertEquals(32100, ReceiverPolicy.parseHostPort("[::1]", 32100)?.port)
        assertEquals("fe80::1%wlan0", ReceiverPolicy.parseHostPort("[fe80::1%wlan0]:55")?.host)
    }

    @Test fun sharedDestinations() {
        val path = "shared/opalcast/test-vectors/cast-ports.tsv"
        val file = File(path).takeIf { it.isFile } ?: File("..", path)
        file.readLines().filterNot { it.startsWith("#") }.forEach { row ->
            val (input, expected) = row.split('\t')
            for (host in listOf("phone.local", "[2001:db8::1]")) {
                val endpoint = if (input == "absent") host else "$host:$input"
                assertEquals(endpoint, expected.toIntOrNull(), ReceiverPolicy.parseHostPort(endpoint)?.port)
            }
        }
        assertEquals(19878, ReceiverPolicy.parseHostPort("2001:db8::1")?.port)
    }
}
