package io.github.lengsukq.opaldesk.daemon.plugin.sdk;

/** Shared metadata contract for host-approved extensions; grants no transport or host privileges. */
public interface OfficialPluginExtension {
    int apiVersion();
    PluginSettings settings();
}
