package io.github.lengsukq.opaldesk.daemon.plugin.sdk;

/** Public endpoint discovery and policy only; core owns TLS and authentication. */
public interface Ipv6Extension extends OfficialPluginExtension {
    int apiVersion();
    PluginSettings settings();
    int[] limits();
    int[] limits(java.util.Map<String, String> values);
    String detectAddress();
}
