package io.github.lengsukq.opaldesk.daemon.plugin;

import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructTimeval;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise the independently loaded session with real socket pairs and synthetic H.264.
 * Never allocate a virtual display, inject input or record device audio. */
final class ProjectionArtSmoke {
    static void verify(ProjectionProvider provider, OfficialPluginVerifier.Id id) throws Exception {
        boolean framedH264 = id == OfficialPluginVerifier.Id.CARPLAY || id == OfficialPluginVerifier.Id.AIRPLAY;
        var video = new AtomicReference<ProjectionResources.VideoListener>();
        var closed = new AtomicInteger();
        var ended = new AtomicInteger();
        var released = new AtomicInteger();
        var resources = (ProjectionProvider.Resources) Proxy.newProxyInstance(
                ProjectionProvider.class.getClassLoader(), new Class<?>[]{ProjectionProvider.Resources.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "prepare": video.set((ProjectionResources.VideoListener) args[1]); return true;
                        case "isReady": return true;
                        case "requestIdr": case "recoverBitrate": return null;
                        case "close": closed.incrementAndGet(); return null;
                        default: throw new AssertionError(method.getName());
                    }
                });
        var media = ParcelFileDescriptor.createSocketPair();
        var control = ParcelFileDescriptor.createSocketPair();
        var session = provider.create(resources, new ProjectionResources.VideoProfile(1280,720,30,8000,0),
                media[1], control[1], Map.of("audio","false"), ignored -> ended.incrementAndGet());
        try {
            for (var fd : new ParcelFileDescriptor[]{control[0],media[0]})
                Os.setsockoptTimeval(fd.getFileDescriptor(), OsConstants.SOL_SOCKET,
                        OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(5000));
            session.start();
            if (id == OfficialPluginVerifier.Id.AIRPLAY) {
                new java.io.DataOutputStream(new java.io.FileOutputStream(control[0].getFileDescriptor())).writeInt(8000);
            }
            if (new FileInputStream(control[0].getFileDescriptor()).read() != 1) throw new AssertionError("No desktop");
            if (framedH264) {
                new java.io.FileOutputStream(control[0].getFileDescriptor()).write(1);
                long deadline = System.nanoTime() + 3000000000L;
                while (!session.isPlaying() && System.nanoTime() < deadline) Thread.sleep(5);
                if (!session.isPlaying()) throw new AssertionError(id.value + " activation failed");
            }
            video.get().onVideoConfig(new ProjectionResources.VideoFormat(0,1280,720,
                    new byte[]{0,0,0,1,103,66,0,31}), 0);
            video.get().onVideoFrame(new byte[]{0,0,0,1,101,1,2,3,4},6,true,false,10000,
                    buffer -> released.incrementAndGet());
            var input = new DataInputStream(new FileInputStream(media[0].getFileDescriptor()));
            if (framedH264) {
                if (input.readUnsignedByte()!=2 || input.readLong()!=10000 || input.readInt()!=14)
                    throw new AssertionError("Invalid " + id.value + " frame");
                byte[] packet = new byte[14];
                input.readFully(packet);
                if (packet[4]!=103 || packet[12]!=101 || released.get()!=1)
                    throw new AssertionError("Invalid " + id.value + " SPS or IDR");
            } else {
                int length = input.readUnsignedShort();
                byte[] packet = new byte[length];
                input.readFully(packet);
                if (length < 200 || (packet[1]&127)!=33 || packet[12]!=71 || released.get()!=1)
                    throw new AssertionError("Invalid projection packet");
            }
            control[0].close();
            if (!session.awaitDrained(5000) || ended.get()!=1 || closed.get()!=1)
                throw new AssertionError("Projection did not drain on Helper exit");
            System.out.println(framedH264 ? "ART_MEDIA_PASS " + id.value + " h264 drained=1" : "ART_MEDIA_PASS iccoa rtp=33 drained=1");
        } finally {
            session.close();
            media[0].close();
            control[0].close();
        }
    }
}
