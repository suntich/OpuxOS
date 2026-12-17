package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import android.os.ParcelFileDescriptor;
import java.util.Map;
import java.util.function.Consumer;

/** API 3. Media runs on the daemon side of a connection established by the verified Helper entry. */
public interface ProjectionProvider extends ProjectionExtension {
    interface Resources extends ProjectionResources {
        interface Audio {
            void frame(byte[] aacLc, long timestampUs);
            void active(boolean active);
        }
        /** Raw 48 kHz stereo AAC-LC access units. Restricted to current desktop UIDs. */
        RoutedPcmCapture createAacCapture(Audio listener);
    }
    interface Session extends ProjectionSession {
        void start();
    }
    Session create(Resources resources, ProjectionResources.VideoProfile profile,
                   ParcelFileDescriptor media, ParcelFileDescriptor control, Map<String,String> settings,
                   Consumer<ProjectionSession> drained);
}
