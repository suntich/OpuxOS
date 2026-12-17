package io.github.lengsukq.opaldesk.daemon.stream;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;

import static org.junit.Assert.*;

public final class ScreenshotClipboardTest implements ClipboardSyncService.ClipboardBackend, ClipboardSyncService.ClipboardHost {
    private static final String URI = "content://media/external_primary/images/media/42";
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
    private final ClipboardSyncService service = new ClipboardSyncService(null, this);
    private ClipboardSyncService.ClipboardSnapshot clip = screenshot(1);
    private byte[] delivered;

    private static ClipboardSyncService.ClipboardSnapshot screenshot(long version) {
        return new ClipboardSyncService.ClipboardSnapshot(null, null, URI, false, version);
    }

    public ClipboardSyncService.ClipboardSnapshot capturePrimaryClip() { return clip; }
    public void setPlainText(String label, String text) { fail("No local text write"); }
    public void restorePrimaryClip(ClipboardSyncService.ClipboardSnapshot old) { fail("No local write"); }
    public void sleepMs(long millis) { fail("No sleep"); }
    public void sendClipboardPush(long seq, String text) { fail("A URI must not clear the peer clipboard"); }
    public void sendClipboardImagePush(long seq, byte[] png) {
        assertNull(delivered);
        delivered = png;
    }

    private boolean offer(String uri, byte[] png) throws Exception {
        return service.sendScreenshot(this, uri, new ByteArrayInputStream(png), png.length, () -> true, this);
    }

    @Test public void newScreenshotSurvivesPollRaceAndReusesWirePngWithoutTextEcho() throws Exception {
        service.primeClipboard();
        clip = screenshot(2);
        assertFalse(service.pollAndroidClipboardOnce(this, () -> true, this));
        assertTrue(offer(URI, PNG));
        assertFalse(service.pollAndroidClipboardOnce(this, () -> true, this));
        assertArrayEquals(PNG, delivered);
        byte[] payload = OpalCastProtocol.encodeClipboardImagePush(7L, delivered);
        assertEquals(7L, ByteBuffer.wrap(payload).getLong());
        assertArrayEquals(PNG, Arrays.copyOfRange(payload, 8, payload.length));
    }

    @Test public void malformedForeignUnreadableOrOversizeMustLeavePeerUntouched() throws Exception {
        for (String uri : new String[]{"content://private/1", URI + "?x", URI + "/../1", "file:///tmp/a.png", URI + "3"}) {
            assertFalse(offer(uri, PNG));
        }
        clip = new ClipboardSyncService.ClipboardSnapshot(null, null, "content://private/secret.png", false);
        service.pushCurrentClipboard(this, () -> true, this);
        assertFalse(offer(clip.imageUri, PNG));
        clip = screenshot(3);
        byte[] damaged = PNG.clone();
        damaged[42] ^= 1;
        assertFalse(offer(URI, damaged));
        assertFalse(offer(URI, Arrays.copyOf(PNG, PNG.length - 1)));
        assertFalse(service.sendScreenshot(this, URI, new ByteArrayInputStream(PNG),
                OpalCastProtocol.MAX_CLIPBOARD_IMAGE_BYTES + 1L, () -> true, this));
        try {
            service.sendScreenshot(this, URI, new ByteArrayInputStream(PNG), PNG.length + 1L, () -> true, this);
            fail("No silent short reads");
        } catch (EOFException expected) { assertNull(delivered); }
        assertNull(delivered);
    }

    @Test public void changingOwnerOrClipboardDuringReadDropsTheImage() throws Exception {
        AtomicBoolean active = new AtomicBoolean(true);
        assertFalse(service.sendScreenshot(this, URI, new ByteArrayInputStream(PNG), PNG.length,
                () -> active.getAndSet(false), this));
        var source = new ByteArrayInputStream(PNG) {
            @Override public int read() { clip = screenshot(4); return super.read(); }
        };
        assertFalse(service.sendScreenshot(this, URI, source, PNG.length, () -> true, this));
        assertNull(delivered);
    }
}
