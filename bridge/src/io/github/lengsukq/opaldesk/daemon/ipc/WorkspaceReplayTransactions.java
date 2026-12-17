package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;
import static io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol.*;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.compositor.WorkspaceReplayController;

/** Optional v4 extension. No idle maintenance and no downgrade to OPEN_WINDOW on rejection. */
final class WorkspaceReplayTransactions {
    private WorkspaceReplayTransactions() {}

    static boolean dispatch(WorkspaceReplayController replay, long generation, Parcel data, Parcel reply) {
        if (reply == null || data.dataAvail() < 4) return false;
        if (!DesktopOwnership.INSTANCE.replayReady(generation)) {
            reply.writeInt(0);
            return true;
        }
        int operation = data.readInt();
        if (operation == REPLAY_SCENE) {
            if (data.dataAvail() != 0) return false;
            String scene = replay.snapshot(generation);
            reply.writeInt(scene != null ? 1 : 0);
            if (scene != null) reply.writeString(scene);
            return true;
        }
        if (data.dataAvail() < 8) return false;
        long ticket = data.readLong();
        if (ticket <= 0) return false;
        switch (operation) {
            case REPLAY_CREATE: {
                String pkg = data.readString();
                String cls = data.readString();
                String presentation = data.readString();
                // expected seq, flags, dimensions/dpi, user, slot, rectangle
                if (data.dataAvail() != Long.BYTES + 10 * Integer.BYTES) return false;
                long expectedSeq = data.readLong();
                int flags = data.readInt();
                if ((flags & ~(REPLAY_FIRST | REPLAY_ALLOW_NON_EMPTY | REPLAY_INDEPENDENT)) != 0) return false;
                int result = replay.create(generation, ticket, expectedSeq, (flags & REPLAY_FIRST) != 0,
                        (flags & REPLAY_ALLOW_NON_EMPTY) != 0, data.readInt(), data.readInt(), data.readInt(),
                        pkg, cls, data.readInt(), data.readInt(), (flags & REPLAY_INDEPENDENT) != 0, presentation,
                        data.readInt(), data.readInt(), data.readInt(), data.readInt());
                reply.writeInt(result);
                return true;
            }
            case REPLAY_FOCUS:
                if (data.dataAvail() != 12) return false;
                reply.writeInt(replay.focus(generation, ticket, data.readLong(), data.readInt()) ? 1 : 0);
                return true;
            case REPLAY_DISCARD:
                if (data.dataAvail() != 4) return false;
                reply.writeInt(replay.discard(generation, ticket, data.readInt()) ? 1 : 0);
                return true;
            case REPLAY_CANCEL:
                if (data.dataAvail() != 0) return false;
                replay.cancel(generation, ticket);
                reply.writeInt(1);
                return true;
            default:
                return false;
        }
    }
}
