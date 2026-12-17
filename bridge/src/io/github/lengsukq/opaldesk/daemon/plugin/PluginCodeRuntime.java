package io.github.lengsukq.opaldesk.daemon.plugin;

import dalvik.system.InMemoryDexClassLoader;
import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightExtension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.Ipv6Extension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.OfficialPluginExtension;
import java.io.IOException;

/** Only verified official bytes reach the fixed entry points. Signed code is trusted, not sandboxed. */
public final class PluginCodeRuntime {
    private static final String MOONLIGHT = OfficialPluginVerifier.Id.MOONLIGHT.entry;
    private static final String IPV6 = OfficialPluginVerifier.Id.IPV6.entry;
    private static volatile MoonlightExtension moonlight;
    private static volatile Ipv6Extension ipv6;
    private PluginCodeRuntime() {}

    private static <T> T instantiate(ClassLoader loader, String name, Class<T> contract, boolean isolated)
            throws IOException {
        try {
            Class<?> type = Class.forName(name, false, loader);
            if (isolated && type.getClassLoader() != loader) throw new IOException("Plugin entry must originate in verified DEX");
            if (!contract.isAssignableFrom(type)) throw new IOException("Invalid plugin entry contract");
            return contract.cast(type.getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            throw new IOException("Plugin entry unavailable", e);
        }
    }

    /** A registered projection entry requires only the common contract, not a protocol-specific SDK. */
    static OfficialPluginExtension prepareRegistered(OfficialPluginVerifier.Id id,OfficialPluginCodePayload payload,int signedApi) throws IOException {
        if(!OfficialPluginVerifier.supportsApi(id,signedApi))throw new IOException("Unsupported plugin SDK");
        switch(id){
            case MOONLIGHT:return prepareMoonlight(payload,signedApi);
            case IPV6:return prepareIpv6(payload);
            case CARPLAY:
                if (signedApi == OfficialPluginVerifier.PROJECTION_API) return prepare(payload, id,
                        io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionExtension.class,signedApi);
                // API 3 has a companion entry and a media provider.
            case ICCOA:
            case AIRPLAY:
                return prepare(payload, id,
                        io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider.class,signedApi);
            default:throw new IOException("Unknown plugin");
        }
    }

    private static <T extends OfficialPluginExtension> T prepare(OfficialPluginCodePayload payload,
            OfficialPluginVerifier.Id id, Class<T> contract, int expectedApi) throws IOException {
        T entry = load(payload, id.entry, contract);
        if (!id.matchesEntryApi(expectedApi, entry.apiVersion())) throw new IOException("Incompatible plugin SDK: " + id);
        validateSettings(id.value, entry.settings());
        return entry;
    }
    static Ipv6Extension previewIpv6() throws IOException {
        return instantiate(PluginCodeRuntime.class.getClassLoader(), IPV6, Ipv6Extension.class, false);
    }

    private static <T> T load(OfficialPluginCodePayload payload, String name, Class<T> contract) throws IOException {
        try {
            ClassLoader loader = new InMemoryDexClassLoader(payload.dexBuffer(), PluginCodeRuntime.class.getClassLoader());
            return instantiate(loader, name, contract, true);
        } catch (LinkageError | RuntimeException e) { throw new IOException("Cannot load verified plugin code", e); }
    }

    public static MoonlightExtension prepareMoonlight(OfficialPluginCodePayload payload,int signedApi) throws IOException {
        if(!OfficialPluginVerifier.supportsApi(OfficialPluginVerifier.Id.MOONLIGHT,signedApi))throw new IOException("Unsupported projection SDK");
        return prepare(payload, OfficialPluginVerifier.Id.MOONLIGHT, MoonlightExtension.class,signedApi);
    }

    public static void activateMoonlight(MoonlightExtension entry) { moonlight = entry; }

    public static MoonlightExtension moonlight() {
        if (moonlight != null) return moonlight;
        if (!BridgeBuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY.isEmpty()) throw new IllegalStateException("Moonlight plugin not activated");
        try {
            return instantiate(PluginCodeRuntime.class.getClassLoader(), MOONLIGHT, MoonlightExtension.class, false);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    static Ipv6Extension prepareIpv6(OfficialPluginCodePayload payload) throws IOException {
        return prepare(payload, OfficialPluginVerifier.Id.IPV6, Ipv6Extension.class,OfficialPluginVerifier.HOST_API);
    }

    static void activateIpv6(Ipv6Extension entry) { ipv6 = entry; }
    static void clearIpv6() { ipv6 = null; }

    static io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings validateSettings(String id,
            io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings settings) throws IOException {
        return PluginSettingsPolicy.validate(id, settings);
    }

    static io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings previewSettings(String id) throws IOException {
        if ("moonlight".equals(id)) return validateSettings(id,
                instantiate(PluginCodeRuntime.class.getClassLoader(), MOONLIGHT, MoonlightExtension.class, false).settings());
        if ("ipv6".equals(id)) return validateSettings(id,
                instantiate(PluginCodeRuntime.class.getClassLoader(), IPV6, Ipv6Extension.class, false).settings());
        throw new IOException("Unknown plugin");
    }

    public static String ipv6Address() {
        try {
            Ipv6Extension entry = ipv6;
            if (entry == null && BridgeBuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY.isEmpty()) {
                entry = instantiate(PluginCodeRuntime.class.getClassLoader(), IPV6, Ipv6Extension.class, false);
            }
            return entry == null ? "" : entry.detectAddress();
        } catch (IOException | LinkageError | RuntimeException e) { return ""; }
    }
}
