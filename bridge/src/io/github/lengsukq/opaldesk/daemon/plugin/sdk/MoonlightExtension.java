package io.github.lengsukq.opaldesk.daemon.plugin.sdk;

import android.content.Context;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionCapabilities;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionExtension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import java.io.File;
import java.net.Inet4Address;
import java.util.function.Consumer;

/** Moonlight API 4. Negotiation and wire formats stay inside the signed plugin. */
public interface MoonlightExtension extends ProjectionExtension {
    MoonlightDiscovery discovery(Context context, Inet4Address address);
    MoonlightControlPlane controlPlane(Inet4Address address, int prefix, File identityStore,
            File pins, MoonlightControlPlane.DesktopBackend desktop) throws Exception;

    /** Host resources must provide {@link ProjectionResources.RoutedPcmCapture} for audio. */
    MoonlightSession createProjectionSession(String fingerprint, ProjectionResources resources,
            Context context, Inet4Address bind, Inet4Address peer, byte[] key, int keyId,
            int audioBitrate,
            ProjectionCapabilities capabilities, Consumer<MoonlightSession> ended);

    /** Java fallback belongs to the plugin. Host retains JNI bindings. */
    interface JavaOpusEncoder {
        int encode(short[] pcm, int samplesPerChannel, byte[] output) throws Exception;
    }
    JavaOpusEncoder createJavaOpus(int bitrate) throws Exception;
}
