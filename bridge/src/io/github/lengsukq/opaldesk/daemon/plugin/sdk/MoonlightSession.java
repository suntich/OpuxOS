package io.github.lengsukq.opaldesk.daemon.plugin.sdk;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession;
import org.json.JSONObject;
import org.json.JSONException;

/** Plugin-owned session. Host owns the exclusive display lease. */
public interface MoonlightSession extends ProjectionSession {
    String fingerprint();
    String open() throws Exception;
    JSONObject stats() throws JSONException;
}
