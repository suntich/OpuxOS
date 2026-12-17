package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Binder;
import android.os.Parcel;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge;

/** Called after the Binder caller, descriptor and transaction policy checks. */
final class InputBindingTransactions {
    private InputBindingTransactions() {}

    static boolean dispatch(int code, Parcel data, Parcel reply, DaemonConfig config,
            OpalCastCompositorBridge remoteBridge) {
        switch (code) {
            case BridgeProtocol.TX_GET_INPUT_BINDINGS: {
                if (reply != null) reply.writeString(config.getInputBindingsJson());
                return true;
            }
            case BridgeProtocol.TX_SET_INPUT_BINDINGS: {
                String rulesJson = data.readString();
                String normalized = config.setInputBindingsJson(rulesJson);
                if (remoteBridge != null) {
                    remoteBridge.reloadInputBindings(normalized);
                }
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(normalized);
                }
                return true;
            }
            case BridgeProtocol.TX_INPUT_BINDING_CAPTURE: {
                int op = data.readInt();
                String captured = "";
                boolean active = false;
                if (remoteBridge != null) {
                    if (op == BridgeProtocol.INPUT_CAPTURE_OP_START) remoteBridge.setInputBindingCaptureMode(true);
                    else if (op == BridgeProtocol.INPUT_CAPTURE_OP_STOP) remoteBridge.setInputBindingCaptureMode(false);
                    else if (op == BridgeProtocol.INPUT_CAPTURE_OP_POLL) captured = remoteBridge.pollLastCapturedInputEventJson();
                    active = remoteBridge.isInputBindingCaptureMode();
                }
                if (reply != null) {
                    reply.writeInt(active ? 1 : 0);
                    reply.writeString(captured);
                }
                return true;
            }
            default: throw new IllegalArgumentException("Unknown binding transaction " + code);
        }
    }
}
