package io.github.lengsukq.opaldesk.resourcepacks

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EnabledResourcePacksTest {
    @Test fun unchangedInstalledContentIsNotParsedAgainOnCatalogAndOtherPackChanges() = runBlocking {
        val installed = MutableSharedFlow<ResourcePackState>(replay = 1)
        val snapshots = Channel<List<Int>>(Channel.UNLIMITED)
        val reads = AtomicInteger()
        val renderThread = Thread.currentThread()
        val japanese = pack("example.ja", "language", 1, 2500)
        val french = pack("example.fr", "language", 1, 2500)
        val component = pack("example.dock", "component", 1, 0)
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            installed.observeEnabledResourcePacks("language", { pack ->
                assertNotSame(renderThread, Thread.currentThread())
                reads.incrementAndGet()
                pack.content.getJSONObject("messages").length()
            }) { snapshots.trySend(it) }
        }
        try {
            withTimeout(5_000) {
                installed.subscriptionCount.first { it == 1 }
                installed.emit(state(japanese, french))
                assertEquals(listOf(2500, 2500), snapshots.receive())
                assertEquals(2, reads.get())
                repeat(40) { index -> installed.emit(state(japanese, french, component, sequence = 2L + index)) }
                val replacement = pack("example.fr", "language", 2, 2571)
                installed.emit(state(japanese, replacement, component))
                assertEquals(listOf(2500), snapshots.receive())
                assertEquals(listOf(2500, 2571), snapshots.receive())
                assertEquals(3, reads.get())
            }
        } finally {
            observer.cancelAndJoin()
        }
    }

    @Test fun disablePublicationDoesNotWaitForAnotherPackDecodingAndNeverReplaysDisabledContent() = runBlocking {
        val installed = MutableSharedFlow<ResourcePackState>(replay = 1)
        val snapshots = Channel<List<String>>(Channel.UNLIMITED)
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val japanese = pack("example.ja", "language", 1, 5)
        val french = pack("example.fr", "language", 1, 5)
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            installed.observeEnabledResourcePacks("language", { pack ->
                if (pack === french) {
                    started.complete(Unit)
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                }
                pack.metadata.id
            }) { snapshots.trySend(it) }
        }
        try {
            withTimeout(5_000) {
                installed.subscriptionCount.first { it == 1 }
                installed.emit(state(japanese))
                assertEquals(listOf("example.ja"), snapshots.receive())
                installed.emit(state(japanese, french))
                started.await()
                installed.emit(ResourcePackState(
                    listOf(InstalledResourcePack(japanese, false, false), InstalledResourcePack(french, true, false)),
                    ResourceCatalog(3, emptyList(), setOf(ResourcePackVersion(japanese.metadata.id, 1))),
                ))
                assertEquals(emptyList<String>(), snapshots.receive())
                release.countDown()
                assertEquals(listOf("example.fr"), snapshots.receive())
            }
        } finally {
            release.countDown()
            observer.cancelAndJoin()
        }
    }

    private fun pack(id: String, type: String, version: Long, count: Int): ResourcePack {
        val messages = JSONObject()
        repeat(count) { messages.put("android-host.res.message_$it", "Sample text $it") }
        val content = JSONObject().put("messages", messages)
        return ResourcePack(ResourcePackMetadata(id, type, version, "stable", setOf("android-host"),
            id, "", "Test"), content.toString())
    }

    private fun state(vararg packs: ResourcePack, sequence: Long = 1): ResourcePackState =
        ResourcePackState(packs.map { InstalledResourcePack(it, true, false) },
            ResourceCatalog(sequence, emptyList(), emptySet()))
}
