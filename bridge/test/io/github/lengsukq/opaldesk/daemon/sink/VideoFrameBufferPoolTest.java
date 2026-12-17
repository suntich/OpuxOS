package io.github.lengsukq.opaldesk.daemon.sink;

import org.junit.Test;
import static org.junit.Assert.*;

public class VideoFrameBufferPoolTest {
    @Test public void lateReleaseCannotRecycleAnArrayOwnedByAnotherFrame() {
        VideoFrameBufferPool pool = new VideoFrameBufferPool();
        VideoFrameBufferPool.Lease first = pool.checkout(100);
        byte[] data = first.data();
        first.accept(new byte[data.length]);
        assertEquals(0, pool.pooledCountForSize(100));
        first.accept(data);
        first.accept(data);
        assertEquals(1, pool.pooledCountForSize(100));

        VideoFrameBufferPool.Lease second = pool.checkout(100);
        assertSame(data, second.data());
        first.accept(data);
        assertEquals(0, pool.pooledCountForSize(100));
        second.accept(data);
        assertEquals(1, pool.pooledCountForSize(100));
    }

    @Test public void racingShutdownAndSendCompletionReturnBufferOnce() throws InterruptedException {
        VideoFrameBufferPool pool = new VideoFrameBufferPool();
        VideoFrameBufferPool.Lease frame = pool.checkout(16384);
        byte[] data = frame.data();
        Thread shutdown = new Thread(() -> frame.accept(data));
        shutdown.start();
        frame.accept(data);
        shutdown.join();
        assertEquals(1, pool.pooledCountForSize(16384));
        assertSame(data, pool.acquire(16384));
        assertNotSame(data, pool.acquire(16384));
    }
}
